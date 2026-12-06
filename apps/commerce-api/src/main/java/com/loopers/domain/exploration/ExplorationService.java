package com.loopers.domain.exploration;

import com.loopers.domain.material.MaterialModel;
import com.loopers.domain.material.MaterialService;
import com.loopers.support.auth.Requester;
import com.loopers.support.error.CoreException;
import com.loopers.support.error.ErrorType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@RequiredArgsConstructor
@Component
public class ExplorationService {

    private final ExplorationRepository explorationRepository;
    private final MaterialService materialService;

    /** 401: 새 탐색 기록 생성 (세 장면의 첫 생성 이력 포함). 다시 탐색해도 기존 기록은 덮어쓰지 않는다 */
    @Transactional
    public ExplorationModel create(Requester requester, Long materialId, String additionalPrompt,
                                   Map<SceneType, SceneGenerationModel> generations) {
        MaterialModel material = materialService.getOwned(requester, materialId);
        ExplorationModel exploration = new ExplorationModel(material, requester.userId(), requester.guestHash(), additionalPrompt);
        for (SceneType type : ExplorationModel.SCENE_TYPES) {
            exploration.addScene(type, generations.get(type));
        }
        exploration.recalculateStatus();
        return explorationRepository.save(exploration);
    }

    /** 소유권 + 삭제 여부 + 게스트 만료 확인 */
    @Transactional(readOnly = true)
    public ExplorationModel getOwned(Requester requester, Long explorationId) {
        requester.requireSession();
        ExplorationModel exploration = explorationRepository.find(explorationId)
            .filter(e -> !e.isDeleted())
            .orElseThrow(() -> new CoreException(ErrorType.EXPLORATION_NOT_FOUND));
        if (!requester.owns(exploration.getUserId(), exploration.getGuestToken())) {
            throw new CoreException(ErrorType.RESULT_ACCESS_DENIED);
        }
        if (exploration.getUserId() == null && materialService.isGuestExpired(exploration.getCreatedAt())) {
            throw new CoreException(ErrorType.GUEST_RESULT_EXPIRED);
        }
        initialize(exploration);
        return exploration;
    }

    /** open-in-view=false 라 트랜잭션 밖(Facade)에서 쓸 연관 데이터를 미리 로딩 */
    private static void initialize(ExplorationModel exploration) {
        exploration.getMaterial().getImages().size();
        exploration.getScenes().forEach(scene -> scene.getGenerations().size());
    }

    /** 403: 장면 하나에 새 생성 이력 추가. 실패 이력이어도 기존 성공 이력은 그대로 남는다 */
    @Transactional
    public ExplorationModel addGeneration(Requester requester, Long explorationId, SceneType type,
                                          SceneGenerationModel generation) {
        return addGeneration(requester, explorationId, type, generation, null);
    }

    /** 생성 결과와 AI run_id를 한 트랜잭션으로 저장해 다음 선택 재생성에 사용한다. */
    @Transactional
    public ExplorationModel addGeneration(Requester requester, Long explorationId, SceneType type,
                                          SceneGenerationModel generation, String aiRunId) {
        ExplorationModel exploration = getOwned(requester, explorationId);
        PlaySceneModel scene = exploration.scene(type)
            .orElseThrow(() -> new CoreException(ErrorType.EXPLORATION_NOT_FOUND, "장면을 찾을 수 없어요."));
        scene.addGeneration(generation);
        exploration.updateAiRunId(aiRunId);
        exploration.recalculateStatus();
        return explorationRepository.save(exploration);
    }

