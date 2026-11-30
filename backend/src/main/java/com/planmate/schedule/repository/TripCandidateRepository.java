package com.planmate.schedule.repository;

import com.planmate.schedule.entity.TripCandidate;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * TRIP_CANDIDATE (공동 후보) 넣기·꺼내기 (PLC-05).
 */
public interface TripCandidateRepository extends JpaRepository<TripCandidate, Long> {

    // TRP-02-03 메인 카드 "후보 n곳"
    long countByTripId(Long tripId);
}
