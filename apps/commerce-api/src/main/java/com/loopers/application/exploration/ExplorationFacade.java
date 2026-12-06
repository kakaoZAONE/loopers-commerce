package com.loopers.application.exploration;

import com.loopers.application.material.MaterialFacade;
import com.loopers.domain.ai.PlayGenerator;
import com.loopers.domain.ai.SceneDraft;
import com.loopers.domain.exploration.ExplorationModel;
import com.loopers.domain.exploration.ExplorationService;
import com.loopers.domain.exploration.PlaySceneModel;
import com.loopers.domain.exploration.SceneGenerationModel;
import com.loopers.domain.exploration.SceneType;
import com.loopers.domain.material.MaterialModel;
import com.loopers.domain.material.MaterialService;
import com.loopers.domain.storage.FileStorage;
import com.loopers.support.auth.Requester;
import com.loopers.support.config.ZaoneProperties;
import com.loopers.support.error.CoreException;
import com.loopers.support.error.ErrorType;
import com.loopers.support.guard.RateLimiter;
import com.loopers.support.time.Times;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Qualifier;
import java.util.concurrent.Executor;

import java.time.Duration;
import java.util.Base64;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 놀이 장면 생성·조회·재생성·저장 (명세 401~403, 503).
 * AI 호출(수십 초)은 트랜잭션 밖에서 하고, 결과 저장만 도메인 서비스의 짧은 트랜잭션으로 처리한다.
 */
@Slf4j
@Component
public class ExplorationFacade {

    private static final Duration IMAGE_URL_TTL = Duration.ofMinutes(10);

    private final ExplorationService explorationService;
    private final MaterialService materialService;
    private final MaterialFacade materialFacade;
    private final PlayGenerator playGenerator;
    private final FileStorage fileStorage;
    private final RateLimiter rateLimiter;
    private final ZaoneProperties properties;
    private final Executor aiGenerationExecutor;

    /** 401 — 외부 AI 동의(externalAiConsent=true) 필수, MVP 동기. 세 장면 다 실패해도 탐색은 FAILED 로 생성 */
    public ExplorationFacade(ExplorationService explorationService, MaterialService materialService,
                             MaterialFacade materialFacade, PlayGenerator playGenerator, FileStorage fileStorage,
                             RateLimiter rateLimiter, ZaoneProperties properties,
                             @Qualifier("aiGenerationExecutor") Executor aiGenerationExecutor) {
        this.explorationService = explorationService;
        this.materialService = materialService;
        this.materialFacade = materialFacade;
        this.playGenerator = playGenerator;
        this.fileStorage = fileStorage;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.aiGenerationExecutor = aiGenerationExecutor;
    }

    public ExplorationInfo.Detail create(Requester requester, Long materialId, String additionalPrompt, Boolean consent) {
        requester.requireSession();
        if (!Boolean.TRUE.equals(consent)) {
            throw new CoreException(ErrorType.CONSENT_REQUIRED);
        }
        MaterialModel material = materialService.getOwned(requester, materialId);
        checkAiAvailable(requester);

        String prompt = blankToNull(additionalPrompt);
        Map<SceneType, SceneGenerationModel> pending = new EnumMap<>(SceneType.class);
        for (SceneType type : ExplorationModel.SCENE_TYPES) pending.put(type, SceneGenerationModel.pending(prompt));
        ExplorationModel exploration = explorationService.create(requester, materialId, prompt, pending);
        try {
            aiGenerationExecutor.execute(() -> generateAll(requester, exploration.getId(), materialId, prompt));
        } catch (RuntimeException e) {
            log.error("AI 생성 작업을 큐에 등록하지 못했습니다 explorationId={}", exploration.getId(), e);
            failPending(requester, exploration.getId(), ExplorationModel.SCENE_TYPES, prompt);
        }
        return toDetail(exploration);
    }

    /** 402 — 소재 정보는 206 으로 따로 조회 */
    public ExplorationInfo.Detail get(Requester requester, Long explorationId) {
        return get(requester, explorationId, false);
    }

    /** 저장된 결과에서 재생성 중인 장면을 확인할 때 최신 생성 이력을 반환한다. */
    public ExplorationInfo.Detail get(Requester requester, Long explorationId, boolean latest) {
        return toDetail(explorationService.getOwned(requester, explorationId), latest);
    }

