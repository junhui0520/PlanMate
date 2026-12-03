package com.planmate.member.service;

import com.planmate.member.dto.HomeAddressRequest;
import org.springframework.stereotype.Component;

/**
 * 집 주소 위치 확인 (ACC-05-02 내 정보, ACC-01-04 이메일 가입, ACC-03-02 소셜 가입이 같이 쓴다).
 * - 컨트롤러가 저장 트랜잭션 밖에서 저장보다 먼저 부른다(외부 호출을 DB 트랜잭션 안에서 하지 않게). 그래서 @Transactional이 없다.
 * - C 주소 변환 함수에는 기본 주소만 보내고 나머지 주소는 보내지 않는다. 좌표는 저장하지 않는다(MEMBER 칸 그대로).
 * - 못 찾음 → HOME_ADDRESS_NOT_LOCATED, 호출 실패(키 없음·한도 초과 포함) → HOME_ADDRESS_SAVE_FAILED.
 * HomeAddressService와 따로 둔 이유: C 출발 안내(RTE-04-01)가 HomeAddressService를 부르므로,
 * HomeAddressService가 C를 부르면 순환 의존이 생긴다.
 */
@Component
public class HomeAddressLocator {

    /** 기본 주소의 위치를 찾을 수 있는지 확인한다. 찾으면 그대로 돌아오고, 아니면 BusinessException */
    public void requireLocated(HomeAddressRequest request) {
        // TODO(C에 요청): 주소 위치 확인 함수(PLC-01-02) — 연결 전까지는 확인 없이 통과
    }
}
