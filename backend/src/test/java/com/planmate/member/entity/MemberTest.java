package com.planmate.member.entity;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** ACC-04-01·03 비밀번호 바꾸기, ACC-05-01 닉네임·프로필 사진 바꾸기, ACC-05-02 집 주소 바꾸기 */
class MemberTest {

    @Test
    void 집_주소는_받은_값_그대로_바뀐다() {
        Member member = Member.createSocialMember(Member.Provider.KAKAO, "kakao-1", "테스트용");

        member.changeHomeAddress("04524", "서울 중구 세종대로 110", "101동 202호");
        assertThat(member.getZipCode()).isEqualTo("04524");
        assertThat(member.getAddress()).isEqualTo("서울 중구 세종대로 110");
        assertThat(member.getAddressDetail()).isEqualTo("101동 202호");

        member.changeHomeAddress("06236", "서울 강남구 테헤란로 1", null);
        assertThat(member.getZipCode()).isEqualTo("06236");
        assertThat(member.getAddress()).isEqualTo("서울 강남구 테헤란로 1");
        assertThat(member.getAddressDetail()).isNull();
    }

    @Test
    void 닉네임이_바뀌면_수정_시각을_넣고_같은_값이면_그대로() {
        Member member = Member.createEmailMember("가입시험_01", "user@example.com", "{bcrypt}hash");
        LocalDateTime first = LocalDateTime.of(2026, 12, 4, 10, 0);
        LocalDateTime later = LocalDateTime.of(2026, 12, 4, 11, 0);

        member.changeNickname("가입시험_02", first);
        assertThat(member.getNickname()).isEqualTo("가입시험_02");
        assertThat(member.getUpdatedAt()).isEqualTo(first);

        member.changeNickname("가입시험_02", later);
        assertThat(member.getUpdatedAt()).isEqualTo(first);
    }

    @Test
    void 프로필_사진이_바뀌면_수정_시각을_넣고_같은_값이면_그대로() {
        Member member = Member.createSocialMember(Member.Provider.KAKAO, "kakao-1", "테스트용");
        LocalDateTime first = LocalDateTime.of(2026, 12, 4, 10, 0);
        LocalDateTime later = LocalDateTime.of(2026, 12, 4, 11, 0);
        assertThat(member.getProfileImageUrl()).isNull();
        assertThat(member.getUpdatedAt()).isNull();

        member.changeProfileImage("/api/images/profile/a.png", first);
        assertThat(member.getProfileImageUrl()).isEqualTo("/api/images/profile/a.png");
        assertThat(member.getUpdatedAt()).isEqualTo(first);

        member.changeProfileImage("/api/images/profile/a.png", later);
        assertThat(member.getUpdatedAt()).isEqualTo(first);

        member.changeProfileImage("/api/images/profile/b.png", later);
        assertThat(member.getProfileImageUrl()).isEqualTo("/api/images/profile/b.png");
        assertThat(member.getUpdatedAt()).isEqualTo(later);
    }

    @Test
    void 이메일_회원은_비밀번호_해시와_변경_시각이_바뀐다() {
        Member member = Member.createEmailMember("테스트용", "user@example.com", "{bcrypt}old");
        LocalDateTime now = LocalDateTime.of(2026, 11, 30, 13, 0);

        member.changePassword("{bcrypt}new", now);

        assertThat(member.getPasswordHash()).isEqualTo("{bcrypt}new");
        assertThat(member.getPasswordChangedAt()).isEqualTo(now);
    }

    @Test
    void 소셜_회원은_비밀번호를_바꿀_수_없다() {
        Member member = Member.createSocialMember(Member.Provider.KAKAO, "kakao-1", "테스트용");

        assertThatThrownBy(() -> member.changePassword("{bcrypt}new", LocalDateTime.now()))
                .isInstanceOf(IllegalStateException.class);
        assertThat(member.getPasswordHash()).isNull();
        assertThat(member.getPasswordChangedAt()).isNull();
    }

    // ===== A-U02 탈퇴 후 2주 (336시간) 경계

