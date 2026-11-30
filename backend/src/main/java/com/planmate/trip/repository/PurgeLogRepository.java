package com.planmate.trip.repository;

import com.planmate.trip.entity.PurgeLog;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * PURGE_LOG (영구 삭제 기록) 넣기·꺼내기 (TRP-05-04·05).
 */
public interface PurgeLogRepository extends JpaRepository<PurgeLog, Long> {

    // 이 여행의 앞선 실패 횟수 (재시도 횟수 RETRY_COUNT에 적는다)
    long countByTripIdAndResult(Long tripId, PurgeLog.Result result);
}
