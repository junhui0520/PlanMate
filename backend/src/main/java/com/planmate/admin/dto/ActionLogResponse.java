package com.planmate.admin.dto;

import com.planmate.admin.entity.MemberRestriction;

import java.time.LocalDateTime;

/**
 * 조치 이력 한 줄 (ADM-01-04, Figma A-19). 이용 제한 행 1개 → '이용 제한' 줄, 관리자가 일찍 해제했으면 '관리자 해제' 줄이 하나 더.
 * 기간이 끝나 저절로 풀린 제한은 줄을 만들지 않고 상태로만 보인다. 신고 조치(REPORT_ACTION) 줄은 3단계에서 더한다.
 *
 * @param at            일시. 이용 제한 = 시작 시각, 관리자 해제 = 해제 시각(해제 사유가 있는 행의 종료 시각)
 * @param reasonCode    이용 제한 사유 (관리자 해제 줄은 null)
 * @param adminNote     관리자 메모 (이용 제한 줄만, 관리자만 봄)
 * @param revokeReason  해제 사유 (관리자 해제 줄만)
 * @param startsAt      기간 시작 (이용 제한 줄만, 관리자 해제 줄은 null → 화면 "-")
 * @param endsAt        기간 끝 (해제됐으면 해제 시각, 종료 시각이 없으면 null)
 * @param adminNickname 조치한 관리자 닉네임 (관리자 회원이 지워졌거나 탈퇴 처리 중이면 null → 화면 "-")
 */
public record ActionLogResponse(LocalDateTime at, Action action, MemberRestriction.Reason reasonCode, String adminNote,
                                String revokeReason, LocalDateTime startsAt, LocalDateTime endsAt, String adminNickname) {

    /** 조치 종류: 이용 제한 / 관리자 해제 */
    public enum Action { RESTRICT, REVOKE }
}
