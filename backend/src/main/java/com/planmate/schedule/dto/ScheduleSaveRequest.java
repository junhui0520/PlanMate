package com.planmate.schedule.dto;

import com.planmate.schedule.entity.Visit;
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
        @NotEmpty @Size(max = ScheduleSaveRequest.MAX_CHANGES) List<@Valid @NotNull Change> changes
) {

    /** 한 번에 보낼 수 있는 변경 수 (여행 최대 7일 x 하루 25개 = 175개 + 메모를 넉넉히 담는 값) */
    public static final int MAX_CHANGES = 500;

    /**
     * 편집 동작 1건. 약속: contracts/schedule.yaml ScheduleChange
     * 화면은 편집 동작 1건마다 1개를 보내고, AI 적용(C)·복제(D)는 여러 개를 한 번에 보낸다.
     *
     * | type | 쓰는 칸 | 기능 |
     * |---|---|---|
     * | ADD | candidateId, dayNo, (startTime, stayMinutes) | SCH-02-01 그날 마지막 일정 뒤에 추가. 시간을 비우면 서버가 기본값을 채움 |
     * | UPDATE | visitId, (dayNo, startTime, stayMinutes, pinType, releasePin) | SCH-03-01 순서 변경·SCH-04-01 수정·SCH-04-02 고정. 비운 칸은 그대로 |
     * | DELETE | visitId | SCH-02-01 방문 하나만 삭제(메모도 함께) |
     * | MEMO_SAVE | visitId, content | SCH-05-01 메모 작성·수정. 내용을 다 지우면 삭제로 처리 |
     * | MEMO_DELETE | visitId | SCH-05-01 메모 삭제 |
     *
     * @param startTime   방문시간 "HH:mm"(현지, 24시간), 00:00~23:55, 5분 단위
     * @param stayMinutes 체류시간(분) 10~720, 5분 단위
     * @param pinType     바꿀 고정 상태. null이면 지금 고정 그대로 (SCH-04-02)
     * @param releasePin  [풀고 저장]: 고정된 값을 바꾸면서 고정을 함께 푼다 (SCH-04-01). pinType이 없으면 NONE이 된다
     * @param content     메모 내용 1~1,000자, 줄바꿈 허용
     */
    public record Change(
            @NotNull Type type,
            Long visitId,
            Long candidateId,
            Integer dayNo,
            String startTime,
            Integer stayMinutes,
            Visit.PinType pinType,
            Boolean releasePin,
            String content
    ) {

        /** 편집 동작 종류 */
        public enum Type {
            ADD, UPDATE, DELETE, MEMO_SAVE, MEMO_DELETE
        }
    }
}
