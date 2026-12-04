package com.planmate.member.dto;

import com.planmate.auth.dto.SignupRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** ACC-05-01 닉네임·프로필 사진 수정값 검사 (A-F02, 가입과 같은 규칙) */
class ProfileUpdateRequestTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    @Test
    void 규칙_밖_닉네임은_닉네임_문구() {
        for (String nickname : new String[] {"a", "", "가".repeat(13), "공백 있음", "이모지😀", "dash-name"}) {
            assertThat(errors(new ProfileUpdateRequest(nickname, null)))
                    .as(nickname)
                    .containsEntry("nickname", SignupRequest.NICKNAME_MESSAGE);
        }
    }

    @Test
    void 예약어는_대소문자_무시하고_막는다() {
        for (String nickname : new String[] {"Admin", "ADMIN", "관리자", "운영자", "운영팀"}) {
            assertThat(errors(new ProfileUpdateRequest(nickname, null)))
                    .as(nickname)
                    .containsEntry("nicknameAllowed", SignupRequest.NICKNAME_RESERVED_MESSAGE)
                    .doesNotContainKey("nickname");
        }
        // administrator는 13자라 길이 규칙에도 걸린다(가입과 같음)
        assertThat(errors(new ProfileUpdateRequest("ADMINISTRATOR", null)))
                .containsEntry("nicknameAllowed", SignupRequest.NICKNAME_RESERVED_MESSAGE);
    }

    @Test
    void 닉네임이_null이거나_규칙_안이면_통과() {
        assertThat(errors(new ProfileUpdateRequest(null, null))).isEmpty();
        assertThat(errors(new ProfileUpdateRequest("가입시험_02", null))).isEmpty();
        assertThat(errors(new ProfileUpdateRequest(null, "/api/images/profile/x.png"))).isEmpty();
    }

    @Test
    void 사진_주소는_500자까지() {
        String base = "/api/images/profile/";
        assertThat(errors(new ProfileUpdateRequest(null, base + "a".repeat(500 - base.length())))).isEmpty();
        assertThat(errors(new ProfileUpdateRequest(null, base + "a".repeat(501 - base.length()))))
                .containsEntry("profileImageUrl", SignupRequest.INVALID_INPUT_MESSAGE);
    }

    @Test
    void 둘_다_null이면_바꿀_것이_없다() {
        assertThat(new ProfileUpdateRequest(null, null).hasNothingToChange()).isTrue();
        assertThat(new ProfileUpdateRequest("지은", null).hasNothingToChange()).isFalse();
        assertThat(new ProfileUpdateRequest(null, "").hasNothingToChange()).isFalse();
    }

    private static Map<String, String> errors(ProfileUpdateRequest request) {
        Set<ConstraintViolation<ProfileUpdateRequest>> violations = validator.validate(request);
        return violations.stream().collect(Collectors.toMap(
                v -> v.getPropertyPath().toString(), ConstraintViolation::getMessage, (a, b) -> a));
    }
}
