package com.planmate.admin.dto;

import jakarta.validation.constraints.AssertTrue;

/**
 * ADM-02-04 관리자 비공개 해제 입력값. 게시물 ID는 주소로 받는다.
 * 해제 사유는 앞뒤 공백을 지운 뒤 5~500자(A-P22). 벗어나면 "입력값을 확인해 주세요."
 *
 * @param reason 해제 사유
 */
public record ReportUnhideRequest(String reason) {

    /** 해제 사유가 5~500자인지. 필드 오류 이름: reasonValid */
    @AssertTrue(message = ReportProcessRequest.INVALID_MESSAGE)
    public boolean isReasonValid() {
        return ReportProcessRequest.isReasonLengthValid(reason);
    }

    /** 앞뒤 공백을 지운 해제 사유 (저장값) */
    public String strippedReason() {
        return reason == null ? null : reason.strip();
    }
}
