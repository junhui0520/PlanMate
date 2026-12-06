package com.planmate.member.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.LocalDateTime;
import java.util.Objects;

/**
 * MEMBER (회원). schema.sql 그대로 전체 칼럼.
 * 이메일 회원 생성은 createEmailMember(ACC-01-04), 소셜 회원 생성은 createSocialMember(ACC-03-02).
 */
@Entity
@Table(name = "MEMBER")
@EntityListeners(AuditingEntityListener.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Member {

    /** 로그인 제공자 (DB설계서 허용값). Apple은 제외 (ACC-03, 11/29 결정) */
    public enum Provider { EMAIL, KAKAO, NAVER, GOOGLE }

    /** 시스템 역할. 관리자는 운영자가 서버에서 미리 부여 (ACC-07-03) */
    public enum SystemRole { ADMIN, USER }

    /** 계정 상태. 탈퇴 확정 시 WITHDRAWN(2주 보관 중) */
    public enum Status { ACTIVE, WITHDRAWN }

    /** 탈퇴 후 보관 기간 (A-U02, 2주 = 336시간). 이 안에 재가입하면 복원, 지나면 회원 행 정리 */
    public static final int REJOIN_DAYS = 14;

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_MEMBER_GENERATOR")
    @SequenceGenerator(name = "SEQ_MEMBER_GENERATOR", sequenceName = "SEQ_MEMBER", allocationSize = 1)
    @Column(name = "MEMBER_ID")
    private Long memberId;

    @Column(name = "NICKNAME", nullable = false, length = 12)
    private String nickname;

    @Column(name = "PROFILE_IMAGE_URL", length = 500)
    private String profileImageUrl;

    @Enumerated(EnumType.STRING)
    @Column(name = "PROVIDER", nullable = false, length = 10)
    private Provider provider;

    @Column(name = "EMAIL_NORMALIZED", length = 254)
    private String emailNormalized;

    @Column(name = "PASSWORD_HASH", length = 255)
    private String passwordHash;

    @Column(name = "PASSWORD_CHANGED_AT")
    private LocalDateTime passwordChangedAt;

    @Column(name = "PROVIDER_USER_ID", length = 100)
    private String providerUserId;

    // 집 주소: 본인만 열람, 관리자도 볼 수 없음 (ACC-05-02)
    @Column(name = "ZIP_CODE", length = 5)
    private String zipCode;

    @Column(name = "ADDRESS", length = 300)
    private String address;

    @Column(name = "ADDRESS_DETAIL", length = 200)
    private String addressDetail;

    @Enumerated(EnumType.STRING)
    @Column(name = "SYSTEM_ROLE", nullable = false, length = 10)
    private SystemRole systemRole;

    @Enumerated(EnumType.STRING)
    @Column(name = "STATUS", nullable = false, length = 10)
    private Status status;

    @CreatedDate
    @Column(name = "CREATED_AT", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    // 닉네임·프로필 사진 수정 시각이라 자동 기록하지 않는다. ACC-05에서 직접 넣는다
    @Column(name = "UPDATED_AT")
    private LocalDateTime updatedAt;

    // 탈퇴 확정 시각. 2주 보관 기한 계산용 (ACC-06-03)
    @Column(name = "DELETED_AT")
    private LocalDateTime deletedAt;

    /**
     * 이메일 회원 생성 (ACC-01-04). PROVIDER=EMAIL, SYSTEM_ROLE=USER, STATUS=ACTIVE.
     * 관리자 역할은 가입 입력에서 받지 않는다. 비밀번호는 해시만 받는다(A-P02).
     * PASSWORD_CHANGED_AT는 비워 둔다. 집 주소는 가입 서비스가 changeHomeAddress로 넣는다(ACC-05-02).
     */
    public static Member createEmailMember(String nickname, String emailNormalized, String passwordHash) {
        Member member = new Member();
        member.nickname = nickname;
        member.emailNormalized = emailNormalized;
        member.passwordHash = passwordHash;
        member.provider = Provider.EMAIL;
        member.systemRole = SystemRole.USER;
        member.status = Status.ACTIVE;
        return member;
    }

    /**
     * 소셜 회원 생성 (ACC-03-02). SYSTEM_ROLE=USER, STATUS=ACTIVE.
     * 서비스 비밀번호·이메일은 없다(EMAIL_NORMALIZED·PASSWORD_HASH 비움). 관리자 권한은 제공자 프로필에서 가져오지 않는다.
     * 집 주소는 가입 서비스가 changeHomeAddress로 넣는다(ACC-05-02).
     */
    public static Member createSocialMember(Provider provider, String providerUserId, String nickname) {
        if (provider == null || provider == Provider.EMAIL) {
            throw new IllegalArgumentException("소셜 제공자가 아님");
        }
        Member member = new Member();
        member.nickname = nickname;
        member.provider = provider;
        member.providerUserId = providerUserId;
        member.systemRole = SystemRole.USER;
        member.status = Status.ACTIVE;
        return member;
    }

    /**
     * 비밀번호 바꾸기 (ACC-04-01 변경, ACC-04-03 재설정). 해시만 받는다(A-P02).
     * 소셜 회원은 서비스 비밀번호가 없어서 바꿀 수 없다(서비스에서 먼저 막고, 여기서 한 번 더 막음).
     */
    public void changePassword(String passwordHash, LocalDateTime now) {
        if (provider != Provider.EMAIL) {
            throw new IllegalStateException("이메일 회원만 비밀번호를 바꿀 수 있음");
        }
        this.passwordHash = passwordHash;
        this.passwordChangedAt = now;
    }

    /**
     * 집 주소 등록·수정 (ACC-05-02, 가입 ACC-01-04·ACC-03-02도 같이 씀). 값은 그대로 넣는다(검사는 HomeAddressRequest가 한다).
     * 삭제는 없다(팀 회의에서 필수로 결정).
     */
    public void changeHomeAddress(String zipCode, String address, String addressDetail) {
        this.zipCode = zipCode;
        this.address = address;
        this.addressDetail = addressDetail;
    }

    /**
     * 닉네임 바꾸기 (ACC-05-01). 검사는 ProfileUpdateRequest가 한다.
     * 같은 값이면 바꾸지 않고 수정 시각도 그대로 둔다("같은 값은 변경 없음").
     */
    public void changeNickname(String nickname, LocalDateTime now) {
        if (Objects.equals(this.nickname, nickname)) return;
        this.nickname = nickname;
        this.updatedAt = now;
    }

    /**
     * 프로필 사진 주소 바꾸기 (ACC-05-01). 사진 저장과 새 주소 만들기는 ProfileImageService가 한다.
     * 같은 값이면 바꾸지 않고 수정 시각도 그대로 둔다. 사진 삭제는 없다(정의서에 없음).
     */
    public void changeProfileImage(String imageUrl, LocalDateTime now) {
        if (Objects.equals(this.profileImageUrl, imageUrl)) return;
        this.profileImageUrl = imageUrl;
        this.updatedAt = now;
    }

    /**
     * 탈퇴 확정 (ACC-06-03): 상태 WITHDRAWN(2주 보관 중)·삭제 시각 기록, 집 주소 세 칸 비우기(본인 위치 정보 삭제, ACC-05-02).
     * 이미 탈퇴 처리 중이면 사용자 동작으로 생길 수 없는 상태(서비스가 먼저 막음).
     */
    public void withdraw(LocalDateTime now) {
        if (status != Status.ACTIVE) {
            throw new IllegalStateException("정상 회원만 탈퇴할 수 있다");
        }
        this.status = Status.WITHDRAWN;
        this.deletedAt = now;
        this.zipCode = null;
        this.address = null;
        this.addressDetail = null;
    }

    /**
     * 탈퇴 후 2주 안 재가입 복원 (A-U02, ACC-06). 다시 ACTIVE, 삭제 시각을 비우고 가입 화면에 새로 넣은 값으로 바꾼다.
     * 닉네임·집 주소는 새 값. 이메일 회원은 새 비밀번호 해시와 비밀번호 변경 시각도(소셜 회원은 passwordHash null로 부름).
     * 프로필 사진·가입 시각·이메일·소셜 ID는 그대로. 2주 안인지는 부르는 쪽(RejoinService)이 isRejoinable로 먼저 확인한다.
     */
    public void restore(String nickname, String zipCode, String address, String addressDetail,
                        String passwordHash, LocalDateTime now) {
        if (status != Status.WITHDRAWN) {
            throw new IllegalStateException("탈퇴 처리 중 회원만 복원할 수 있다");
        }
        this.status = Status.ACTIVE;
        this.deletedAt = null;
        this.nickname = nickname;
        changeHomeAddress(zipCode, address, addressDetail);
        if (passwordHash != null) {
            changePassword(passwordHash, now);
        }
        this.updatedAt = now;
    }

    /** 탈퇴 후 2주 안이라 재가입하면 복원되는지 (A-U02): WITHDRAWN이고 now < 삭제 시각 + 14일 */
    public boolean isRejoinable(LocalDateTime now) {
        return status == Status.WITHDRAWN && deletedAt != null && now.isBefore(deletedAt.plusDays(REJOIN_DAYS));
    }

    /** 탈퇴 2주가 지나 정리할 회원인지 (ACC-06-03): WITHDRAWN이고 삭제 시각 <= now - 14일 */
    public boolean isExpiredWithdrawn(LocalDateTime now) {
        return status == Status.WITHDRAWN && deletedAt != null && !deletedAt.isAfter(now.minusDays(REJOIN_DAYS));
    }

    /** 정상 계정인지 (ACC-07-01) */
    public boolean isActive() {
        return status == Status.ACTIVE;
    }

    /** 관리자인지 (ACC-07-03) */
    public boolean isAdmin() {
        return systemRole == SystemRole.ADMIN;
    }
}
