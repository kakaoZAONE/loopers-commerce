package com.loopers.domain.exploration;

import com.loopers.domain.BaseEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * ERD: materials_play_scene (UNIQUE exploration + scene_type).
 * 재생성해도 같은 sceneId 를 유지하고, 결과는 생성 이력(generation)으로 쌓는다.
 */
@Getter
@Entity
@Table(name = "materials_play_scene", uniqueConstraints =
    @UniqueConstraint(name = "uk_scene_exploration_type", columnNames = {"materials_exploration_id", "scene_type"}))
public class PlaySceneModel extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "materials_exploration_id", nullable = false)
    private ExplorationModel exploration;

    @Enumerated(EnumType.STRING)
    @Column(name = "scene_type", nullable = false, length = 20)
    private SceneType sceneType;

    /** 결과 저장 시점에 고정된 생성 이력 ID */
    @Column(name = "saved_generation_id")
    private Long savedGenerationId;

    @OneToMany(mappedBy = "scene", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<SceneGenerationModel> generations = new ArrayList<>();

    protected PlaySceneModel() {
    }

    PlaySceneModel(ExplorationModel exploration, SceneType sceneType) {
        this.exploration = exploration;
        this.sceneType = sceneType;
    }

    public void addGeneration(SceneGenerationModel generation) {
        generation.assignTo(this);
        generations.add(generation);
    }

    public Optional<SceneGenerationModel> latestSuccess() {
        return generations.stream()
            .filter(SceneGenerationModel::isSuccess)
            .max(Comparator.comparingLong(SceneGenerationModel::orderKey));
    }

    public Optional<SceneGenerationModel> latest() {
        return generations.stream().max(Comparator.comparingLong(SceneGenerationModel::orderKey));
    }

    /**
     * 화면에 보여줄 생성 이력 (명세 402):
     * 저장된 탐색 → saved_generation_id / 미저장 → 최신 성공 / 성공이 없으면 최신 실패(오류 표시)
     */
    public Optional<SceneGenerationModel> displayed() {
        if (exploration.isSaved() && savedGenerationId != null) {
            Optional<SceneGenerationModel> saved = generations.stream()
                .filter(g -> savedGenerationId.equals(g.getId()))
                .findFirst();
            if (saved.isPresent()) {
                return saved;
            }
        }
        Optional<SceneGenerationModel> latest = latest();
        if (latest.filter(SceneGenerationModel::isPending).isPresent()) return latest;
        return latestSuccess().or(this::latest);
    }

    void markSaved() {
        latestSuccess().ifPresent(g -> this.savedGenerationId = g.getId());
    }
}
