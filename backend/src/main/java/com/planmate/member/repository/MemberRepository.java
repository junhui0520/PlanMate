package com.planmate.member.repository;

import com.planmate.member.entity.Member;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** MEMBER (회원) 넣기·꺼내기 */
public interface MemberRepository extends JpaRepository<Member, Long> {

    /** 이메일 계정이 이미 있는지 (ACC-01-03·04). 소셜 회원은 EMAIL_NORMALIZED가 비어 있어 걸리지 않는다 */
    boolean existsByEmailNormalized(String emailNormalized);

    /** 이메일 계정 조회 (ACC-02-01 로그인). PROVIDER·비밀번호 해시 검사는 호출하는 쪽에서 한다 */
    Optional<Member> findByEmailNormalized(String emailNormalized);

    /** 소셜 계정 조회 (ACC-03-01·02). 같은 제공자 + 같은 제공자 회원 ID는 한 회원(UQ_MEMBER_02) */
    Optional<Member> findByProviderAndProviderUserId(Member.Provider provider, String providerUserId);

    /**
     * PK로 잠금 조회 — 같은 회원의 여행 개수 확인 동시 요청을 줄 세움(TRP-01-03·TRP-05-03·COL-02-02).
     * PK 조건만(FETCH FIRST와 같이 못 씀)
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Member m where m.memberId = :memberId")
    Optional<Member> findByIdForUpdate(@Param("memberId") Long memberId);

    /**
     * 여러 회원 중 이 계정 상태인 회원 (ACC-05-01 닉네임 조회, MemberService.findNicknames).
     * Oracle IN 1,000개 한도 때문에 부르는 쪽이 1,000개씩 나눠 넘긴다
     */
    List<Member> findByMemberIdInAndStatus(Collection<Long> memberIds, Member.Status status);

    /** 이 계정 상태인 회원 ID (ACC-06-03 탈퇴 처리 중 회원, MemberService.findWithdrawnMemberIds) */
    @Query("select m.memberId from Member m where m.status = :status")
    List<Long> findMemberIdsByStatus(@Param("status") Member.Status status);
}
