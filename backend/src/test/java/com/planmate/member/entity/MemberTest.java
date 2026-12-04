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
}
