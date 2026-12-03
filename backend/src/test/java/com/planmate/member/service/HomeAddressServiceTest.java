package com.planmate.member.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.member.dto.HomeAddressRequest;
import com.planmate.member.dto.HomeAddressResponse;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

/** HomeAddressService 집 주소 조회·등록·수정 (ACC-05-02, C RTE-04-01 처음 값, DB 없이) */
@ExtendWith(MockitoExtension.class)
class HomeAddressServiceTest {

    @Mock
    private MemberRepository memberRepository;

    @InjectMocks
    private HomeAddressService homeAddressService;

    @Test
    void 우편번호와_기본_주소가_있으면_세_값을_그대로() {
        given(memberRepository.findById(1L))
                .willReturn(Optional.of(member(Member.Status.ACTIVE, "06236", "서울 강남구 테헤란로 1", "101동 202호")));

        assertThat(homeAddressService.find(1L))
                .contains(new HomeAddressResponse("06236", "서울 강남구 테헤란로 1", "101동 202호"));
    }

    @Test
    void 나머지_주소는_null이어도_된다() {
        given(memberRepository.findById(1L))
                .willReturn(Optional.of(member(Member.Status.ACTIVE, "06236", "서울 강남구 테헤란로 1", null)));

        assertThat(homeAddressService.find(1L))
                .contains(new HomeAddressResponse("06236", "서울 강남구 테헤란로 1", null));
    }

    @Test
    void memberId가_null이면_empty이고_저장소를_부르지_않는다() {
        assertThat(homeAddressService.find(null)).isEmpty();
        verifyNoInteractions(memberRepository);
    }

    @Test
    void 회원이_없으면_empty() {
        given(memberRepository.findById(1L)).willReturn(Optional.empty());

        assertThat(homeAddressService.find(1L)).isEmpty();
    }

    @Test
    void 탈퇴_처리_중이면_empty() {
        given(memberRepository.findById(1L))
                .willReturn(Optional.of(member(Member.Status.WITHDRAWN, "06236", "서울 강남구 테헤란로 1", "101동")));

        assertThat(homeAddressService.find(1L)).isEmpty();
    }

    @Test
    void 우편번호가_없거나_공백이면_empty() {
        given(memberRepository.findById(1L))
                .willReturn(Optional.of(member(Member.Status.ACTIVE, null, "서울 강남구 테헤란로 1", "101동")));
        given(memberRepository.findById(2L))
                .willReturn(Optional.of(member(Member.Status.ACTIVE, "  ", "서울 강남구 테헤란로 1", "101동")));

        assertThat(homeAddressService.find(1L)).isEmpty();
        assertThat(homeAddressService.find(2L)).isEmpty();
    }

    @Test
    void 기본_주소가_없거나_공백이면_empty() {
        given(memberRepository.findById(1L))
                .willReturn(Optional.of(member(Member.Status.ACTIVE, "06236", null, "101동")));
        given(memberRepository.findById(2L))
                .willReturn(Optional.of(member(Member.Status.ACTIVE, "06236", "", "101동")));

        assertThat(homeAddressService.find(1L)).isEmpty();
        assertThat(homeAddressService.find(2L)).isEmpty();
    }

    // ===== save (등록·수정) =====

    @Test
    void save는_회원의_집_주소를_바꾸고_저장한_값을_돌려준다() {
        Member member = member(Member.Status.ACTIVE, null, null, null);
        given(memberRepository.findById(1L)).willReturn(Optional.of(member));

        HomeAddressResponse response = homeAddressService.save(1L,
                new HomeAddressRequest(" 04524 ", "서울 중구 세종대로 110", " "));

        assertThat(response).isEqualTo(new HomeAddressResponse("04524", "서울 중구 세종대로 110", null));
        assertThat(member.getZipCode()).isEqualTo("04524");
        assertThat(member.getAddress()).isEqualTo("서울 중구 세종대로 110");
        assertThat(member.getAddressDetail()).isNull();
    }

    @Test
    void save할_회원이_없으면_LOGIN_REQUIRED() {
        given(memberRepository.findById(1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> homeAddressService.save(1L, new HomeAddressRequest("04524", "서울", null)))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.LOGIN_REQUIRED);
    }

    @Test
    void save는_쓰기_트랜잭션() throws NoSuchMethodException {
        Transactional tx = HomeAddressService.class.getMethod("save", Long.class, HomeAddressRequest.class)
                .getAnnotation(Transactional.class);
        assertThat(tx).isNotNull();
        assertThat(tx.readOnly()).isFalse();
    }

    @Test
    void find는_readOnly() throws NoSuchMethodException {
        Transactional tx = HomeAddressService.class.getMethod("find", Long.class).getAnnotation(Transactional.class);
        assertThat(tx).isNotNull();
        assertThat(tx.readOnly()).isTrue();
    }

    private static Member member(Member.Status status, String zipCode, String address, String addressDetail) {
        Member member = Member.createEmailMember("여행자", "user@example.com", "{bcrypt}hash");
        ReflectionTestUtils.setField(member, "memberId", 1L);
        ReflectionTestUtils.setField(member, "status", status);
        ReflectionTestUtils.setField(member, "zipCode", zipCode);
        ReflectionTestUtils.setField(member, "address", address);
        ReflectionTestUtils.setField(member, "addressDetail", addressDetail);
        return member;
    }
}
