package com.planmate.participant.repository;

import com.planmate.member.entity.Member;
import com.planmate.participant.dto.ParticipantResponse;
import com.planmate.participant.entity.TripMember;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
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

    /** 이 여행의 이 역할 행 (COL-02 소유자 찾기. OWNER는 여행당 1명, UQ_TRIP_MEMBER_02) */
    Optional<TripMember> findByTripIdAndRole(Long tripId, TripMember.Role role);

    /** 이 여행의 이 역할 행을 잠금 (COL-01-01 발급·COL-01-02 폐기: 여행당 링크 1개를 지키려고 소유자 행으로 줄을 세움) */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select tm from TripMember tm where tm.tripId = :tripId and tm.role = :role")
    Optional<TripMember> findByTripIdAndRoleForUpdate(@Param("tripId") Long tripId, @Param("role") TripMember.Role role);

    /** 이 여행의 이 회원 행을 잠금 (COL-03-02 역할 변경·COL-04 나가기·내보내기: 같은 대상에 겹친 요청은 한 건씩) */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select tm from TripMember tm where tm.tripId = :tripId and tm.memberId = :memberId")
    Optional<TripMember> findByTripIdAndMemberIdForUpdate(@Param("tripId") Long tripId, @Param("memberId") Long memberId);

    /** 이 여행의 이 역할을 뺀 참여 관계 (TRP-05-03 복원 때 빠질 참여자의 개인 자료를 먼저 지우려고) */
    List<TripMember> findByTripIdAndRoleNot(Long tripId, TripMember.Role role);

    /** 이 여행의 참여자 수, 이 계정 상태인 회원만 (COL-02-02 정원 20명: 탈퇴 처리 중 회원은 세지 않음) */
    @Query("select count(tm) from TripMember tm join Member m on m.memberId = tm.memberId"
            + " where tm.tripId = :tripId and m.status = :status")
    long countParticipants(@Param("tripId") Long tripId, @Param("status") Member.Status status);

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
