package com.loopers.interfaces.api.exploration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loopers.application.exploration.ExplorationFacade;
import com.loopers.application.exploration.ExplorationInfo;
import com.loopers.interfaces.api.ApiResponse;
import com.loopers.support.auth.Requester;
import com.loopers.support.error.CoreException;
import com.loopers.support.guard.IdempotencyStore;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RequiredArgsConstructor
@RestController
public class ExplorationV1Controller implements ExplorationV1ApiSpec {

    private final ExplorationFacade explorationFacade;
    private final IdempotencyStore idempotencyStore;
    private final ObjectMapper objectMapper;

    @PostMapping("/api/v1/materials/{materialId}/explorations")
    @ResponseStatus(HttpStatus.CREATED)
    @Override
    public ApiResponse<ExplorationV1Dto.ExplorationResponse> create(
        @PathVariable("materialId") Long materialId,
        @Valid @RequestBody ExplorationV1Dto.CreateRequest request,
        @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
        Requester requester
    ) {
        String key = idempotencyKey == null ? null : requester.key() + ":create:" + materialId + ":" + idempotencyKey;
        ExplorationInfo.Detail detail = idempotencyStore.execute(key, fingerprint(request), () ->
            explorationFacade.create(requester, materialId, request.additionalPrompt(), request.externalAiConsent()));
        return ApiResponse.created("새 전체 탐색 생성 성공", ExplorationV1Dto.ExplorationResponse.from(detail));
    }

    @GetMapping("/api/v1/explorations/{explorationId}")
    @Override
    public ApiResponse<ExplorationV1Dto.ExplorationResponse> get(@PathVariable("explorationId") Long explorationId,
                                                                 @RequestParam(value = "latest", defaultValue = "false") boolean latest,
                                                                 Requester requester) {
        return ApiResponse.success("탐색 결과 상세 조회 성공",
            ExplorationV1Dto.ExplorationResponse.from(explorationFacade.get(requester, explorationId, latest)));
    }

    @PostMapping("/api/v1/explorations/{explorationId}/scenes/{sceneType}/regenerate")
    @Override
    public ApiResponse<ExplorationV1Dto.RegenerateResponse> regenerate(
        @PathVariable("explorationId") Long explorationId,
        @PathVariable("sceneType") String sceneType,
        @Valid @RequestBody(required = false) ExplorationV1Dto.RegenerateRequest request,
        @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
        Requester requester
    ) {
        String prompt = request != null ? request.additionalPrompt() : null;
        String key = idempotencyKey == null ? null
            : requester.key() + ":regen:" + explorationId + ":" + sceneType + ":" + idempotencyKey;
        ExplorationInfo.Regenerated result;
        try {
            result = idempotencyStore.execute(key, String.valueOf(prompt), () ->
                explorationFacade.regenerate(requester, explorationId, sceneType, prompt));
        } catch (CoreException e) {
            // 재생성 실패: 실패한 생성 정보를 성공 응답과 같은 평평한 구조로 result 에 담는다
            if (e.getData() instanceof ExplorationInfo.Regenerated failed) {
                throw new CoreException(e.getErrorType(), e.getCustomMessage(), ExplorationV1Dto.RegenerateResponse.from(failed));
            }
            throw e;
        }
        return ApiResponse.success("장면 하나 다시 만들기 성공", ExplorationV1Dto.RegenerateResponse.from(result));
    }

    @PostMapping("/api/v1/explorations/{explorationId}/save")
    @Override
    public ApiResponse<ExplorationInfo.Saved> save(@PathVariable("explorationId") Long explorationId, Requester requester) {
        return ApiResponse.success("탐색 결과 저장 성공", explorationFacade.save(requester, explorationId));
    }

    private String fingerprint(Object body) {
        try {
            return objectMapper.writeValueAsString(body);
        } catch (Exception e) {
            return String.valueOf(body);
        }
    }
}
