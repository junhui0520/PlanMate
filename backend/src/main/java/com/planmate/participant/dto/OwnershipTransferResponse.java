package com.planmate.participant.dto;

import java.time.LocalDateTime;

/**
 * 지금 대기 중인 소유권 이전 요청 (COL-05-01~03). 요청자·대상자에게만 준다(다른 참여자는 null).
 *
 * @param requestId    이전 요청 ID (수락·거절·취소에 씀)
 * @param fromNickname 요청한 소유자 닉네임 (탈퇴 처리 중이면 null)
 * @param toNickname   받을 편집 참여자 닉네임
 * @param expiresAt    만료 시각 (요청 + 48시간, 서버 시각)
 * @param direction    SENT = 내가 보낸 요청(A-13 [취소]) / RECEIVED = 내가 받은 요청(A-14 [거절] [수락])
 */
public record OwnershipTransferResponse(Long requestId, Long fromMemberId, String fromNickname,
                                        Long toMemberId, String toNickname, LocalDateTime expiresAt,
                                        Direction direction) {

    public enum Direction { SENT, RECEIVED }
}
