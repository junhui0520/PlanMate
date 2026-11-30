package com.planmate.place.repository;

import com.planmate.place.entity.ApiCallLog;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * API_CALL_LOG (외부 호출 기록) 넣기·꺼내기 (PLC-01-01, AIT-07-01).
 * 지금은 넣기(save)만 쓴다.
 */
public interface ApiCallLogRepository extends JpaRepository<ApiCallLog, Long> {
}
