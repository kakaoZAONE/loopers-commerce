package com.loopers.infrastructure.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loopers.domain.ai.PlayGenerator;
import com.loopers.domain.ai.SceneDraft;
import com.loopers.domain.exploration.SceneType;
import com.loopers.domain.exploration.UsageTransition;
import com.loopers.support.config.ZaoneProperties;
import com.loopers.support.error.CoreException;
import com.loopers.support.error.ErrorType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** Adapter for chaeyeoniklmw/kakao_ai's multipart /generate contract. */
@Slf4j
@Component
public class FastApiPlayGenerator implements PlayGenerator {
    private final RestClient client;
    private final RestClient imageClient;
    private final String baseUrl;
    private final ObjectMapper mapper;

    public FastApiPlayGenerator(ZaoneProperties properties, ObjectMapper mapper) {
        ZaoneProperties.Ai ai = properties.ai();
        this.baseUrl = ai.baseUrl().replaceAll("/+$", "");
        this.mapper = mapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(ai.connectTimeoutSeconds() * 1000);
        factory.setReadTimeout(ai.readTimeoutSeconds() * 1000);
        this.client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory)
            .defaultHeader("X-Internal-Token", ai.internalToken()).build();
        this.imageClient = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public List<SceneDraft> generate(Long materialId, Map<String, Object> material, List<String> imageRefs,
                                     List<SceneType> sceneTypes, String additionalPrompt) {
        try {
            MultiValueMap<String, Object> form = toForm(material, imageRefs, additionalPrompt);
            String json = client.post().uri("/generate").contentType(MediaType.MULTIPART_FORM_DATA)
                .accept(MediaType.APPLICATION_JSON).body(form).retrieve().body(String.class);
            KakaoAiDto response = mapper.readValue(json, KakaoAiDto.class);
            Map<SceneType, SceneDraft> byType = new java.util.EnumMap<>(SceneType.class);
            if (response.scenes() != null) {
                for (KakaoAiDto.Scene scene : response.scenes()) {
                    SceneType type = parseType(scene.type());
                    if (type != null && sceneTypes.contains(type)) byType.putIfAbsent(type, toDraft(type, scene, response.runId()));
                }
            }
            return sceneTypes.stream().map(t -> byType.getOrDefault(t, SceneDraft.invalid(t))).toList();
        } catch (RestClientResponseException e) {
            log.warn("kakao_ai /generate failed status={}", e.getStatusCode().value());
            throw new CoreException(e.getStatusCode().value() == 503 ? ErrorType.AI_SERVER_UNAVAILABLE : ErrorType.AI_GENERATION_FAILED);
        } catch (ResourceAccessException e) {
            if (e.getCause() instanceof SocketTimeoutException) throw new CoreException(ErrorType.AI_TIMEOUT);
            log.warn("kakao_ai connection failed: {}", e.getMessage());
            throw new CoreException(ErrorType.AI_SERVER_UNAVAILABLE);
        } catch (CoreException e) {
            throw e;
        } catch (Exception e) {
            log.warn("kakao_ai response could not be parsed: {}", e.getMessage());
            throw new CoreException(ErrorType.AI_GENERATION_FAILED);
        }
    }

