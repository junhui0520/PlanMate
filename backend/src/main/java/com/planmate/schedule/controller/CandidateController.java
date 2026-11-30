package com.planmate.schedule.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.schedule.dto.CandidateAddRequest;
import com.planmate.schedule.dto.CandidateResponse;
import com.planmate.schedule.service.CandidateService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 공동 후보 추가·삭제·목록·필수 방문 요청 받기 (PLC-05). 약속: contracts/schedule.yaml
 */
@RestController
@RequestMapping("/api/trips/{tripId}/candidates")
@RequiredArgsConstructor
public class CandidateController {

    private final CandidateService candidateService;
    private final AccountStatusChecker accountStatusChecker;

    // PLC-05-02 후보 목록·배치 상태 (구글 장소는 이름·주소가 비어 있음)
    @GetMapping
    public ApiResponse<List<CandidateResponse>> getCandidates(@PathVariable("tripId") Long tripId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(candidateService.getCandidates(tripId, memberId));
    }

    // PLC-05-02 보이는 카드의 장소 정보 (예: /api/trips/12/candidates/places?candidateIds=301,302). 최대 100개
    @GetMapping("/places")
    public ApiResponse<List<CandidateResponse>> getPlaces(@PathVariable("tripId") Long tripId,
                                                          @RequestParam(name = "candidateIds") List<Long> candidateIds) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(candidateService.getPlaces(tripId, memberId, candidateIds));
    }

    // PLC-05-01 후보 추가 (누르면 바로 저장). 만든 후보를 돌려준다
    @PostMapping
    public ApiResponse<CandidateResponse> add(@PathVariable("tripId") Long tripId,
                                              @Valid @RequestBody CandidateAddRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(candidateService.add(tripId, memberId, request));
    }

    // PLC-05-01 후보 삭제. 성공하면 data 없음
    @DeleteMapping("/{candidateId}")
    public ApiResponse<Void> delete(@PathVariable("tripId") Long tripId, @PathVariable("candidateId") Long candidateId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        candidateService.delete(tripId, memberId, candidateId);
        return ApiResponse.ok();
    }

    // PLC-05-03 필수 방문 표시 (별 채우기). 성공하면 data 없음
    @PutMapping("/{candidateId}/required")
    public ApiResponse<Void> markRequired(@PathVariable("tripId") Long tripId,
                                          @PathVariable("candidateId") Long candidateId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        candidateService.changeRequired(tripId, memberId, candidateId, true);
        return ApiResponse.ok();
    }

    // PLC-05-03 필수 방문 해제 (별 비우기). 성공하면 data 없음
    @DeleteMapping("/{candidateId}/required")
    public ApiResponse<Void> unmarkRequired(@PathVariable("tripId") Long tripId,
                                            @PathVariable("candidateId") Long candidateId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        candidateService.changeRequired(tripId, memberId, candidateId, false);
        return ApiResponse.ok();
    }
}
