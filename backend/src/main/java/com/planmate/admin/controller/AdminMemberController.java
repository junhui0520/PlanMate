package com.planmate.admin.controller;

import com.planmate.admin.dto.AdminMemberDetailResponse;
import com.planmate.admin.dto.AdminMemberResponse;
import com.planmate.admin.dto.AdminTripScheduleResponse;
import com.planmate.admin.dto.RestrictionRequest;
import com.planmate.admin.dto.RestrictionRevokeRequest;
import com.planmate.admin.service.AdminMemberService;
import com.planmate.admin.service.AdminMemberService.RestrictionFilter;
import com.planmate.admin.service.MemberRestrictionService;
import com.planmate.common.response.ApiResponse;
import com.planmate.common.response.PageResponse;
import com.planmate.member.entity.Member;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 회원 조회 (ADM-01-01 목록·상세·일정, ADM-01-04 조치 이력), 이용 제한 설정·해제 (ADM-01-02·03).
 * 약속: contracts/admin.yaml
 * 주소 단계(/api/admin/**)에서 관리자만 통과하고, 서비스가 DB의 관리자 역할을 다시 확인한다.
 */
@RestController
@RequestMapping("/api/admin/members")
@RequiredArgsConstructor
public class AdminMemberController {

    private final AdminMemberService adminMemberService;
    private final MemberRestrictionService memberRestrictionService;

    // ADM-01-01 회원 목록 (검색어·가입 유형·제한 상태, 가입일 최신순 20명씩)
    @GetMapping
    public ApiResponse<PageResponse<AdminMemberResponse>> list(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Member.Provider provider,
            @RequestParam(defaultValue = "ALL") RestrictionFilter restriction,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = "입력값을 확인해 주세요.") int page) {
        return ApiResponse.ok(adminMemberService.search(keyword, provider, restriction, page));
    }

    // ADM-01-01·04 회원 상세 (열 때마다 회원 정보 열람 기록 1행)
    @GetMapping("/{memberId}")
    public ApiResponse<AdminMemberDetailResponse> detail(@PathVariable Long memberId) {
        return ApiResponse.ok(adminMemberService.findDetail(memberId));
    }

    // ADM-01-01 회원이 참여한 여행의 일정 (조회만)
    @GetMapping("/{memberId}/trips/{tripId}/schedule")
    public ApiResponse<AdminTripScheduleResponse> schedule(@PathVariable Long memberId, @PathVariable Long tripId) {
        return ApiResponse.ok(adminMemberService.findSchedule(memberId, tripId));
    }

    // ADM-01-02 이용 제한 설정 (본인 재확인 5분 안). 성공하면 화면이 상세를 다시 읽는다
    @PostMapping("/{memberId}/restrictions")
    public ApiResponse<Void> restrict(@PathVariable Long memberId, @Valid @RequestBody RestrictionRequest request) {
        memberRestrictionService.restrict(memberId, request);
        return ApiResponse.ok();
    }

    // ADM-01-03 이용 제한 해제 (본인 재확인 5분 안)
    @PostMapping("/{memberId}/restrictions/{restrictionId}/revoke")
    public ApiResponse<Void> revoke(@PathVariable Long memberId, @PathVariable Long restrictionId,
                                    @Valid @RequestBody RestrictionRevokeRequest request) {
        memberRestrictionService.revoke(memberId, restrictionId, request);
        return ApiResponse.ok();
    }
}