    @Override
    public SceneDraft generateScene(String aiRunId, SceneType type, Map<String, Object> material, List<String> imageRefs,
                                   String additionalPrompt, List<OtherScene> otherScenes) {
        // Existing explorations predate run_id persistence, so keep them usable through the full endpoint.
        if (aiRunId == null || aiRunId.isBlank()) {
            return generateFallback(type, material, imageRefs, additionalPrompt, otherScenes);
        }
        try {
            String aiType = switch (type) {
                case EXPLORE -> "탐색";
                case TRANSFORM -> "변형";
                case COMBINE -> "조합";
            };
            String json = client.post().uri(uriBuilder -> {
                var builder = uriBuilder.path("/regenerate/{run_id}/{play_type}");
                if (additionalPrompt != null && !additionalPrompt.isBlank()) {
                    builder.queryParam("additional_prompt", additionalPrompt.trim());
                }
                return builder.build(aiRunId, aiType);
            }).accept(MediaType.APPLICATION_JSON).retrieve().body(String.class);
            KakaoAiDto response = mapper.readValue(json, KakaoAiDto.class);
            if (response.scenes() != null) {
                for (KakaoAiDto.Scene scene : response.scenes()) {
                    if (type == parseType(scene.type())) return toDraft(type, scene, response.runId());
                }
            }
            return SceneDraft.invalid(type);
        } catch (RestClientResponseException e) {
            log.warn("kakao_ai per-scene regeneration failed status={}", e.getStatusCode().value());
            // The AI process may have restarted and lost an older run. Preserve regeneration by starting
            // a fresh run and selecting the requested scene from its response.
            if (e.getStatusCode().value() == 404 || e.getStatusCode().value() == 409) {
                return generateFallback(type, material, imageRefs, additionalPrompt, otherScenes);
            }
            ErrorType error = e.getStatusCode().value() == 503 ? ErrorType.AI_SERVER_UNAVAILABLE
                : ErrorType.AI_GENERATION_FAILED;
            throw new CoreException(error);
        } catch (ResourceAccessException e) {
            if (e.getCause() instanceof SocketTimeoutException) throw new CoreException(ErrorType.AI_TIMEOUT);
            log.warn("kakao_ai connection failed: {}", e.getMessage());
            throw new CoreException(ErrorType.AI_SERVER_UNAVAILABLE);
        } catch (CoreException e) {
            throw e;
        } catch (Exception e) {
            log.warn("kakao_ai regeneration response could not be parsed: {}", e.getMessage());
            throw new CoreException(ErrorType.AI_GENERATION_FAILED);
        }
    }

    private SceneDraft generateFallback(SceneType type, Map<String, Object> material, List<String> imageRefs,
                                        String additionalPrompt, List<OtherScene> otherScenes) {
        StringBuilder prompt = new StringBuilder("다시 생성할 장면: ").append(type.name());
        if (otherScenes != null && !otherScenes.isEmpty()) {
            String titles = otherScenes.stream()
                .filter(scene -> scene.title() != null && !scene.title().isBlank())
                .map(scene -> scene.sceneType().name() + ": " + scene.title())
                .collect(java.util.stream.Collectors.joining(" / "));
            if (!titles.isBlank()) prompt.append("\n이미 생성된 다른 장면과 놀이 방식이 겹치지 않게 해 주세요: ").append(titles);
        }
        if (additionalPrompt != null && !additionalPrompt.isBlank()) {
            prompt.append("\n추가 요청: ").append(additionalPrompt.trim());
        }
        return generate(null, material, imageRefs, prompt.toString(), List.of(type)).stream().findFirst()
            .orElseGet(() -> SceneDraft.invalid(type));
    }

