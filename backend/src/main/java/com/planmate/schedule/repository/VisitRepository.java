package com.planmate.schedule.repository;

import com.planmate.schedule.entity.Visit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Set;

/**
 * VISIT (방문 항목) 넣기·꺼내기 (SCH-01~06).
 */
public interface VisitRepository extends JpaRepository<Visit, Long> {

    // SCH-01-01 시간표: 이 여행의 방문 항목 전체 (일차 -> 방문시간 -> 추가된 순서)
    List<Visit> findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(Long tripId);

    // TRP-02-03 메인 카드 "일정 n곳"
    long countByTripId(Long tripId);

    // PLC-05-01 이 후보로 만든 방문 항목이 시간표에 있는지 (있으면 후보 삭제 불가)
    boolean existsByCandidateId(Long candidateId);

    // PLC-05-02 배치 상태: 시간표에 방문 항목이 1개 이상 있는 후보 ID들 (없는 후보는 '일정 없음')
    @Query("select distinct v.candidateId from Visit v where v.tripId = :tripId")
    Set<Long> findScheduledCandidateIds(@Param("tripId") Long tripId);

    /*
     * TRP-03-03 기간 변경: 이 여행의 방문 항목을 모두 일정에서 뺀다. 지운 행 수를 돌려준다.
     * 메모(VISIT_MEMO)는 DB의 ON DELETE CASCADE로 같이 지워지고, 공동 후보(TRIP_CANDIDATE)는 남는다(11/23 결정).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Visit v where v.tripId = :tripId")
    int deleteByTripId(@Param("tripId") Long tripId);
}
