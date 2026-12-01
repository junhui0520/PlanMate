package com.planmate.member.dto;

/**
 * ACC-05-02 집 주소. 우편번호·기본 주소는 카카오 우편번호 서비스 값, 나머지 주소는 직접 입력(비어 있을 수 있음).
 * C 나의 출발 안내(RTE-04-01)의 처음 값으로 쓴다.
 */
public record HomeAddressResponse(String zipCode, String address, String addressDetail) {
}
