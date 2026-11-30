package com.planmate.schedule.dto;

import com.planmate.place.dto.PlaceResponse;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * PLC-05-01 공동 후보 추가 입력값 (contracts/schedule.yaml CandidateAddRequest).
 * C의 공통 장소 형식(PLC-01-02) 그대로 받는다. 화면은 C 검색 결과 카드의 값을 넘긴다.
 * - 제공자는 여행 도시와 같아야 한다(국내 여행에 구글 장소를 넣지 않음). ADDRESS는 후보에 넣을 수 없다
 * - 좌표가 없는 장소는 넣을 수 없다(C 화면이 "위치를 확인할 수 없는 장소는 추가할 수 없어요."로 먼저 막음)
 * - 카카오 장소는 장소명이 있어야 한다(저장해서 보여 줌). 구글 장소의 이름·주소·카테고리는 받아도 저장하지 않는다(11/30 결정)
 */
public record CandidateAddRequest(
        @NotNull PlaceResponse.Provider provider,
        @NotBlank @Size(max = 300) String placeId,
        @Size(max = 200) String placeName,
        @Size(max = 300) String address,
        @NotNull @DecimalMin("-90") @DecimalMax("90") BigDecimal lat,
        @NotNull @DecimalMin("-180") @DecimalMax("180") BigDecimal lng,
        PlaceResponse.Category category) {
}
