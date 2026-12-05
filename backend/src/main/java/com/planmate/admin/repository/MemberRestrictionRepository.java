package com.planmate.admin.repository;

import com.planmate.admin.entity.MemberRestriction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/** MEMBER_RESTRICTION (커뮤니티 이용 제한) 넣기·꺼내기 */
public interface MemberRestrictionRepository extends JpaRepository<MemberRestriction, Long> {

    /**
     * 지금 제한 중인지 (ACC-07-01).
     * 종료 시각 이상이면 해제로 판정한다. 해제 배치 작업을 기다리지 않는다. 종료 시각이 없으면 계속 제한.
     */
    @Query("""
            select case when count(r) > 0 then true else false end
            from MemberRestriction r
            where r.memberId = :memberId
              and r.startsAt <= :now
              and (r.endsAt is null or r.endsAt > :now)
            """)
    boolean existsActive(@Param("memberId") Long memberId, @Param("now") LocalDateTime now);

    /**
     * 이 회원들 중 지금 제한 중인 회원 ID (ADM-01-01 관리자 회원 목록 한 페이지의 제한 상태, existsActive와 같은 규칙).
     * 페이지 단위(20명)로 부르므로 IN 한도(1,000)를 넘지 않는다.
     */
    @Query("""
            select distinct r.memberId
            from MemberRestriction r
            where r.memberId in :memberIds
              and r.startsAt <= :now
              and (r.endsAt is null or r.endsAt > :now)
            """)
    List<Long> findActiveMemberIds(@Param("memberIds") Collection<Long> memberIds, @Param("now") LocalDateTime now);

    /** ADM-01-04 이 회원의 이용 제한 이력 전부 (시작 시각 최신순, 같으면 제한 ID 큰 순) */
    List<MemberRestriction> findByMemberIdOrderByStartsAtDescRestrictionIdDesc(Long memberId);
}
