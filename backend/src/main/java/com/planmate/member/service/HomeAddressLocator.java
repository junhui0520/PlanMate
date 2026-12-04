package com.planmate.member.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.member.dto.HomeAddressRequest;
import com.planmate.place.service.PlaceSearchService;
import com.planmate.place.service.PlaceSearchService.AddressLocation;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 집 주소 위치 확인 (ACC-05-02 내 정보, ACC-01-04 이메일 가입, ACC-03-02 소셜 가입이 같이 쓴다).
 * - C PlaceSearchService.locateAddress(#154)로 확인한다.
 * - 컨트롤러가 저장 트랜잭션 밖에서 저장보다 먼저 부른다(외부 호출을 DB 트랜잭션 안에서 하지 않게). 그래서 @Transactional이 없다.
 * - C 주소 변환 함수에는 기본 주소만 보내고 우편번호·나머지 주소는 보내지 않는다. 좌표는 저장하지 않는다(MEMBER 칸 그대로).
 * - 못 찾음 → HOME_ADDRESS_NOT_LOCATED, 호출 실패(키 없음·한도 초과 포함) → HOME_ADDRESS_SAVE_FAILED.
 * - 주소 원문은 로그·예외 메시지에 남기지 않는다.
 * HomeAddressService와 따로 둔 이유: C 출발 안내(RTE-04-01)가 HomeAddressService를 부르므로,
 * HomeAddressService가 C를 부르면 순환 의존이 생긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HomeAddressLocator {

    private final PlaceSearchService placeSearchService;

    /** 기본 주소의 위치를 찾을 수 있는지 확인한다. 찾으면 그대로 돌아오고, 아니면 BusinessException (ACC-05-02) */
    public void requireLocated(HomeAddressRequest request) {
        // 빈 값은 @Valid(HomeAddressRequest)가 먼저 막는다
        AddressLocation location = placeSearchService.locateAddress(request.address());
        switch (location.status()) {
            case FOUND -> {
                // 좌표는 확인에만 쓰고 저장하지 않는다
            }
            case NOT_FOUND -> throw new BusinessException(ErrorCode.HOME_ADDRESS_NOT_LOCATED);
            case FAILED -> {
                // 키 없음·오류 응답·시간 초과·한도 초과. 운영 확인용으로 주소 없이 남긴다
                log.warn("집 주소 위치 확인 호출 실패 rateLimited={}", location.rateLimited());
                throw new BusinessException(ErrorCode.HOME_ADDRESS_SAVE_FAILED);
            }
        }
    }
}
