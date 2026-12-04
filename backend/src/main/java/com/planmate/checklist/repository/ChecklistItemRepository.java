package com.planmate.checklist.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.planmate.checklist.entity.ChecklistItem;
import com.planmate.checklist.entity.ChecklistItem.ItemType;

/** CHECKLIST_ITEM (체크리스트) 넣기·꺼내기 */
public interface ChecklistItemRepository extends JpaRepository<ChecklistItem, Long> {

    // SUP-02-01·04 여행의 모든 항목, 항목 ID 순
    List<ChecklistItem> findByTripIdOrderByItemIdAsc(Long tripId);

    // SUP-02-01 공동 항목 (메인 화면 완료 수)
    List<ChecklistItem> findByTripIdAndItemType(Long tripId, ItemType itemType);

    // SUP-02-02 공동 체크리스트 여행당 200개
    long countByTripIdAndItemType(Long tripId, ItemType itemType);

    // SUP-02-04 개인 체크리스트 1인당 200개
    long countByTripIdAndItemTypeAndCreatedBy(Long tripId, ItemType itemType, Long createdBy);

    // COL-04-01·02 나가기·내보내기: 그 회원의 그 여행 개인 항목
    List<ChecklistItem> findByTripIdAndItemTypeAndCreatedBy(Long tripId, ItemType itemType, Long createdBy);
}
