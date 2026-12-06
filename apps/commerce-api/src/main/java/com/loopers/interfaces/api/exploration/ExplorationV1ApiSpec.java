package com.loopers.interfaces.api.exploration;

import com.loopers.application.exploration.ExplorationInfo;
import com.loopers.interfaces.api.ApiResponse;
import com.loopers.support.auth.Requester;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "04 · 놀이 생성 / 결과")
public interface ExplorationV1ApiSpec {

    @Operation(summary = "새 전체 탐색 생성 (401)",
        description = "externalAiConsent=true 필수. MVP 동기. 일부 실패 시 result.status=PARTIAL_SUCCESS")
    ApiResponse<ExplorationV1Dto.ExplorationResponse> create(Long materialId, ExplorationV1Dto.CreateRequest request,
                                                             String idempotencyKey,
                                                             @Parameter(hidden = true) Requester requester);

    @Operation(summary = "탐색 결과 상세 조회 (402)", description = "소재 정보는 206 으로 조회. latest=true면 재생성 상태를 포함해 가장 최근 생성 이력을 조회")
    ApiResponse<ExplorationV1Dto.ExplorationResponse> get(Long explorationId,
                                                          @Parameter(description = "저장된 결과보다 최신 생성 이력을 우선 조회") boolean latest,
                                                          @Parameter(hidden = true) Requester requester);

    @Operation(summary = "장면 하나 다시 만들기 (403)",
        description = "같은 sceneId 유지. 실패하면 502 + 기존 장면 유지 (result 에 실패 정보)")
    ApiResponse<ExplorationV1Dto.RegenerateResponse> regenerate(Long explorationId, String sceneType,
                                                                ExplorationV1Dto.RegenerateRequest request,
                                                                String idempotencyKey,
                                                                @Parameter(hidden = true) Requester requester);

    @Operation(summary = "탐색 결과 계정 저장 (503)", description = "로그인 필요. 세 장면 모두 성공해야 저장")
    ApiResponse<ExplorationInfo.Saved> save(Long explorationId, @Parameter(hidden = true) Requester requester);
}
