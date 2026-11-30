package com.planmate.schedule.repository;

import com.planmate.schedule.entity.VisitMemo;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * VISIT_MEMO (메모) 넣기·꺼내기 (SCH-05-01).
 */
public interface VisitMemoRepository extends JpaRepository<VisitMemo, Long> {

    // SCH-05-01 방문 항목의 메모 (방문 항목당 1개)
    Optional<VisitMemo> findByVisitId(Long visitId);

    // SCH-01-01 시간표에 보일 방문 항목들의 메모
    List<VisitMemo> findByVisitIdIn(Collection<Long> visitIds);
}
