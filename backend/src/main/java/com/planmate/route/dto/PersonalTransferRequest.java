package com.planmate.route.dto;

/**
 * 출발 공항 선택값 (RTE-04-01 [저장]). 약속: contracts/route.yaml
 *
 * @param airportCode 국내 공항 15곳 코드 중 하나 (예: "GMP"). 목록에 없으면 400 INVALID_INPUT
 */
public record PersonalTransferRequest(String airportCode) {

    /**
     * 카카오맵 길찾기 좌표 요청 (RTE-05-01). 출발 장소는 저장하지 않고 좌표를 찾는 데만 쓴다.
     * 주소가 URL·로그에 남지 않게 본문(POST)으로 받는다.
     *
     * @param originAddress 출발 장소 기본 주소 (카카오 우편번호 서비스에서 고른 주소, 나머지 주소는 넣지 않음). 1~200자
     * @param airportCode   출발 공항 코드. 저장 전(설정 창)에도 쓰므로 저장된 값이 아니라 화면이 넘긴 값을 쓴다
     */
    public record RoutePoints(String originAddress, String airportCode) {
    }
}
