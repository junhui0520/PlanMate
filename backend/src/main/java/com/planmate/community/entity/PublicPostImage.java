package com.planmate.community.entity;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * PUBLIC_POST_IMAGE (게시물 사진). 공개 게시물 대표 사진 내용을 DB에 둔다 (게시물과 1:1, 12/06 조장 결정).
 * PK = 게시물 ID (시퀀스 없음). 게시물을 지우면 DB가 함께 지운다(FK ON DELETE CASCADE, JPA로 또 지우지 않음).
 * PUBLIC_POST와 @OneToOne으로 묶지 않고 ID 값만 들고 있는다. 목록·상세는 PUBLIC_POST.POST_IMAGE_URL만 읽고 이 표는 사진 보기에서만 읽는다.
 */
@Entity
@Table(name = "PUBLIC_POST_IMAGE")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PublicPostImage {

    @Id
    @Column(name = "POST_ID")
    private Long postId;

    // 사진 내용 (jpg·png·webp, 5MB 이하)
    @Lob
    @Column(name = "IMAGE_DATA", nullable = false)
    private byte[] imageData;

    // image/jpeg · image/png · image/webp (파일 앞부분 내용으로 서버가 판정)
    @Column(name = "CONTENT_TYPE", nullable = false, length = 20)
    private String contentType;

    // 바이트 수 1~5,242,880
    @Column(name = "FILE_SIZE", nullable = false)
    private Integer fileSize;

    // 사진을 저장·교체한 시각 (사진 주소 ?v= 값)
    @Column(name = "UPDATED_AT", nullable = false)
    private LocalDateTime updatedAt;

    /** PUB-01-01·02-05 사진 저장 (이미 있으면 서비스가 먼저 지운 뒤 새로 넣는다) */
    public static PublicPostImage of(Long postId, byte[] imageData, String contentType, LocalDateTime updatedAt) {
        PublicPostImage image = new PublicPostImage();
        image.postId = postId;
        image.imageData = imageData;
        image.contentType = contentType;
        image.fileSize = imageData.length;
        image.updatedAt = updatedAt;
        return image;
    }
}
