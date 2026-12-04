package com.planmate.savedplace.dto;

import java.util.List;

/**
 * PLC-04-01 하트 표시용: 내가 담은 장소 키 "provider:placeId" 전체 (최대 500개, contracts/savedplace.yaml).
 * 화면은 C의 placeKey(place)와 비교해 채워진 하트·지도 하트 핀을 보여 준다.
 */
public record SavedPlaceKeysResponse(
        List<String> keys) {
}
