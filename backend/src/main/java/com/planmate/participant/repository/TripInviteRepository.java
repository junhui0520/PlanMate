package com.planmate.participant.repository;

import com.planmate.participant.entity.TripInvite;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/** TRIP_INVITE (초대 링크) 넣기·꺼내기 (COL-01·02) */
public interface TripInviteRepository extends JpaRepository<TripInvite, Long> {

    /** 토큰 해시로 찾기 (COL-02-01 초대 정보, 잠그지 않음). UQ_TRIP_INVITE_01 */
    Optional<TripInvite> findByTokenHash(String tokenHash);

    /** 토큰 해시로 찾고 잠금 (COL-02-02 참여: 폐기·다른 참여와 줄을 세움) */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from TripInvite i where i.tokenHash = :tokenHash")
    Optional<TripInvite> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);

    /** 여행의 링크, 최근 것 먼저 (COL-01-01 소유자 화면. 보통 0~1개) */
    List<TripInvite> findByTripIdOrderByInviteIdDesc(Long tripId);

    /** 여행의 링크를 잠그고 최근 것 먼저 (COL-01-01 발급·COL-01-02 폐기) */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from TripInvite i where i.tripId = :tripId order by i.inviteId desc")
    List<TripInvite> findByTripIdForUpdate(@Param("tripId") Long tripId);

    /** 여행의 링크 모두 삭제 (TRP-05-03 복원: 휴지통 전 링크는 되살리지 않음, COL-01-02). 지운 행 수 */
    @Modifying(flushAutomatically = true)
    @Query("delete from TripInvite i where i.tripId = :tripId")
    int deleteByTripId(@Param("tripId") Long tripId);
}
