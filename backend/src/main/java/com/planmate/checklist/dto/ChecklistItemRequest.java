package com.planmate.checklist.dto;

import jakarta.validation.constraints.NotNull;

/**
 * SUP-02-02·04 항목 추가·수정 입력값.
 * 내용 1~100자 한 줄. 앞뒤 공백·제어문자 처리와 길이 검사는 서비스가 한다(공백만이면 저장하지 않음).
 */
public record ChecklistItemRequest(String content) {

    /** SUP-02-03 공동 항목 내 체크 / SUP-02-04 개인 항목 체크 */
    public record Check(@NotNull Boolean checked) {
    }
}
