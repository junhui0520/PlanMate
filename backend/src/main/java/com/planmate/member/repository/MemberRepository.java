package com.planmate.member.repository;

import com.planmate.member.entity.Member;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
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
     * 이메일 계정 잠금 조회 (ACC-01-04 가입·A-U02 재가입 복원). 같은 이메일 가입과 탈퇴 정리 작업이 줄을 선다.
     * 유일 조건(UQ_MEMBER_01) 칸이라 많아야 1행
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Member m where m.emailNormalized = :email")
    Optional<Member> findByEmailNormalizedForUpdate(@Param("email") String emailNormalized);

    /** 소셜 계정 잠금 조회 (ACC-03-02 가입·A-U02 재가입 복원). 같은 제공자 + 제공자 회원 ID는 많아야 1행(UQ_MEMBER_02) */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Member m where m.provider = :provider and m.providerUserId = :providerUserId")
    Optional<Member> findByProviderAndProviderUserIdForUpdate(@Param("provider") Member.Provider provider,
                                                              @Param("providerUserId") String providerUserId);

    /** 탈퇴 2주가 지나 정리할 회원 ID (ACC-06-03 WithdrawalScheduler): WITHDRAWN AND DELETED_AT <= cutoff, 오래된 순 */
    @Query("select m.memberId from Member m where m.status = :status and m.deletedAt <= :cutoff order by m.deletedAt, m.memberId")
    List<Long> findIdsWithdrawnBefore(@Param("status") Member.Status status, @Param("cutoff") LocalDateTime cutoff);

    /**
     * 여러 회원 중 이 계정 상태인 회원 (ACC-05-01 닉네임 조회, MemberService.findNicknames).
     * Oracle IN 1,000개 한도 때문에 부르는 쪽이 1,000개씩 나눠 넘긴다
     */
    List<Member> findByMemberIdInAndStatus(Collection<Long> memberIds, Member.Status status);

    /**
     * ADM-01-01 관리자 회원 목록 (관리자 전용, 일반 사용자 검색에 쓰지 않음). 가입일 최신순, 같으면 회원 ID 큰 순.
     * 검색어 조건은 부르는 쪽(AdminMemberService)이 모드를 정해 넘긴다. 쓰지 않는 칸은 null:
     * - memberId: 회원 ID 일치 / nicknameLike: 소문자 닉네임 LIKE(%·_·\ 이스케이프 끝난 값) / email: 정규화 이메일 정확히 일치
     * - 검색어가 없으면 nicknameLike = "%"(전부)
     * provider가 null이면 전체. restriction: ALL / RESTRICTED(지금 제한 중) / NORMAL. 제한 판정은 existsActive와 같은 규칙.
     */
    @Query(value = """
            select m from Member m
            where m.status = :status
              and (:provider is null or m.provider = :provider)
              and (m.memberId = :memberId
                   or lower(m.nickname) like :nicknameLike escape '\\'
                   or m.emailNormalized = :email)
              and (:restriction = 'ALL'
                   or (:restriction = 'RESTRICTED' and exists (select 1 from MemberRestriction r
                        where r.memberId = m.memberId and r.startsAt <= :now and (r.endsAt is null or r.endsAt > :now)))
                   or (:restriction = 'NORMAL' and not exists (select 1 from MemberRestriction r
                        where r.memberId = m.memberId and r.startsAt <= :now and (r.endsAt is null or r.endsAt > :now))))
            order by m.createdAt desc, m.memberId desc
            """,
            countQuery = """
            select count(m) from Member m
            where m.status = :status
              and (:provider is null or m.provider = :provider)
              and (m.memberId = :memberId
                   or lower(m.nickname) like :nicknameLike escape '\\'
                   or m.emailNormalized = :email)
              and (:restriction = 'ALL'
                   or (:restriction = 'RESTRICTED' and exists (select 1 from MemberRestriction r
                        where r.memberId = m.memberId and r.startsAt <= :now and (r.endsAt is null or r.endsAt > :now)))
                   or (:restriction = 'NORMAL' and not exists (select 1 from MemberRestriction r
                        where r.memberId = m.memberId and r.startsAt <= :now and (r.endsAt is null or r.endsAt > :now))))
            """)
    Page<Member> searchForAdmin(@Param("status") Member.Status status,
                                @Param("provider") Member.Provider provider,
                                @Param("memberId") Long memberId,
                                @Param("nicknameLike") String nicknameLike,
                                @Param("email") String email,
                                @Param("restriction") String restriction,
                                @Param("now") LocalDateTime now,
                                Pageable pageable);

    /** 이 계정 상태인 회원 ID (ACC-06-03 탈퇴 처리 중 회원, MemberService.findWithdrawnMemberIds) */
    @Query("select m.memberId from Member m where m.status = :status")
    List<Long> findMemberIdsByStatus(@Param("status") Member.Status status);
}
