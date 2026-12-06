package com.planmate.member.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.planmate.member.entity.MemberProfileImage;

/**
 * MEMBER_PROFILE_IMAGE (프로필 사진) 넣기·꺼내기·지우기 (ACC-05-01).
 * findById는 사진 내용(BLOB)까지 읽으므로 사진 보기에서만 쓴다.
 */
public interface MemberProfileImageRepository extends JpaRepository<MemberProfileImage, Long> {

    /** 사진 행 지우기 (내용을 읽지 않고 바로 지움, 없으면 0) */
    @Modifying(flushAutomatically = true) // 회원 엔티티가 떨어지지 않게 clear는 하지 않음
    @Query("delete from MemberProfileImage i where i.memberId = :memberId")
    int deleteByMemberId(@Param("memberId") Long memberId);
}
