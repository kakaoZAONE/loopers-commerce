package com.loopers.domain.exploration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.loopers.domain.BaseEntity;
import com.loopers.domain.ai.SceneDraft;
import com.loopers.support.jpa.StringListConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.ArrayList;
import java.util.List;

/**
 * ERD: materials_play_scene_generation — 장면 생성 이력. 덮어쓰지 않고 계속 쌓는다.
 * 성공 이력은 이미지 저장까지 끝난 경우에만 만든다.
 */
@Getter
@Entity
@Table(name = "materials_play_scene_generation")
public class SceneGenerationModel extends BaseEntity {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "materials_play_scene_id", nullable = false)
    private PlaySceneModel scene;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private GenerationStatus status;

    /** 개별 장면 재생성 때 입력한 추가 조건 (11/29 기획: 생성 이력 단위 저장) */
    @Column(name = "additional_prompt", length = 500)
    private String additionalPrompt;

    @Column(length = 200)
    private String title;

    @Column(name = "usage_change", length = 500)
    private String usageChange;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "image_caption", length = 500)
    private String imageCaption;

    @Convert(converter = StringListConverter.class)
    @Column(name = "used_features", columnDefinition = "TEXT")
    private List<String> usedFeatures = new ArrayList<>();

    @Convert(converter = StringListConverter.class)
    @Column(name = "combined_materials", columnDefinition = "TEXT")
    private List<String> combinedMaterials = new ArrayList<>();

    @Convert(converter = StringListConverter.class)
    @Column(name = "play_extensions", columnDefinition = "TEXT")
    private List<String> playExtensions = new ArrayList<>();

    @Convert(converter = StringListConverter.class)
    @Column(name = "pre_use_checks", columnDefinition = "TEXT")
    private List<String> preUseChecks = new ArrayList<>();

    @Column(name = "image_s3", length = 500)
    private String imageS3;

    @Column(name = "quality_status", length = 30)
    private String qualityStatus;

    @Column(name = "quality_reason", length = 500)
    private String qualityReason;

    @Column(name = "attempt_count")
    private Integer attemptCount;

    @Column(name = "error_code", length = 60)
    private String errorCode;

    @Column(name = "error_message", length = 500)
    private String errorMessage;

    protected SceneGenerationModel() {
    }

    public static SceneGenerationModel pending(String additionalPrompt) {
        SceneGenerationModel g = new SceneGenerationModel();
        g.status = GenerationStatus.PENDING;
        g.additionalPrompt = additionalPrompt;
        return g;
    }

    public static SceneGenerationModel success(SceneDraft draft, String imageKey, String additionalPrompt) {
        SceneGenerationModel g = new SceneGenerationModel();
        g.status = GenerationStatus.SUCCESS;
        g.additionalPrompt = additionalPrompt;
        g.title = truncate(draft.title(), 200);
        g.usageChange = toJson(draft.usageTransition());
        g.description = draft.description();
        g.imageCaption = truncate(draft.imageCaption(), 500);
        g.usedFeatures = copy(draft.appliedFeatures());
        g.combinedMaterials = copy(draft.combinedMaterials());
        g.playExtensions = copy(draft.playExtensions());
        g.preUseChecks = copy(draft.preUseChecks());
        g.imageS3 = imageKey;
        g.qualityStatus = draft.qualityStatus();
        g.qualityReason = truncate(draft.qualityReason(), 500);
        g.attemptCount = draft.attemptCount();
        return g;
    }

    public static SceneGenerationModel failed(String errorCode, String errorMessage, Integer attemptCount,
                                              String additionalPrompt) {
        SceneGenerationModel g = new SceneGenerationModel();
        g.status = GenerationStatus.FAILED;
        g.additionalPrompt = additionalPrompt;
        g.errorCode = errorCode;
        g.errorMessage = truncate(errorMessage, 500);
        g.attemptCount = attemptCount;
        return g;
    }

    void assignTo(PlaySceneModel scene) {
        this.scene = scene;
    }

    public boolean isSuccess() {
        return status == GenerationStatus.SUCCESS;
    }

    public boolean isPending() {
        return status == GenerationStatus.PENDING;
    }

    /** 생성 순서 키. 아직 저장 전(id 0/null)이면 가장 최신으로 본다 */
    long orderKey() {
        Long id = getId();
        return id == null || id == 0L ? Long.MAX_VALUE : id;
    }

    public UsageTransition usageTransition() {
        if (usageChange == null || usageChange.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readValue(usageChange, UsageTransition.class);
        } catch (Exception e) {
            return null;
        }
    }

    private static String toJson(UsageTransition u) {
        if (u == null) {
            return null;
        }
        try {
            UsageTransition safe = new UsageTransition(truncate(u.from(), 200), truncate(u.to(), 200));
            return MAPPER.writeValueAsString(safe);
        } catch (Exception e) {
            return null;
        }
    }

    private static List<String> copy(List<String> list) {
        return list == null ? new ArrayList<>() : new ArrayList<>(list);
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
