package com.loopers.domain.exploration;

import com.loopers.domain.ai.SceneDraft;
import com.loopers.domain.material.MaterialContent;
import com.loopers.domain.material.MaterialModel;
import com.loopers.support.error.CoreException;
import com.loopers.support.error.ErrorType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExplorationModelTest {

    private static MaterialModel material() {
        MaterialContent c = new MaterialContent("원단 심", "종이관", null, List.of(), null, List.of(), null,
            null, null, List.of(), null, null, null);
        return new MaterialModel(null, "g", c, List.of("uploads/a.jpg"));
    }

    private static SceneGenerationModel ok(SceneType type) {
        SceneDraft draft = new SceneDraft(type, true, "제목", new UsageTransition("심", "통로"), "설명", "캡션",
            List.of("속이 빔"), List.of(), List.of(), List.of(), "base64", "image/png", "PASSED", null, 1, null, null, "run-1");
        return SceneGenerationModel.success(draft, "scenes/x.png", null);
    }

    private static SceneGenerationModel fail() {
        return SceneGenerationModel.failed("SCENE_GENERATION_FAILED", "실패", 1, null);
    }

    private static ExplorationModel exploration(SceneGenerationModel explore, SceneGenerationModel transform,
                                                SceneGenerationModel combine) {
        ExplorationModel e = new ExplorationModel(material(), null, "g", null);
        e.addScene(SceneType.EXPLORE, explore);
        e.addScene(SceneType.TRANSFORM, transform);
        e.addScene(SceneType.COMBINE, combine);
        e.recalculateStatus();
        return e;
    }

    @DisplayName("세 장면이 모두 성공하면 COMPLETED 다.")
    @Test
    void completed_whenAllSucceed() {
        ExplorationModel e = exploration(ok(SceneType.EXPLORE), ok(SceneType.TRANSFORM), ok(SceneType.COMBINE));
        assertThat(e.getStatus()).isEqualTo(ExplorationStatus.COMPLETED);
    }

    @DisplayName("일부만 성공하면 PARTIAL_SUCCESS, 모두 실패하면 FAILED 다.")
    @Test
    void partialAndFailed() {
        assertThat(exploration(ok(SceneType.EXPLORE), fail(), ok(SceneType.COMBINE)).getStatus())
            .isEqualTo(ExplorationStatus.PARTIAL_SUCCESS);
        assertThat(exploration(fail(), fail(), fail()).getStatus()).isEqualTo(ExplorationStatus.FAILED);
    }

    @DisplayName("실패한 장면을 다시 만들어 성공하면 COMPLETED 로 바뀐다.")
    @Test
    void becomesCompleted_afterRegenerateSuccess() {
        ExplorationModel e = exploration(ok(SceneType.EXPLORE), fail(), ok(SceneType.COMBINE));
        e.scene(SceneType.TRANSFORM).orElseThrow().addGeneration(ok(SceneType.TRANSFORM));
        e.recalculateStatus();
        assertThat(e.getStatus()).isEqualTo(ExplorationStatus.COMPLETED);
    }

    @DisplayName("재생성에 실패해도 기존 성공 장면이 계속 표시된다.")
    @Test
    void keepsPreviousSuccess_whenRegenerateFails() {
        SceneGenerationModel first = ok(SceneType.EXPLORE);
        ExplorationModel e = exploration(first, ok(SceneType.TRANSFORM), ok(SceneType.COMBINE));
        PlaySceneModel scene = e.scene(SceneType.EXPLORE).orElseThrow();
        scene.addGeneration(fail());
        e.recalculateStatus();
        assertThat(scene.displayed()).containsSame(first);
        assertThat(e.getStatus()).isEqualTo(ExplorationStatus.COMPLETED);
    }

    @DisplayName("실패한 장면이 있으면 저장할 수 없다.")
    @Test
    void cannotSave_whenNotComplete() {
        ExplorationModel e = exploration(ok(SceneType.EXPLORE), fail(), ok(SceneType.COMBINE));
        CoreException ex = assertThrows(CoreException.class, e::save);
        assertThat(ex.getErrorType()).isEqualTo(ErrorType.RESULT_NOT_COMPLETE);
        assertThat(e.isSaved()).isFalse();
    }
}
package com.loopers.domain.exploration;