    /**
     * 503: 결과 계정 저장.
     * 다른 계정 소유 → 409, 로그인 때 이전되지 못한 게스트 결과는 같은 게스트 쿠키일 때만 연결.
     */
    @Transactional
    public ExplorationModel save(Requester requester, Long explorationId) {
        Long userId = requester.requireUserId();
        ExplorationModel exploration = explorationRepository.find(explorationId)
            .filter(e -> !e.isDeleted())
            .orElseThrow(() -> new CoreException(ErrorType.EXPLORATION_NOT_FOUND));
        if (exploration.getUserId() != null && !exploration.getUserId().equals(userId)) {
            throw new CoreException(ErrorType.RESULT_ALREADY_OWNED);
        }
        if (exploration.getUserId() == null) {
            if (!requester.hasGuest() || !requester.guestHash().equals(exploration.getGuestToken())) {
                throw new CoreException(ErrorType.RESULT_ACCESS_DENIED);
            }
            if (materialService.isGuestExpired(exploration.getCreatedAt())) {
                throw new CoreException(ErrorType.GUEST_RESULT_EXPIRED);
            }
            exploration.attachToUser(userId);
            MaterialModel material = exploration.getMaterial();
            if (material.getUserId() == null && requester.guestHash().equals(material.getGuestToken())) {
                material.attachToUser(userId);
            }
        }
        exploration.save();
        return explorationRepository.save(exploration);
    }

    @Transactional
    public int transferGuestToUser(String guestHash, Long userId) {
        return explorationRepository.transferGuestToUser(guestHash, userId);
    }

    // ---- 내 탐색 기록 (로그인) ----

    @Transactional(readOnly = true)
    public List<ExplorationModel> findSavedByUser(Long userId) {
        return explorationRepository.findSavedByUser(userId);
    }

    /** 602: 소재별 저장된 탐색, 생성 순서 오름차순 */
    @Transactional(readOnly = true)
    public List<ExplorationModel> findSavedByUserAndMaterial(Long userId, Long materialId) {
        materialService.getOwnedByUser(userId, materialId);
        return explorationRepository.findSavedByUser(userId).stream()
            .filter(e -> e.getMaterial().getId().equals(materialId))
            .sorted(Comparator.comparing(ExplorationModel::getId))
            .toList();
    }

    /** 603 */
    @Transactional
    public ExplorationModel deleteSaved(Long userId, Long explorationId) {
        ExplorationModel exploration = getSavedOwnedByUser(userId, explorationId);
        exploration.softDelete();
        return exploration;
    }

    /** 604: 하나라도 문제가 있으면 전체 거절 (트랜잭션 롤백) */
    @Transactional
    public List<Long> deleteSavedAll(Long userId, List<Long> explorationIds) {
        if (explorationIds == null || explorationIds.isEmpty() || explorationIds.size() > 50
            || explorationIds.stream().anyMatch(Objects::isNull)
            || new HashSet<>(explorationIds).size() != explorationIds.size()) {
            throw new CoreException(ErrorType.BAD_REQUEST, "삭제할 탐색을 1~50개, 중복 없이 선택해 주세요.");
        }
        List<ExplorationModel> targets = explorationIds.stream().map(id -> getSavedOwnedByUser(userId, id)).toList();
        targets.forEach(ExplorationModel::softDelete);
        return explorationIds;
    }

    /** 605: materials 행은 남기고 하위 탐색·장면에 deleted_at 기록 */
    @Transactional
    public int deleteAllOfMaterial(Long userId, Long materialId) {
        materialService.getOwnedByUser(userId, materialId);
        List<ExplorationModel> targets = explorationRepository.findAliveByMaterial(materialId).stream()
            .filter(e -> userId.equals(e.getUserId()))
            .toList();
        targets.forEach(ExplorationModel::softDelete);
        return targets.size();
    }

    private ExplorationModel getSavedOwnedByUser(Long userId, Long explorationId) {
        ExplorationModel exploration = explorationRepository.find(explorationId)
            .filter(e -> !e.isDeleted() && e.isSaved())
            .orElseThrow(() -> new CoreException(ErrorType.EXPLORATION_NOT_FOUND));
        if (!userId.equals(exploration.getUserId())) {
            throw new CoreException(ErrorType.RESULT_ACCESS_DENIED);
        }
        return exploration;
    }
}
