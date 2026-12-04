package com.planmate.savedplace.dto;

import java.math.BigDecimal;

import com.planmate.place.dto.PlaceResponse;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * PLC-04-01 보관할 장소 = C의 공통 장소 형식(PLC-01-02) 그대로 (contracts/savedplace.yaml SavedPlaceRequest).
 * - ADDRESS(장소 ID 없는 주소)는 담을 수 없다
 * - 카카오 장소는 장소명이 있어야 한다(저장해서 보여 줌)
 * - 구글 장소는 장소 ID만 저장한다. 이름·주소·카테고리·좌표는 받아도 저장하지 않는다(V05)
 */
public record SavedPlaceRequest(
        @NotNull PlaceResponse.Provider provider,
        @NotBlank @Size(max = 300) String placeId,
        @Size(max = 200) String placeName,
        @Size(max = 300) String address,
        PlaceResponse.Category category,
        @DecimalMin("-90") @DecimalMax("90") BigDecimal lat,
        @DecimalMin("-180") @DecimalMax("180") BigDecimal lng) {
}
