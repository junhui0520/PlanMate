package com.planmate.route.repository;

import com.planmate.route.entity.PersonalTransfer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

/**
 * PERSONAL_TRANSFER (개인 출발) 넣기·꺼내기 (RTE-04).
 * 항상 여행 ID + 회원 ID로만 찾는다(UQ_PERSONAL_TRANSFER_01). 다른 회원 것을 읽는 메서드는 두지 않는다(RTE-04-02).
 */
public interface PersonalTransferRepository extends JpaRepository<PersonalTransfer, Long> {

    Optional<PersonalTransfer> findByTripIdAndMemberId(Long tripId, Long memberId);

    // COL-04 나가기·내보내기: 그 여행의 그 회원 행만 지운다. 지운 행 수를 돌려준다
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from PersonalTransfer p where p.tripId = :tripId and p.memberId = :memberId")
    int deleteByTripIdAndMemberId(@Param("tripId") Long tripId, @Param("memberId") Long memberId);
}
