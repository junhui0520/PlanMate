package com.planmate.community.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.planmate.community.entity.PublicPostImage;

/**
 * PUBLIC_POST_IMAGE (게시물 사진) 넣기·꺼내기·지우기.
 * findById는 사진 내용(BLOB)까지 읽으므로 사진 보기에서만 쓴다.
 */
public interface PublicPostImageRepository extends JpaRepository<PublicPostImage, Long> {

    /** 사진 행 지우기 (내용을 읽지 않고 바로 지움, 없으면 0) */
    @Modifying(flushAutomatically = true) // 게시물 엔티티가 떨어지지 않게 clear는 하지 않음
    @Query("delete from PublicPostImage i where i.postId = :postId")
    int deleteByPostId(@Param("postId") Long postId);
}
