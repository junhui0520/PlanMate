package com.planmate.participant.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** COL-01-01 초대 토큰 만들기·해시·암호화 (A-P13, JDK 기능만) */
class InviteTokenCodecTest {

    private static final String SECRET = "test-only-invite-secret"; // 시험용 값

    private final InviteTokenCodec codec = new InviteTokenCodec(SECRET);

    @Test
    void 토큰은_43자_base64url이고_매번_다르다() {
        String a = codec.newToken();
        String b = codec.newToken();

        assertThat(a).hasSize(43).matches("^[A-Za-z0-9_-]{43}$");
        assertThat(a).isNotEqualTo(b);
        assertThat(InviteTokenCodec.isWellFormed(a)).isTrue();
    }

    @Test
    void 모양이_틀린_토큰은_거른다() {
        assertThat(InviteTokenCodec.isWellFormed(null)).isFalse();
        assertThat(InviteTokenCodec.isWellFormed("")).isFalse();
        assertThat(InviteTokenCodec.isWellFormed("short")).isFalse();
        assertThat(InviteTokenCodec.isWellFormed("a".repeat(42) + "=")).isFalse();
        assertThat(InviteTokenCodec.isWellFormed("a".repeat(44))).isFalse();
    }

    @Test
    void 해시는_SHA256_hex_64자이고_같은_토큰이면_같다() {
        String token = codec.newToken();

        assertThat(codec.hash(token)).hasSize(64).matches("^[0-9a-f]{64}$").isEqualTo(codec.hash(token));
        assertThat(codec.hash(token)).isNotEqualTo(codec.hash(codec.newToken()));
        // 키가 없어도 해시는 같은 값 (찾기용이라 키와 무관)
        assertThat(new InviteTokenCodec("").hash(token)).isEqualTo(codec.hash(token));
    }

    @Test
    void 암호화하면_원문이_안_보이고_다시_풀면_원문이다() {
        String token = codec.newToken();

        String sealed = codec.encrypt(token);

        assertThat(sealed).doesNotContain(token).hasSizeLessThanOrEqualTo(512);
        assertThat(codec.encrypt(token)).isNotEqualTo(sealed); // IV가 매번 달라 암호문도 다름
        assertThat(codec.decrypt(sealed)).isEqualTo(token);
    }

    @Test
    void 키가_다르거나_암호문이_깨지면_INVITE_CREATE_FAILED() {
        String sealed = codec.encrypt(codec.newToken());

        assertThatThrownBy(() -> new InviteTokenCodec("other-secret").decrypt(sealed))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVITE_CREATE_FAILED);
        assertThatThrownBy(() -> codec.decrypt("깨진값"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVITE_CREATE_FAILED);
    }

    @Test
    void 키가_비어_있으면_암호화_풀기만_INVITE_CREATE_FAILED이고_약한_기본_키를_쓰지_않는다() {
        InviteTokenCodec noKey = new InviteTokenCodec("  ");

        assertThatThrownBy(noKey::requireKey).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVITE_CREATE_FAILED);
        assertThatThrownBy(() -> noKey.encrypt("x".repeat(43))).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVITE_CREATE_FAILED);
        assertThatThrownBy(() -> noKey.decrypt("abc")).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVITE_CREATE_FAILED);
    }

    @Test
    void 예외_메시지에_토큰이_들어가지_않는다() {
        String token = codec.newToken();
        String sealed = codec.encrypt(token);

        assertThatThrownBy(() -> new InviteTokenCodec("other-secret").decrypt(sealed))
                .message().doesNotContain(token).doesNotContain(sealed);
    }
}
