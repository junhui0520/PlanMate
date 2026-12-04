package com.planmate.checklist.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.planmate.checklist.entity.ChecklistCheck;

/** CHECKLIST_CHECK (체크리스트 체크) 넣기·꺼내기 */
public interface ChecklistCheckRepository extends JpaRepository<ChecklistCheck, Long> {

    // SUP-02-01 공동 항목들의 사람별 체크 (체크 여부 Y만)
    List<ChecklistCheck> findByItemIdInAndCheckedTrue(Collection<Long> itemIds);

    // SUP-02-03 내 체크 행
    Optional<ChecklistCheck> findByItemIdAndMemberId(Long itemId, Long memberId);
}
