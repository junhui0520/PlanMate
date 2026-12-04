package com.planmate.savedplace.dto;

import java.time.LocalDateTime;

import com.planmate.place.dto.PlaceResponse;
import com.planmate.savedplace.entity.SavedPlace;

/**
 * 보관함 장소 한 개 (contracts/savedplace.yaml SavedPlaceResponse).
 * place는 C의 공통 장소 형식 그대로라 B 후보 추가(PLC-05-01)·C 하트에 바로 넘길 수 있다.
 * - 카카오 장소: 저장한 값. fetchedAt = 담은 시각
 * - 구글 장소: C에서 다시 받은 값. 받지 못하면 이름·주소·카테고리·fetchedAt이 null이고(화면 "장소 정보를 불러오지 못했어요." + [다시 시도]),
 *   위경도는 저장된 값(30일 지나 지워졌으면 null)
 */
public record SavedPlaceResponse(
        Long savedId,
        PlaceResponse place,
        LocalDateTime savedAt) {

    /** 카카오 장소: 저장한 값으로 */
    public static SavedPlaceResponse ofStored(SavedPlace s) {
        PlaceResponse.Category category = s.getCategory() == null ? null : toCategory(s.getCategory());
        return new SavedPlaceResponse(s.getSavedId(), new PlaceResponse(PlaceResponse.Provider.valueOf(s.getProvider()),
                s.getPlaceId(), s.getPlaceName(), s.getAddress(), s.getLat(), s.getLng(), category, s.getSavedAt()),
                s.getSavedAt());
    }

    /** 구글 장소: C에서 다시 받은 값으로 (못 받았으면 이름 등이 null, 위경도는 저장값) */
    public static SavedPlaceResponse ofGoogle(SavedPlace s, PlaceResponse fetched) {
        boolean ok = fetched != null && fetched.placeName() != null;
        PlaceResponse place = ok ? fetched
                : new PlaceResponse(PlaceResponse.Provider.GOOGLE, s.getPlaceId(), null, null, s.getLat(), s.getLng(),
                        null, null);
        return new SavedPlaceResponse(s.getSavedId(), place, s.getSavedAt());
    }

    private static PlaceResponse.Category toCategory(String code) {
        try {
            return PlaceResponse.Category.valueOf(code);
        } catch (IllegalArgumentException e) {
            return PlaceResponse.Category.ETC; // 예전에 저장된 모르는 코드는 기타로
        }
    }
}