    private MultiValueMap<String, Object> toForm(Map<String, Object> m, List<String> refs, String prompt) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        add(body, "name", text(m, "name", text(m, "description", "소재")));
        add(body, "original_use", text(m, "previousUse", "기존 쓰임 정보 없음"));
        addAll(body, "material_type", values(m.get("materialTypes"), m.get("materialTypeOther"), "모름"));
        addAll(body, "shape", values(m.get("shapes"), m.get("shapeOther"), "모름"));
        add(body, "size", text(m, "sizeThickness", "정보 없음"));
        add(body, "color", text(m, "color", "정보 없음"));
        addAll(body, "properties", features(values(m.get("features"), m.get("featureOther"), "모름")));
        String interest = text(m, "intendedActivity", "소재의 창의적인 놀이 활용");
        if (prompt != null && !prompt.isBlank()) interest += "\n추가 요청: " + prompt.trim();
        add(body, "interest", interest);
        add(body, "constraints", text(m, "constraints", "없음"));
        add(body, "style", "clay_real");
        add(body, "creativity", "balanced");
        int i = 0;
        if (refs != null) for (String ref : refs.stream().limit(5).toList()) {
            if (ref == null || ref.isBlank()) continue;
            URI imageUri = URI.create(ref);
            byte[] bytes;
            try {
                // S3 presigned URLs are already encoded; pass URI directly to preserve the signature.
                bytes = imageClient.get().uri(imageUri).retrieve().body(byte[].class);
            } catch (RestClientResponseException e) {
                log.warn("material image download failed status={} host={}",
                    e.getStatusCode().value(), imageUri.getHost());
                throw new CoreException(ErrorType.AI_GENERATION_FAILED);
            } catch (ResourceAccessException e) {
                log.warn("material image download connection failed host={}", imageUri.getHost());
                throw new CoreException(ErrorType.AI_SERVER_UNAVAILABLE);
            }
            if (bytes == null || bytes.length == 0) continue;
            final String filename = "material-" + (++i) + ".jpg";
            ByteArrayResource resource = new ByteArrayResource(bytes) {
                @Override public String getFilename() { return filename; }
            };
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.IMAGE_JPEG);
            body.add("photos", new HttpEntity<>(resource, headers));
        }
        return body;
    }

    private SceneDraft toDraft(SceneType type, KakaoAiDto.Scene s, String aiRunId) {
        String imageUrl = s.imageUrl();
        String imageBase64 = null;
        String mimeType = "image/jpeg";
        if (imageUrl != null && !imageUrl.isBlank()) {
            try {
                java.net.URI expected = java.net.URI.create(baseUrl);
                java.net.URI uri = expected.resolve(imageUrl);
                if (!expected.getHost().equalsIgnoreCase(uri.getHost())) throw new IllegalArgumentException("Unexpected AI image host");
                URI fetchUri = URI.create(uri.toASCIIString());
                byte[] image = imageClient.get().uri(fetchUri).retrieve().body(byte[].class);
                if (image != null && image.length > 0) {
                    imageBase64 = Base64.getEncoder().encodeToString(image);
                }
            } catch (Exception e) {
                log.warn("AI image fetch failed type={} message={}", type, e.getMessage());
            }
        }
        String madeThing = s.madeThing() == null ? "" : "만들어 보는 것: " + s.madeThing();
        String logic = s.childLogic() == null ? "" : "아이의 생각: " + s.childLogic();
        String child = s.childSays() == null ? "" : "아이의 말: “" + s.childSays() + "”";
        String desc = List.of(madeThing, logic, child).stream().filter(v -> !v.isBlank()).collect(java.util.stream.Collectors.joining("\n"));
        boolean ok = s.error() == null && s.title() != null && !s.title().isBlank() && imageBase64 != null;
        return new SceneDraft(type, ok, s.title(), new UsageTransition(null, s.useShift()), desc,
            s.caption(), s.appliedFeatures() == null ? List.of() : s.appliedFeatures(),
            s.combinedMaterials() == null ? List.of() : s.combinedMaterials(),
            s.nextPlay() == null ? List.of() : List.of(s.nextPlay()),
            s.checkBeforeUse() == null ? List.of() : s.checkBeforeUse(), imageBase64, mimeType,
            Boolean.TRUE.equals(s.verified()) ? "PASSED" : "REVIEW", s.error(), s.attempts(),
            ok ? null : "SCENE_GENERATION_FAILED", ok ? null : "AI 장면을 완성하지 못했어요.", aiRunId);
    }

    private static SceneType parseType(String value) {
        if (value == null) return null;
        return switch (value.trim()) {
            case "탐색", "EXPLORE" -> SceneType.EXPLORE;
            case "변형", "TRANSFORM" -> SceneType.TRANSFORM;
            case "조합", "COMBINE" -> SceneType.COMBINE;
            default -> null;
        };
    }
    private static List<String> values(Object value, Object other, String fallback) {
        List<String> out = new ArrayList<>();
        if (value instanceof List<?> list) list.stream().filter(String.class::isInstance).map(String.class::cast).forEach(out::add);
        if (other instanceof String s && !s.isBlank()) out.add("기타");
        if (out.isEmpty()) out.add(fallback);
        return out.stream().distinct().toList();
    }
    private static List<String> features(List<String> values) {
        Map<String, String> names = Map.of("잘 휘어짐", "잘 휘어져요", "잘 늘어남", "잘 늘어나요", "단단함", "단단해요",
            "부드러움", "부드러워요", "가벼움", "가벼워요", "속이 비어 있음", "속이 비어있어요",
            "서로 끼울 수 있음", "서로 끼울 수 있어요", "쌓을 수 있음", "쌓을 수 있어요", "빛이 통과함", "빛이 통과해요",
            "표면에 요철이 있음", "거칠거칠해요");
        return values.stream().map(v -> names.getOrDefault(v, v)).distinct().toList();
    }
    private static String text(Map<String, Object> map, String key, String fallback) {
        Object v = map.get(key); return v == null || v.toString().isBlank() ? fallback : v.toString();
    }
    private static void add(MultiValueMap<String,Object> map, String key, String value) { map.add(key, value); }
    private static void addAll(MultiValueMap<String,Object> map, String key, List<String> values) { values.forEach(v -> map.add(key, v)); }
}
