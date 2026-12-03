package com.planmate.member.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** ACC-05-02 집 주소 입력 검사 (가입 ACC-01-04·ACC-03-02도 같이 씀) */
class HomeAddressRequestTest {

    private static final String REQUIRED = "집 주소를 입력해 주세요.";
    private static final String INVALID = "입력값을 확인해 주세요.";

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
    void 정상_값은_오류가_없다() {
        assertThat(validator.validate(new HomeAddressRequest("04524", "서울 중구 세종대로 110", "101동 202호"))).isEmpty();
        assertThat(validator.validate(new HomeAddressRequest("04524", "서울 중구 세종대로 110", null))).isEmpty();
    }

    @Test
    void 우편번호_기본_주소가_비면_칸마다_필수_문구_하나() {
        for (String blank : new String[]{null, "", "   "}) {
            Set<ConstraintViolation<HomeAddressRequest>> violations =
                    validator.validate(new HomeAddressRequest(blank, blank, null));

            assertThat(messages(violations, "zipCode")).containsExactly(REQUIRED);
            assertThat(messages(violations, "address")).containsExactly(REQUIRED);
        }
    }

    @Test
    void 우편번호가_5자리_숫자가_아니면_입력값_문구() {
        for (String zipCode : new String[]{"1234", "123456", "12a45"}) {
            assertThat(messages(validator.validate(new HomeAddressRequest(zipCode, "서울 중구 세종대로 110", null)), "zipCode"))
                    .containsExactly(INVALID);
        }
    }

    @Test
    void 기본_주소_301자_나머지_주소_201자면_입력값_문구() {
        Set<ConstraintViolation<HomeAddressRequest>> violations =
                validator.validate(new HomeAddressRequest("04524", "가".repeat(301), "나".repeat(201)));

        assertThat(messages(violations, "address")).containsExactly(INVALID);
        assertThat(messages(violations, "addressDetail")).containsExactly(INVALID);
        assertThat(validator.validate(new HomeAddressRequest("04524", "가".repeat(300), "나".repeat(200)))).isEmpty();
    }

    @Test
    void 앞뒤_공백을_지우고_빈_나머지_주소는_null() {
        HomeAddressRequest request = new HomeAddressRequest(" 04524 ", " 서울 중구 세종대로 110 ", "   ");

        assertThat(request.zipCode()).isEqualTo("04524");
        assertThat(request.address()).isEqualTo("서울 중구 세종대로 110");
        assertThat(request.addressDetail()).isNull();
        assertThat(new HomeAddressRequest("04524", "서울", " 101동 ").addressDetail()).isEqualTo("101동");
    }

    @Test
    void toString에_주소가_나오지_않는다() {
        String text = new HomeAddressRequest("04524", "서울 중구 세종대로 110", "101동 202호").toString();

        assertThat(text).isEqualTo("HomeAddressRequest[***]").doesNotContain("04524", "세종대로", "101동");
    }

    private static List<String> messages(Set<ConstraintViolation<HomeAddressRequest>> violations, String field) {
        return violations.stream()
                .filter(v -> v.getPropertyPath().toString().equals(field))
                .map(ConstraintViolation::getMessage)
                .toList();
    }
}
