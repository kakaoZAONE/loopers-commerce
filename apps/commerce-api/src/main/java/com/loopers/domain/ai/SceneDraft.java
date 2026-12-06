package com.loopers.domain.ai;

import com.loopers.domain.exploration.SceneType;
import com.loopers.domain.exploration.UsageTransition;

import java.util.List;

/**
 * AI 서버가 돌려준 장면 하나 (명세 702 scenes[] 항목). 이미지는 아직 저장 전 상태.
 */
public record SceneDraft(
    SceneType sceneType,
    boolean success,
    String title,
    UsageTransition usageTransition,
    String description,
    String imageCaption,
    List<String> appliedFeatures,
    List<String> combinedMaterials,
    List<String> playExtensions,
    List<String> preUseChecks,
    String imageBase64,
    String mimeType,
    String qualityStatus,
    String qualityReason,
    Integer attemptCount,
    String errorCode,
    String errorMessage,
    String aiRunId
) {
    public static SceneDraft invalid(SceneType type) {
        return new SceneDraft(type, false, null, null, null, null, List.of(), List.of(), List.of(), List.of(),
            null, null, null, null, null, "SCENE_INVALID_RESPONSE", "장면 생성 결과가 올바르지 않아요.", null);
    }
}
