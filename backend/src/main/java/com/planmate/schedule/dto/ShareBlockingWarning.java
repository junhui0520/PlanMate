package com.planmate.schedule.dto;

import java.util.List;

/**
 * 커뮤니티 공유를 막는 경고 확인 결과 (ScheduleWarningService.findShareBlockingWarning, D 공유하기·게시물 갱신에서 부름).
 *
 * @param blocked 공유를 막을 경고(겹침 5분 초과·자정 넘김)가 하나라도 있으면 true
 * @param dayNos  그 경고가 있는 일차 번호(작은 순, 중복 없음). 없으면 빈 목록
 */
public record ShareBlockingWarning(boolean blocked, List<Integer> dayNos) {

    public static ShareBlockingWarning of(List<Integer> dayNos) {
        return new ShareBlockingWarning(!dayNos.isEmpty(), List.copyOf(dayNos));
    }
}
