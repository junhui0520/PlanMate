package com.planmate.member.entity;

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
 * MEMBER_PROFILE_IMAGE (프로필 사진). 회원 프로필 사진 내용을 DB에 둔다 (회원과 1:1, ACC-05-01, 12/07).
 * PK = 회원 ID (시퀀스 없음). 회원 행을 지우면 DB가 함께 지운다(FK ON DELETE CASCADE, JPA로 또 지우지 않음).
 * Member와 @OneToOne으로 묶지 않고 ID 값만 들고 있는다. 내 정보는 MEMBER.PROFILE_IMAGE_URL만 읽고 이 표는 사진 보기에서만 읽는다.
 */
@Entity
@Table(name = "MEMBER_PROFILE_IMAGE")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MemberProfileImage {

    @Id
    @Column(name = "MEMBER_ID")
    private Long memberId;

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

    /** ACC-05-01 사진 저장 (이미 있으면 서비스가 먼저 지운 뒤 새로 넣는다) */
    public static MemberProfileImage of(Long memberId, byte[] imageData, String contentType, LocalDateTime updatedAt) {
        MemberProfileImage image = new MemberProfileImage();
        image.memberId = memberId;
        image.imageData = imageData;
        image.contentType = contentType;
        image.fileSize = imageData.length;
        image.updatedAt = updatedAt;
        return image;
    }
}
