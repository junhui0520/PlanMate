package com.planmate.schedule.controller;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.route.dto.RouteSegmentResponse;
import com.planmate.schedule.dto.ChangedMarksResponse;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.dto.ScheduleSaveRequest;
import com.planmate.schedule.service.ScheduleSaveService;
import com.planmate.schedule.service.ScheduleService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 시간표 조회·일정 저장·구간 [다시 조회] 요청 받기 (SCH-01-01, SCH-06-01, RTE-02-01). 약속: contracts/schedule.yaml
 */
@RestController
@RequestMapping("/api/trips/{tripId}/schedule")
@RequiredArgsConstructor
public class ScheduleController {

    private final ScheduleService scheduleService;
    private final ScheduleSaveService scheduleSaveService;
    private final AccountStatusChecker accountStatusChecker;

    // SCH-01-01 여행 전체 시간표 (일차별 방문 항목·장소·메모). dayNo = 보고 있는 일차(해외 여행 구글 이동시간용, 선택)
    // COL-06-01 바뀐 항목 점: 안 읽은 일정 변경 알림의 방문·후보 ID
    @GetMapping("/changes")
    public ApiResponse<ChangedMarksResponse> getChangedMarks(@PathVariable("tripId") Long tripId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(scheduleService.getChangedMarks(tripId, memberId));
    }

    @GetMapping
    public ApiResponse<TimetableResponse> getSchedule(@PathVariable("tripId") Long tripId,
                                                      @RequestParam(value = "dayNo", required = false) Integer dayNo) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(scheduleService.getSchedule(tripId, memberId, dayNo));
    }

    // SCH-06-01 일정 저장 (편집 동작마다 바로). 저장한 뒤의 여행 전체 시간표를 돌려준다
    @PostMapping
    public ApiResponse<TimetableResponse> save(@PathVariable("tripId") Long tripId,
                                              @Valid @RequestBody ScheduleSaveRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(scheduleSaveService.save(tripId, memberId, request));
    }

    // RTE-02-01 [다시 조회]: 그 방문 -> 같은 날 다음 방문 구간을 다시 조회. 바로 '경로 확인 중'을 돌려준다(11/30 C와 정함)
    @PostMapping("/segments/{fromVisitId}/refresh")
    public ApiResponse<RouteSegmentResponse> refreshSegment(@PathVariable("tripId") Long tripId,
                                                            @PathVariable("fromVisitId") Long fromVisitId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(scheduleService.refreshSegment(tripId, memberId, fromVisitId));
    }
}
