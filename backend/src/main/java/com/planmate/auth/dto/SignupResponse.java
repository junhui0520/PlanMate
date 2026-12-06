package com.planmate.auth.dto;

/**
 * 이메일 가입 결과 (ACC-01-04). 약속: contracts/auth.yaml POST /api/auth/signup
 * - restored: 탈퇴 후 2주 안 재가입이라 탈퇴 전 회원·여행을 복원했으면 true(A-U02), 새 회원이면 false.
 *   화면은 true면 "탈퇴 전 정보와 여행을 복원했어요.", false면 지금처럼 가입 완료 안내를 띄운 뒤 로그인 화면으로 간다.
 */
public record SignupResponse(boolean restored) {
}
