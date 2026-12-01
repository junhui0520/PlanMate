package com.planmate.route.dto;

/**
 * 이동수단 선택값 (RTE-01-01). 약속: contracts/route.yaml
 *
 * @param travelMode TRANSIT_WALK(대중교통+도보) / CAR(자동차). 그 밖의 값이면 400 INVALID_INPUT
 */
public record TransportModeRequest(String travelMode) {
}
