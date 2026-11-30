package com.planmate.schedule.repository;

import com.planmate.schedule.entity.Visit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * VISIT (방문 항목) 넣기·꺼내기 (SCH-01~06).
 */
public interface VisitRepository extends JpaRepository<Visit, Long> {

    // TRP-02-03 메인 카드 "일정 n곳"
    long countByTripId(Long tripId);

    /*
     * TRP-03-03 기간 변경: 이 여행의 방문 항목을 모두 일정에서 뺀다. 지운 행 수를 돌려준다.
     * 메모(VISIT_MEMO)는 DB의 ON DELETE CASCADE로 같이 지워지고, 공동 후보(TRIP_CANDIDATE)는 남는다(11/23 결정).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Visit v where v.tripId = :tripId")
    int deleteByTripId(@Param("tripId") Long tripId);
}
