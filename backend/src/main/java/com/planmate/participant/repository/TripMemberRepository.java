package com.planmate.participant.repository;

import com.planmate.member.entity.Member;
import com.planmate.participant.dto.ParticipantResponse;
import com.planmate.participant.entity.TripMember;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

/** TRIP_MEMBER (여행 참여자) 넣기·꺼내기 */
public interface TripMemberRepository extends JpaRepository<TripMember, Long> {

    /** 여행의 내 참여 관계 (ACC-07-02 역할 판정) */
    Optional<TripMember> findByTripIdAndMemberId(Long tripId, Long memberId);

    /** 내 참여 관계 전부 (TRP-01-01·02-01·02-03·05-02, IX_TRIP_MEMBER_MEMBER) */
    List<TripMember> findByMemberId(Long memberId);

    /** 이 여행에 이 역할의 행이 있는지 (TRP-01-03 여행당 OWNER 1명 선검사, UQ_TRIP_MEMBER_02) */
    boolean existsByTripIdAndRole(Long tripId, TripMember.Role role);

    /** 이 역할을 뺀 참여 관계 삭제 (TRP-05-03 복원 때 소유자만 남기기). 지운 행 수 */
    @Modifying(flushAutomatically = true)
    @Query("delete from TripMember tm where tm.tripId = :tripId and tm.role <> :role")
    int deleteByTripIdAndRoleNot(@Param("tripId") Long tripId, @Param("role") TripMember.Role role);

    /** 이 역할의 회원이 이 계정 상태인 여행 ID (TRP-05-04 탈퇴 처리 중 소유자 여행). @ManyToOne 없이 ID 값으로 join (AGENTS §6) */
    @Query("select tm.tripId from TripMember tm join Member m on m.memberId = tm.memberId"
            + " where tm.role = :role and m.status = :status")
    List<Long> findTripIdsByRoleAndMemberStatus(@Param("role") TripMember.Role role,
                                                @Param("status") Member.Status status);

    /**
     * 여행 참여자 + 닉네임, 이 계정 상태인 회원만, 참여 순(TRIP_MEMBER_ID) (COL-03-01).
     * @ManyToOne 없이 ID 값으로 join (AGENTS §6). 역할 순서 정렬은 ParticipantService가 한다
     */
    @Query("select new com.planmate.participant.dto.ParticipantResponse(tm.memberId, m.nickname, tm.role)"
            + " from TripMember tm join Member m on m.memberId = tm.memberId"
            + " where tm.tripId = :tripId and m.status = :status order by tm.tripMemberId")
    List<ParticipantResponse> findParticipants(@Param("tripId") Long tripId, @Param("status") Member.Status status);
}
