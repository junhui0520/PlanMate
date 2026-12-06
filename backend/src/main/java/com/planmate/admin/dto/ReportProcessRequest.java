package com.planmate.admin.dto;

import com.planmate.admin.entity.ReportAction;
import jakarta.validation.constraints.AssertTrue;

import java.time.LocalDateTime;

/**
 * ADM-02-03 신고 처리 입력값. 신고 ID는 주소로 받는다.
 * - 결과: HIDE(게시물 관리자 비공개) / DELETE(댓글 삭제) / DISMISS(기각) / GONE(대상 없음으로 종료). UNHIDE는 받지 않는다.
 *   결과와 대상 종류가 맞는지는 서비스가 신고 행을 잠근 뒤 본다.
 * - 처리 사유: 앞뒤 공백을 지운 뒤 5~500자(A-P21, 코드 포인트 기준). 벗어나면 "입력값을 확인해 주세요."
 *
 * @param decision          처리 결과
 * @param reason            처리 사유
 * @param expectedUpdatedAt 게시물 신고를 HIDE·DISMISS할 때 상세에서 받은 post.updatedAt 그대로(수정한 적 없으면 null).
 *                          지금 값과 다르면 REPORT_TARGET_CHANGED. 댓글·GONE이면 보지 않는다
 */
public record ReportProcessRequest(ReportAction.Decision decision, String reason, LocalDateTime expectedUpdatedAt) {

    static final String INVALID_MESSAGE = "입력값을 확인해 주세요.";
    static final int REASON_MIN = 5;
    static final int REASON_MAX = 500;

    /** 결과가 있고 UNHIDE가 아닌지. 필드 오류 이름: decisionAllowed */
    @AssertTrue(message = INVALID_MESSAGE)
    public boolean isDecisionAllowed() {
        return decision != null && decision != ReportAction.Decision.UNHIDE;
    }

    /** 처리 사유가 5~500자인지. 필드 오류 이름: reasonValid */
    @AssertTrue(message = INVALID_MESSAGE)
    public boolean isReasonValid() {
        return isReasonLengthValid(reason);
    }

    /** 앞뒤 공백을 지운 처리 사유 (저장값) */
    public String strippedReason() {
        return reason == null ? null : reason.strip();
    }

    // ADM-02-03·04 사유 5~500자 (앞뒤 공백 제외, 화면 countChars와 같은 코드 포인트 기준)
    static boolean isReasonLengthValid(String value) {
        String stripped = value == null ? "" : value.strip();
        int length = stripped.codePointCount(0, stripped.length());
        return length >= REASON_MIN && length <= REASON_MAX;
    }
}
