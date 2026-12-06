package com.loopers.domain.ai;

import com.loopers.domain.exploration.SceneType;

import java.util.List;
import java.util.Map;

/**
 * 놀이 장면 생성 포트. 구현체는 infrastructure/ai (FastAPI 내부 호출).
 * 연결 실패·시간 초과는 CoreException(AI_SERVER_UNAVAILABLE / AI_TIMEOUT ...) 으로 던진다.
 */
public interface PlayGenerator {

    record OtherScene(SceneType sceneType, String title) {
    }

    /** 702: 세 장면 생성 */
    List<SceneDraft> generate(Long materialId, Map<String, Object> material, List<String> imageRefs,
                              List<SceneType> sceneTypes, String additionalPrompt);

    /** 703: 한 장면 생성 */
    SceneDraft generateScene(String aiRunId, SceneType sceneType, Map<String, Object> material, List<String> imageRefs,
                             String additionalPrompt, List<OtherScene> otherScenes);
}
