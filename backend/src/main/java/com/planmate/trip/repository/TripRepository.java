package com.planmate.trip.repository;

import com.planmate.trip.entity.Trip;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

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

    /*
     * TRP-05-04 영구 삭제 대상: 상태가 status이고 삭제 시각이 deletedAt 이전(같으면 포함)인 여행.
     * 부르는 쪽이 deletedAt = 지금 - 7일을 넘긴다 (지금 >= 삭제 시각 + 7일).
     */
    /*
     * 여행 행을 잠그고 읽는다. 같은 여행의 다른 잠금 요청은 이 트랜잭션이 끝날 때까지 기다린다.
     * PLC-05-01 후보 100개 확인: 두 사람이 동시에 추가해도 101개가 되지 않게.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Trip t where t.tripId = :tripId")
    Optional<Trip> findByIdForUpdate(@Param("tripId") Long tripId);

    List<Trip> findByStatusAndDeletedAtLessThanEqual(Trip.Status status, LocalDateTime deletedAt);

    /*
     * TRP-05-04·05 영구 삭제: 아직 휴지통(status)인 여행만 지운다. 그사이 복원됐거나 이미 지워졌으면 0.
     * 일차·방문·후보·메모·경비·체크리스트·초대 링크·참여 관계·공개 게시물은 DB의 ON DELETE CASCADE로 같이 지워진다(DB설계서, 11/30 A와 정함).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from Trip t where t.tripId = :tripId and t.status = :status")
    int deleteByTripIdAndStatus(@Param("tripId") Long tripId, @Param("status") Trip.Status status);
}
