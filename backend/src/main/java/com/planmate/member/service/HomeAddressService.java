package com.planmate.member.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.member.dto.HomeAddressRequest;
import com.planmate.member.dto.HomeAddressResponse;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 집 주소 (ACC-05-02, MEMBER.ZIP_CODE·ADDRESS·ADDRESS_DETAIL).
 * 본인 집 주소만 조회·등록·수정한다. 삭제는 없다(팀 회의에서 집 주소를 필수로 결정).
 * 관리자 화면에서는 부르지 않는다. 로그에 주소를 남기지 않는다.
 * 부르는 곳: C 나의 출발 안내(RTE-04-01) 처음 값(find) — 부르는 쪽이 로그인 회원 본인 ID를 넘긴다. 내 정보(MemberController).
 * 위치 확인은 HomeAddressLocator가 저장 전에 따로 한다(이 서비스가 C를 부르면 순환이 생김).
 */
@Service
@RequiredArgsConstructor
public class HomeAddressService {

    private final MemberRepository memberRepository;

    /**
     * 회원의 집 주소 (ACC-05-02).
     * memberId가 null이거나, 회원이 없거나, 탈퇴 처리 중이거나, 우편번호·기본 주소 중 하나라도 비어 있으면 empty
     * (C는 empty를 "출발 장소 미정"으로 본다). 나머지 주소는 값 그대로(null 허용).
     */
    @Transactional(readOnly = true)
    public Optional<HomeAddressResponse> find(Long memberId) {
        if (memberId == null) {
            return Optional.empty();
        }
        return memberRepository.findById(memberId)
                .filter(Member::isActive)
                .filter(member -> hasText(member.getZipCode()) && hasText(member.getAddress()))
                .map(member -> new HomeAddressResponse(member.getZipCode(), member.getAddress(),
                        member.getAddressDetail()));
    }

    /**
     * 집 주소 등록·수정 (ACC-05-02). 입력 검사는 HomeAddressRequest, 위치 확인은 컨트롤러가 먼저 HomeAddressLocator로 한다.
     * 회원이 없으면 LOGIN_REQUIRED(비밀번호 변경과 같음). 저장한 값을 돌려준다.
     */
    @Transactional
    public HomeAddressResponse save(Long memberId, HomeAddressRequest request) {
        Member member = memberRepository.findById(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.LOGIN_REQUIRED));
        member.changeHomeAddress(request.zipCode(), request.address(), request.addressDetail());
        return new HomeAddressResponse(member.getZipCode(), member.getAddress(), member.getAddressDetail());
    }

    // 공백만 있는 값도 비어 있음으로 본다
    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
