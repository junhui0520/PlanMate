package com.planmate.savedplace.controller;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.response.PageResponse;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.savedplace.dto.SavedPlaceKeysResponse;
import com.planmate.savedplace.dto.SavedPlaceRequest;
import com.planmate.savedplace.dto.SavedPlaceResponse;
import com.planmate.savedplace.service.SavedPlaceService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * 장소 보관함 요청 받기 (PLC-04-01·02). 약속: contracts/savedplace.yaml
 * POST는 "이미 담았으면 그대로 성공", DELETE는 "없으면 그대로 성공"이다.
 */
@RestController
@RequiredArgsConstructor
public class SavedPlaceController {

    private final SavedPlaceService savedPlaceService;

    // PLC-04-01 즐겨찾기 담기 (빈 하트 누름)
    @PostMapping("/api/saved-places")
    public ApiResponse<SavedPlaceResponse> save(@Valid @RequestBody SavedPlaceRequest request) {
        return ApiResponse.ok(savedPlaceService.save(request));
    }

    // PLC-04-01·02 즐겨찾기 삭제 (확인 창 [삭제] 뒤)
    @DeleteMapping("/api/saved-places/{provider}/{placeId}")
    public ApiResponse<Void> delete(@PathVariable PlaceResponse.Provider provider, @PathVariable String placeId) {
        savedPlaceService.delete(provider, placeId);
        return ApiResponse.ok();
    }

    // PLC-04-01 하트 표시용: 내가 담은 장소 키 ("KAKAO:123")
    @GetMapping("/api/saved-places/keys")
    public ApiResponse<SavedPlaceKeysResponse> getKeys() {
        return ApiResponse.ok(savedPlaceService.getKeys());
    }

    // PLC-04-02 [다시 시도]: 정보를 받지 못한 구글 장소 한 줄만 다시 받기
    @GetMapping("/api/saved-places/{savedId}")
    public ApiResponse<SavedPlaceResponse> refreshOne(@PathVariable Long savedId) {
        return ApiResponse.ok(savedPlaceService.refreshOne(savedId));
    }

    // PLC-04-02 내 보관함 목록 (10개씩, 지역·카테고리·검색어)
    @GetMapping("/api/saved-places")
    public ApiResponse<PageResponse<SavedPlaceResponse>> getMyList(
            @RequestParam(required = false) SavedPlaceService.Region region,
            @RequestParam(required = false) PlaceResponse.Category category,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Long after,
            @RequestParam(required = false) Integer page) {
        return ApiResponse.ok(savedPlaceService.getMyList(region, category, q, after, page));
    }

    // PLC-05-01 [내 보관함에서 불러오기]용: 여행 도시의 지도 제공자와 같고 도시 중심 100km 안인 장소만 (위경도 없는 구글 장소는 포함)
    @GetMapping("/api/trips/{tripId}/saved-places")
    public ApiResponse<PageResponse<SavedPlaceResponse>> getForTrip(
            @PathVariable Long tripId,
            @RequestParam(required = false) Long after,
            @RequestParam(required = false) Integer page) {
        return ApiResponse.ok(savedPlaceService.getForTrip(tripId, after, page));
    }
}
