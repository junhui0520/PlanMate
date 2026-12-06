package com.planmate.admin.dto;

import jakarta.validation.constraints.AssertTrue;

/**
 * ADM-01-03 이용 제한 해제 입력값. 제한 ID는 주소로 받는다.
 * 해제 사유는 앞뒤 공백을 지운 뒤 5~500자. 벗어나면 "입력값을 확인해 주세요."(정의서에 문구가 없어 12/6 결정).
 *
 * @param revokeReason 해제 사유
 */
public record RestrictionRevokeRequest(String revokeReason) {

    static final int REASON_MIN = 5;
    static final int REASON_MAX = 500;

    /** 해제 사유가 5~500자인지. 필드 오류 이름: revokeReasonValid */
    @AssertTrue(message = RestrictionRequest.INVALID_MESSAGE)
    public boolean isRevokeReasonValid() {
        // 글자 수는 화면 countChars와 같은 코드 포인트 기준
        String stripped = revokeReason == null ? "" : revokeReason.strip();
        int length = stripped.codePointCount(0, stripped.length());
        return length >= REASON_MIN && length <= REASON_MAX;
    }

    /** 앞뒤 공백을 지운 해제 사유 (저장값) */
    public String strippedRevokeReason() {
        return revokeReason == null ? null : revokeReason.strip();
    }
}
