package com.loopers.domain.exploration;

import com.loopers.domain.BaseEntity;
import com.loopers.domain.material.MaterialModel;
import com.loopers.support.error.CoreException;
import com.loopers.support.error.ErrorType;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.Getter;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * ERD: materials_exploration.
 * DB 에 생성 이력이 남는 것과 '내 탐색 기록'에 저장(saved_at)되는 것은 별개다.
 */
@Getter
@Entity
@Table(name = "materials_exploration", indexes = {
    @Index(name = "idx_exploration_material", columnList = "materials_id"),
    @Index(name = "idx_exploration_user", columnList = "user_id"),
    @Index(name = "idx_exploration_guest", columnList = "guest_token")
})
public class ExplorationModel extends BaseEntity {

    public static final List<SceneType> SCENE_TYPES = List.of(SceneType.EXPLORE, SceneType.TRANSFORM, SceneType.COMBINE);

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "materials_id", nullable = false)
    private MaterialModel material;

    @Column(name = "user_id")
    private Long userId;

    @Column(name = "guest_token", length = 64)
    private String guestToken;

    /** 전체 탐색 추가 조건 (탐색 단위 저장) */
    @Column(name = "additional_prompt", length = 500)
    private String additionalPrompt;

    /** AI 서버가 저장한 중간 결과 실행 ID. 한 장면 재생성에서 후보와 사용 이력을 이어 쓴다. */
    @Column(name = "ai_run_id", length = 100)
    private String aiRunId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ExplorationStatus status;

    @Column(name = "saved_at")
    private ZonedDateTime savedAt;

    @OneToMany(mappedBy = "exploration", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<PlaySceneModel> scenes = new ArrayList<>();

    protected ExplorationModel() {
    }

    public ExplorationModel(MaterialModel material, Long userId, String guestToken, String additionalPrompt) {
        if (userId == null && guestToken == null) {
            throw new CoreException(ErrorType.AUTH_REQUIRED);
        }
        this.material = material;
        this.userId = userId;
        this.guestToken = userId != null ? null : guestToken;
        this.additionalPrompt = additionalPrompt;
        this.status = ExplorationStatus.PROCESSING;
    }

    public PlaySceneModel addScene(SceneType type, SceneGenerationModel firstGeneration) {
        PlaySceneModel scene = new PlaySceneModel(this, type);
        scene.addGeneration(firstGeneration);
        scenes.add(scene);
        return scene;
    }

    public Optional<PlaySceneModel> scene(SceneType type) {
        return scenes.stream().filter(s -> s.getSceneType() == type).findFirst();
    }

    public boolean isSaved() {
        return savedAt != null;
    }

    public void updateAiRunId(String aiRunId) {
        if (aiRunId != null && !aiRunId.isBlank()) {
            this.aiRunId = aiRunId.trim();
        }
    }

    public boolean isDeleted() {
        return getDeletedAt() != null;
    }

    public boolean isComplete() {
        return scenes.size() == SCENE_TYPES.size() && scenes.stream().allMatch(s -> s.latestSuccess().isPresent());
    }

    /** 장면별 성공 이력 유무로 전체 상태 계산 (전체 성공 / 일부 / 전체 실패) */
    public void recalculateStatus() {
        if (scenes.stream().anyMatch(s -> s.latest().map(SceneGenerationModel::isPending).orElse(false))) {
            status = ExplorationStatus.PROCESSING;
            return;
        }
        long ok = scenes.stream().filter(s -> s.latestSuccess().isPresent()).count();
        if (ok > 0 && ok == scenes.size()) {
            status = ExplorationStatus.COMPLETED;
        } else if (ok > 0) {
            status = ExplorationStatus.PARTIAL_SUCCESS;
        } else {
            status = ExplorationStatus.FAILED;
        }
    }

    /**
     * 결과 저장: 세 장면 모두 성공해야 하고, 장면별 최신 성공 결과로 저장본을 갱신한다.
     * 다시 저장해도 최초 저장 시각은 유지.
     */
    public void save() {
        if (!isComplete()) {
            throw new CoreException(ErrorType.RESULT_NOT_COMPLETE);
        }
        scenes.forEach(PlaySceneModel::markSaved);
        if (savedAt == null) {
            savedAt = ZonedDateTime.now();
        }
        recalculateStatus();
    }

    public void attachToUser(Long userId) {
        this.userId = userId;
        this.guestToken = null;
    }

    /** 탐색과 하위 장면에 deleted_at 기록 (멱등) */
    public void softDelete() {
        delete();
        scenes.forEach(PlaySceneModel::delete);
    }
}
