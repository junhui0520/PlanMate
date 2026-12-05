package com.planmate.member.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 탈퇴하면 영향받는 소유 여행 목록 (ACC-06-01, Figma A-09). 활성 여행 먼저, 그다음 휴지통.
 *
 * @param trips 내가 소유한 여행(활성·휴지통)
 */
public record WithdrawalImpactResponse(List<Trip> trips) {

    /**
     * 소유 여행 한 개.
     *
     * @param status           ACTIVE(활성) / TRASHED(휴지통)
     * @param participantCount 나를 뺀 여행 참여자 수 (탈퇴 처리 중 회원 제외). 0이면 "여행 참여자 없음"
     * @param pendingTransfer  내가 보낸 쓸 수 있는 소유권 이전 대기 요청 (없으면 null) → '이전 대기 중' 카드
     */
    public record Trip(Long tripId, String title, String status, int participantCount, PendingTransfer pendingTransfer) {
    }

    /** '이전 대기 중' 카드의 요청 ([요청 취소] = 소유권 이전 요청 취소 API에 requestId) */
    public record PendingTransfer(Long requestId, String toNickname, LocalDateTime expiresAt) {
    }
}