    /**
     * 403 — 같은 sceneId 에 새 생성 이력 추가.
     * 성공하면 화면 표시 장면이 바뀌고, 실패하면 실패 이력만 남기고 502 + 기존 장면 유지.
     */
    public ExplorationInfo.Regenerated regenerate(Requester requester, Long explorationId, String sceneTypeValue,
                                                  String additionalPrompt) {
        requester.requireSession();
        SceneType type = SceneType.parse(sceneTypeValue);
        ExplorationModel exploration = explorationService.getOwned(requester, explorationId);
        MaterialModel material = exploration.getMaterial();

        // 다른 두 장면 제목을 넘겨 비슷한 놀이가 반복되지 않게 한다 (11/29 기획)
        List<PlayGenerator.OtherScene> others = exploration.getScenes().stream()
            .filter(scene -> scene.getSceneType() != type)
            .map(scene -> scene.latestSuccess()
                .map(g -> new PlayGenerator.OtherScene(scene.getSceneType(), g.getTitle()))
                .orElse(null))
            .filter(Objects::nonNull)
            .toList();
        String regenPrompt = blankToNull(additionalPrompt);
        // 재생성 조건이 없으면 탐색 당시 추가 조건을 이어서 사용
        String aiPrompt = regenPrompt != null ? regenPrompt : exploration.getAdditionalPrompt();
        checkAiAvailable(requester);
        SceneGenerationModel pending = SceneGenerationModel.pending(regenPrompt);
        ExplorationModel updated = explorationService.addGeneration(requester, explorationId, type, pending);
        try {
            aiGenerationExecutor.execute(() -> regenerateOne(requester, explorationId, type, material.getId(),
                exploration.getAiRunId(), aiPrompt, regenPrompt, List.copyOf(others)));
        } catch (RuntimeException e) {
            log.error("장면 재생성 작업을 큐에 등록하지 못했습니다 explorationId={} type={}", explorationId, type, e);
            explorationService.addGeneration(requester, explorationId, type,
                SceneGenerationModel.failed("AI_SERVER_UNAVAILABLE", "AI 생성 작업을 시작하지 못했어요.", 0, regenPrompt));
        }
        PlaySceneModel scene = updated.scene(type).orElseThrow();
        return new ExplorationInfo.Regenerated(updated.getId(), toScene(scene, pending));
    }

    /** 503 — 로그인 필요, 세 장면 모두 성공해야 저장 */
    public ExplorationInfo.Saved save(Requester requester, Long explorationId) {
        try {
            ExplorationModel exploration = explorationService.save(requester, explorationId);
            return new ExplorationInfo.Saved(exploration.getId(), exploration.getMaterial().getId(),
                exploration.getUserId(), true, Times.iso(exploration.getSavedAt()));
        } catch (CoreException e) {
            throw e;
        } catch (RuntimeException e) {
            log.error("결과 저장 실패 explorationId={}", explorationId, e);
            throw new CoreException(ErrorType.RESULT_SAVE_FAILED);
        }
    }

    // ---------------------------------------------------------------- helpers

    private void generateAll(Requester requester, Long explorationId, Long materialId, String prompt) {
        try {
            MaterialModel material = materialService.getOwned(requester, materialId);
            List<SceneDraft> drafts = playGenerator.generate(materialId, MaterialFacade.toAiMaterial(material),
                materialFacade.imageUrls(material), ExplorationModel.SCENE_TYPES, prompt);
            Map<SceneType, SceneDraft> byType = new EnumMap<>(SceneType.class);
            drafts.forEach(d -> byType.put(d.sceneType(), d));
            String aiRunId = drafts.stream().map(SceneDraft::aiRunId).filter(v -> v != null && !v.isBlank())
                .findFirst().orElse(null);
            for (SceneType type : ExplorationModel.SCENE_TYPES) {
                SceneDraft draft = byType.getOrDefault(type, SceneDraft.invalid(type));
                explorationService.addGeneration(requester, explorationId, type, toGeneration(draft, prompt), aiRunId);
            }
        } catch (Exception e) {
            log.error("AI 전체 생성 실패 explorationId={}", explorationId, e);
            failPending(requester, explorationId, ExplorationModel.SCENE_TYPES, prompt);
        }
    }

    private void regenerateOne(Requester requester, Long explorationId, SceneType type, Long materialId,
                               String aiRunId, String aiPrompt, String generationPrompt,
                               List<PlayGenerator.OtherScene> otherScenes) {
        try {
            MaterialModel material = materialService.getOwned(requester, materialId);
            SceneDraft draft = playGenerator.generateScene(aiRunId, type, MaterialFacade.toAiMaterial(material),
                materialFacade.imageUrls(material), aiPrompt, otherScenes);
            SceneGenerationModel generated = toGeneration(draft, generationPrompt);
            explorationService.addGeneration(requester, explorationId, type, generated, draft.aiRunId());
        } catch (Exception e) {
            log.error("AI 장면 재생성 실패 explorationId={} type={}", explorationId, type, e);
            explorationService.addGeneration(requester, explorationId, type,
                SceneGenerationModel.failed("SCENE_GENERATION_FAILED", ErrorType.AI_GENERATION_FAILED.getMessage(), 0, generationPrompt));
        }
    }

    private void failPending(Requester requester, Long explorationId, List<SceneType> types, String prompt) {
        for (SceneType type : types) {
            try {
                ExplorationModel current = explorationService.getOwned(requester, explorationId);
                boolean pending = current.scene(type).flatMap(PlaySceneModel::latest).map(SceneGenerationModel::isPending).orElse(false);
                if (pending) explorationService.addGeneration(requester, explorationId, type,
                    SceneGenerationModel.failed("AI_GENERATION_FAILED", ErrorType.AI_GENERATION_FAILED.getMessage(), 0, prompt));
            } catch (Exception e) {
                log.error("AI 실패 상태 저장 실패 explorationId={} type={}", explorationId, type, e);
            }
        }
    }

