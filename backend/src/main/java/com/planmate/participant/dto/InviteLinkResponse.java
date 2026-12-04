package com.planmate.participant.dto;

import java.time.LocalDateTime;

/**
 * 초대 링크 (COL-01-01, 소유자에게만). 기본 역할은 항상 조회 참여자(VIEWER)라 칸을 두지 않는다.
 *
 * @param inviteId  초대 ID (폐기할 때 함께 보낸다)
 * @param inviteUrl 공유 주소 (화면 주소 + /invite/{토큰}). 만료돼도 그대로 주고 화면이 [초대 링크 만들기]를 보여 준다
 * @param expiresAt 만료 시각 (발급 + 7일)
 * @param expired   지금 만료됐는지 (서버 시각 기준)
 */
public record InviteLinkResponse(Long inviteId, String inviteUrl, LocalDateTime expiresAt, boolean expired) {

    /** 로그·예외에 링크(토큰)가 찍히지 않게 */
    @Override
    public String toString() {
        return "InviteLinkResponse[inviteId=" + inviteId + ", expiresAt=" + expiresAt + ", expired=" + expired + "]";
    }
}