    @Test
    void 탈퇴_후_336시간_직전까지는_복원_가능이고_336시간부터는_정리_대상() {
        LocalDateTime withdrawnAt = LocalDateTime.of(2026, 12, 1, 9, 0);
        Member member = Member.createEmailMember("여행자", "user@example.com", "{bcrypt}hash");
        member.withdraw(withdrawnAt);
        LocalDateTime boundary = withdrawnAt.plusHours(336);

        assertThat(member.isRejoinable(boundary.minusNanos(1))).isTrue();
        assertThat(member.isExpiredWithdrawn(boundary.minusNanos(1))).isFalse();
        assertThat(member.isRejoinable(boundary)).isFalse();
        assertThat(member.isExpiredWithdrawn(boundary)).isTrue();
        assertThat(member.isRejoinable(boundary.plusSeconds(1))).isFalse();
        assertThat(member.isExpiredWithdrawn(boundary.plusSeconds(1))).isTrue();
        assertThat(Member.REJOIN_DAYS * 24).isEqualTo(336);
    }

    @Test
    void 정상_회원은_복원_대상도_정리_대상도_아니다() {
        Member member = Member.createEmailMember("여행자", "user@example.com", "{bcrypt}hash");
        LocalDateTime now = LocalDateTime.of(2026, 12, 20, 9, 0);

        assertThat(member.isRejoinable(now)).isFalse();
        assertThat(member.isExpiredWithdrawn(now)).isFalse();
    }

    @Test
    void 이메일_회원_복원은_ACTIVE_삭제_시각_비움_새_닉네임_집_주소_비밀번호() {
        Member member = Member.createEmailMember("여행자", "user@example.com", "{bcrypt}old");
        member.changeProfileImage("/api/members/me/profile-image?v=1", LocalDateTime.of(2026, 11, 30, 9, 0));
        member.withdraw(LocalDateTime.of(2026, 12, 1, 9, 0));
        LocalDateTime now = LocalDateTime.of(2026, 12, 5, 9, 0);

        member.restore("다시온여행자", "04524", "서울 중구 세종대로 110", null, "{bcrypt}new", now);

        assertThat(member.getStatus()).isEqualTo(Member.Status.ACTIVE);
        assertThat(member.getDeletedAt()).isNull();
        assertThat(member.getNickname()).isEqualTo("다시온여행자");
        assertThat(member.getZipCode()).isEqualTo("04524");
        assertThat(member.getAddress()).isEqualTo("서울 중구 세종대로 110");
        assertThat(member.getAddressDetail()).isNull();
        assertThat(member.getPasswordHash()).isEqualTo("{bcrypt}new");
        assertThat(member.getPasswordChangedAt()).isEqualTo(now);
        assertThat(member.getUpdatedAt()).isEqualTo(now);
        assertThat(member.getProfileImageUrl()).isEqualTo("/api/members/me/profile-image?v=1"); // 프로필 사진은 그대로
        assertThat(member.getEmailNormalized()).isEqualTo("user@example.com");
    }

    @Test
    void 소셜_회원_복원은_비밀번호_없이() {
        Member member = Member.createSocialMember(Member.Provider.KAKAO, "kakao-1", "테스트용");
        member.withdraw(LocalDateTime.of(2026, 12, 1, 9, 0));

        member.restore("다시온여행자", "04524", "서울 중구 세종대로 110", "101동", null, LocalDateTime.of(2026, 12, 5, 9, 0));

        assertThat(member.getStatus()).isEqualTo(Member.Status.ACTIVE);
        assertThat(member.getPasswordHash()).isNull();
        assertThat(member.getPasswordChangedAt()).isNull();
        assertThat(member.getProviderUserId()).isEqualTo("kakao-1");
    }

    @Test
    void 정상_회원은_복원할_수_없다() {
        Member member = Member.createEmailMember("여행자", "user@example.com", "{bcrypt}hash");

        assertThatThrownBy(() -> member.restore("닉", "04524", "서울", null, null, LocalDateTime.now()))
                .isInstanceOf(IllegalStateException.class);
    }
}