    private void checkAiAvailable(Requester requester) {
        if (!properties.ai().enabled()) {
            throw new CoreException(ErrorType.AI_DISABLED);
        }
        rateLimiter.acquireOrThrow("ai:" + requester.key(), properties.ai().rateLimitPerHour(), Duration.ofHours(1),
            ErrorType.AI_RATE_LIMITED);
    }

    /** AI 결과 → 생성 이력. 성공은 필수값 확인 + 이미지 저장까지 끝나야 확정 */
    private SceneGenerationModel toGeneration(SceneDraft draft, String additionalPrompt) {
        if (!draft.success()) {
            return SceneGenerationModel.failed(draft.errorCode(), draft.errorMessage(), draft.attemptCount(), additionalPrompt);
        }
        if (isBlank(draft.title()) || isBlank(draft.description()) || isBlank(draft.imageBase64())) {
            return invalid(draft, additionalPrompt);
        }
        byte[] image;
        try {
            String b64 = draft.imageBase64();
            int comma = b64.indexOf(',');
            if (b64.startsWith("data:") && comma > 0) {
                b64 = b64.substring(comma + 1);
            }
            image = Base64.getMimeDecoder().decode(b64);
        } catch (IllegalArgumentException e) {
            return invalid(draft, additionalPrompt);
        }
        String mime = FileStorage.sniffImageType(image);
        if (mime == null) {
            return invalid(draft, additionalPrompt);
        }
        String key = "scenes/" + UUID.randomUUID() + ("image/png".equals(mime) ? ".png" : ".jpg");
        try {
            fileStorage.put(key, image, mime);
        } catch (Exception e) {
            log.error("장면 이미지 저장 실패", e);
            return SceneGenerationModel.failed(ErrorType.SCENE_IMAGE_SAVE_FAILED.getCode(),
                ErrorType.SCENE_IMAGE_SAVE_FAILED.getMessage(), draft.attemptCount(), additionalPrompt);
        }
        return SceneGenerationModel.success(draft, key, additionalPrompt);
    }

    private static SceneGenerationModel invalid(SceneDraft draft, String additionalPrompt) {
        return SceneGenerationModel.failed(ErrorType.SCENE_INVALID_RESPONSE.getCode(),
            ErrorType.SCENE_INVALID_RESPONSE.getMessage(), draft.attemptCount(), additionalPrompt);
    }

    private ExplorationInfo.Detail toDetail(ExplorationModel e) {
        return toDetail(e, false);
    }

    private ExplorationInfo.Detail toDetail(ExplorationModel e, boolean latest) {
        List<ExplorationInfo.Scene> scenes = ExplorationModel.SCENE_TYPES.stream()
            .map(type -> e.scene(type).map(scene -> toScene(scene,
                (latest ? scene.latest() : scene.displayed()).orElse(null))).orElse(null))
            .filter(Objects::nonNull)
            .toList();
        return new ExplorationInfo.Detail(e.getId(), e.getMaterial().getId(), e.getStatus().name(), e.isSaved(), scenes);
    }

    private ExplorationInfo.Scene toScene(PlaySceneModel scene, SceneGenerationModel g) {
        if (g == null) {
            return new ExplorationInfo.Scene(scene.getId(), null, scene.getSceneType().name(), "FAILED",
                null, null, null, null, List.of(), List.of(), List.of(), List.of(), null, null, null,
                sceneError(ErrorType.SCENE_GENERATION_FAILED.getCode(), null));
        }
        boolean ok = g.isSuccess();
        return new ExplorationInfo.Scene(scene.getId(), g.getId(), scene.getSceneType().name(), g.getStatus().name(),
            g.getTitle(), g.getDescription(), g.usageTransition(), g.getImageCaption(),
            g.getUsedFeatures(), g.getCombinedMaterials(), g.getPlayExtensions(), g.getPreUseChecks(),
            ok && g.getImageS3() != null ? fileStorage.presignGet(g.getImageS3(), IMAGE_URL_TTL) : null,
            g.getQualityStatus(), g.getAttemptCount(),
            ok || g.isPending() ? null : sceneError(g.getErrorCode(), g.getErrorMessage()));
    }

    /** retryable: 입력 자체가 막힌 경우(AI_CONTENT_BLOCKED)만 false */
    private static ExplorationInfo.SceneError sceneError(String code, String message) {
        String c = code != null ? code : ErrorType.SCENE_GENERATION_FAILED.getCode();
        String m = message != null ? message : ErrorType.fromCode(c).getMessage();
        return new ExplorationInfo.SceneError(c, m, !ErrorType.AI_CONTENT_BLOCKED.getCode().equals(c));
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String blankToNull(String s) {
        return isBlank(s) ? null : s.trim();
    }
}
