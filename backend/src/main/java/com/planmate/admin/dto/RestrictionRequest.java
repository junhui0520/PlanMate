package com.planmate.admin.dto;

import com.planmate.admin.entity.MemberRestriction;
import jakarta.validation.constraints.AssertTrue;

import java.util.Set;

/**
 * ADM-01-02 이용 제한 설정 입력값. 대상 회원 ID는 주소로 받는다. 시작 시각은 받지 않는다(서버 처리 시각).
 * 관리자 메모 길이는 앞뒤 공백을 지운 뒤 센다(12/6 결정).
 * - 사유 없음 또는 메모가 비었거나 10자 미만 → "제한 사유와 관리자 메모를 입력해 주세요."(기능정의서)
 * - 메모 1,000자 초과·기간이 1/3/7/30일이 아님 → "입력값을 확인해 주세요."
 *
 * @param reasonCode 사유 8가지 중 하나 ('기타'도 ETC만, 설명은 관리자 메모)
 * @param adminNote  관리자 메모 (사유 설명·근거, 10~1,000자)
 * @param days       제한 기간 1 / 3 / 7 / 30일
 */
public record RestrictionRequest(MemberRestriction.Reason reasonCode, String adminNote, Integer days) {

    static final String REQUIRED_MESSAGE = "제한 사유와 관리자 메모를 입력해 주세요.";
    static final String INVALID_MESSAGE = "입력값을 확인해 주세요.";
    static final int NOTE_MIN = 10;
    static final int NOTE_MAX = 1000;
    /** A-P20 제한 기간 */
    public static final Set<Integer> ALLOWED_DAYS = Set.of(1, 3, 7, 30);

    /** 사유를 골랐고 메모가 10자 이상인지. 필드 오류 이름: reasonAndNoteEntered */
    @AssertTrue(message = REQUIRED_MESSAGE)
    public boolean isReasonAndNoteEntered() {
        return reasonCode != null && noteLength() >= NOTE_MIN;
    }

    /** 메모가 1,000자 이하인지(화면에서는 막혀 있음). 필드 오류 이름: adminNoteWithinLimit */
    @AssertTrue(message = INVALID_MESSAGE)
    public boolean isAdminNoteWithinLimit() {
        return noteLength() <= NOTE_MAX;
    }

    /** 기간이 1/3/7/30일 중 하나인지. 필드 오류 이름: daysAllowed */
    @AssertTrue(message = INVALID_MESSAGE)
    public boolean isDaysAllowed() {
        return days != null && ALLOWED_DAYS.contains(days);
    }

    /** 앞뒤 공백을 지운 관리자 메모 (저장값) */
    public String strippedAdminNote() {
        return adminNote == null ? null : adminNote.strip();
    }

    // 글자 수는 화면(shared/utils/validation countChars)과 같은 코드 포인트 기준. DB도 1,000 CHAR(글자 단위)
    private int noteLength() {
        if (adminNote == null) {
            return 0;
        }
        String stripped = adminNote.strip();
        return stripped.codePointCount(0, stripped.length());
    }
}
