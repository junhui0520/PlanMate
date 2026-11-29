package com.planmate.trip.repository;

import com.planmate.trip.entity.Trip;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

/**
 * TRIP (여행) 넣기·꺼내기 (TRP-01~05).
 */
public interface TripRepository extends JpaRepository<Trip, Long> {

    /*
     * TRP-01-01·03 생성 개수 확인: 주어진 여행들 중 상태가 status인 여행 수.
     * 내가 참여 중인 여행 ID 목록은 A의 ParticipantService에서 받는다(TRIP_MEMBER는 A 테이블이라 직접 조회하지 않음).
     */
    long countByTripIdInAndStatus(Collection<Long> tripIds, Trip.Status status);

    /*
     * TRP-02-01 내 여행 목록: 주어진 여행들 중 상태가 status인 여행을 만든 시각 최신순(같으면 여행 ID 큰 순)으로.
     * 내 여행 ID 목록은 위와 같이 A의 ParticipantService에서 받는다.
     */
    List<Trip> findByTripIdInAndStatusOrderByCreatedAtDescTripIdDesc(Collection<Long> tripIds, Trip.Status status);

    /*
     * TRP-05-02 휴지통 목록: 주어진 여행들 중 상태가 status인 여행을 삭제 시각 최신순으로.
     * 내가 소유한 여행 ID 목록은 A의 ParticipantService에서 받는다.
     */
    List<Trip> findByTripIdInAndStatusOrderByDeletedAtDesc(Collection<Long> tripIds, Trip.Status status);
}
