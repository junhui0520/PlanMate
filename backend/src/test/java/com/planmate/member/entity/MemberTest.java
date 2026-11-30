package com.planmate.member.entity;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** ACC-04-01·03 비밀번호 바꾸기 */
class MemberTest {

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
