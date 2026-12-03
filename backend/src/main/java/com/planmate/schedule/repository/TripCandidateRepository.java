package com.planmate.schedule.repository;

import com.planmate.schedule.entity.TripCandidate;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * TRIP_CANDIDATE (공동 후보) 넣기·꺼내기 (PLC-05).
 */
public interface TripCandidateRepository extends JpaRepository<TripCandidate, Long> {

    // TRP-02-03 메인 카드 "후보 n곳", PLC-05-01 최대 100개 확인
    long countByTripId(Long tripId);

    // PLC-05-02 후보 목록: 후보 ID 내림차순(새로 추가한 후보가 맨 위, 11/23 결정)
    List<TripCandidate> findByTripIdOrderByCandidateIdDesc(Long tripId);

    // PLC-05-01 같은 장소(제공자 + 장소 ID)가 이미 후보인지
    boolean existsByTripIdAndProviderAndPlaceId(Long tripId, String provider, String placeId);

    // 이 여행의 후보 하나 (다른 여행의 후보 ID를 넣어도 찾지 못하게)
    Optional<TripCandidate> findByCandidateIdAndTripId(Long candidateId, Long tripId);

    // 이 여행의 후보 여러 개 (보이는 카드의 장소 정보 받기)
    List<TripCandidate> findByTripIdAndCandidateIdIn(Long tripId, Collection<Long> candidateIds);

    // V05 하루 1번 정리: 받은 지 30일이 지났고(조회 시각 <= cutoff) 좌표가 남아 있는 후보 100개 (구글 한 번 조회 최대 개수)
    List<TripCandidate> findTop100ByProviderAndFetchedAtLessThanEqualAndLatIsNotNullOrderByCandidateIdAsc(
            String provider, LocalDateTime cutoff);
}