import com.loopers.domain.ai.SceneDraft;
import com.loopers.domain.material.MaterialContent;
import com.loopers.domain.material.MaterialModel;
import com.loopers.support.error.CoreException;
import com.loopers.support.error.ErrorType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExplorationModelTest {

    private static MaterialModel material() {
        MaterialContent c = new MaterialContent("원단 심", "종이관", null, List.of(), null, List.of(), null,
            null, null, List.of(), null, null, null);
        return new MaterialModel(null, "g", c, List.of("uploads/a.jpg"));
    }

    private static SceneGenerationModel ok(SceneType type) {
        SceneDraft draft = new SceneDraft(type, true, "제목", new UsageTransition("심", "통로"), "설명", "캡션",
            List.of("속이 빔"), List.of(), List.of(), List.of(), "base64", "image/png", "PASSED", null, 1, null, null);
        return SceneGenerationModel.success(draft, "scenes/x.png", null);
    }

    private static SceneGenerationModel fail() {
        return SceneGenerationModel.failed("SCENE_GENERATION_FAILED", "실패", 1, null);
    }

    private static ExplorationModel exploration(SceneGenerationModel explore, SceneGenerationModel transform,
                                                SceneGenerationModel combine) {
        ExplorationModel e = new ExplorationModel(material(), null, "g", null);
        e.addScene(SceneType.EXPLORE, explore);
        e.addScene(SceneType.TRANSFORM, transform);
        e.addScene(SceneType.COMBINE, combine);
        e.recalculateStatus();
        return e;
    }

    @DisplayName("세 장면이 모두 성공하면 COMPLETED 다.")
    @Test
    void completed_whenAllSucceed() {
        ExplorationModel e = exploration(ok(SceneType.EXPLORE), ok(SceneType.TRANSFORM), ok(SceneType.COMBINE));
        assertThat(e.getStatus()).isEqualTo(ExplorationStatus.COMPLETED);
    }

    @DisplayName("일부만 성공하면 PARTIAL_SUCCESS, 모두 실패하면 FAILED 다.")
    @Test
    void partialAndFailed() {
        assertThat(exploration(ok(SceneType.EXPLORE), fail(), ok(SceneType.COMBINE)).getStatus())
            .isEqualTo(ExplorationStatus.PARTIAL_SUCCESS);
        assertThat(exploration(fail(), fail(), fail()).getStatus()).isEqualTo(ExplorationStatus.FAILED);
    }

    @DisplayName("실패한 장면을 다시 만들어 성공하면 COMPLETED 로 바뀐다.")
    @Test
    void becomesCompleted_afterRegenerateSuccess() {
        ExplorationModel e = exploration(ok(SceneType.EXPLORE), fail(), ok(SceneType.COMBINE));
        e.scene(SceneType.TRANSFORM).orElseThrow().addGeneration(ok(SceneType.TRANSFORM));
        e.recalculateStatus();
        assertThat(e.getStatus()).isEqualTo(ExplorationStatus.COMPLETED);
    }

    @DisplayName("재생성에 실패해도 기존 성공 장면이 계속 표시된다.")
    @Test
    void keepsPreviousSuccess_whenRegenerateFails() {
        SceneGenerationModel first = ok(SceneType.EXPLORE);
        ExplorationModel e = exploration(first, ok(SceneType.TRANSFORM), ok(SceneType.COMBINE));
        PlaySceneModel scene = e.scene(SceneType.EXPLORE).orElseThrow();
        scene.addGeneration(fail());
        e.recalculateStatus();
        assertThat(scene.displayed()).containsSame(first);
        assertThat(e.getStatus()).isEqualTo(ExplorationStatus.COMPLETED);
    }

    @DisplayName("실패한 장면이 있으면 저장할 수 없다.")
    @Test
    void cannotSave_whenNotComplete() {
        ExplorationModel e = exploration(ok(SceneType.EXPLORE), fail(), ok(SceneType.COMBINE));
        CoreException ex = assertThrows(CoreException.class, e::save);
        assertThat(ex.getErrorType()).isEqualTo(ErrorType.RESULT_NOT_COMPLETE);
        assertThat(e.isSaved()).isFalse();
    }
}
