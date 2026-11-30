package com.planmate.schedule.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * SCH-06-01 일정 저장 요청. 약속: contracts/schedule.yaml ScheduleSaveRequest
 *
 * @param requestKey 요청 식별값(화면이 만든 값, 64자 이하). 같은 값은 한 번만 처리한다(중복 저장 방지)
 * @param changes    편집 동작 목록. 하나라도 권한·형식·고정 오류면 전체를 저장하지 않는다
 */
public record ScheduleSaveRequest(
        @NotBlank @Size(max = 64) String requestKey,
        @NotEmpty @Size(max = ScheduleSaveRequest.MAX_CHANGES) List<@Valid @NotNull ScheduleChange> changes
) {

    /** 한 번에 보낼 수 있는 변경 수 (여행 최대 7일 x 하루 25개 = 175개 + 메모를 넉넉히 담는 값) */
    public static final int MAX_CHANGES = 500;
}
