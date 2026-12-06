package com.planmate.notification.dto;

/**
 * 알림을 눌렀을 때 이동할 곳·안내 (SUP-03-01). 읽음은 이동 가능 여부와 상관없이 이미 처리돼 있다.
 *
 * @param moveTo 이동할 화면 종류: "TRIP"(여행 화면) / "POST"(공개 게시물) / "INQUIRY"(내 문의 상세)
 *               / "COMMUNITY"(커뮤니티 목록) / null(이동 없음)
 * @param moveId 이동할 대상 ID (TRIP이면 여행 ID, POST면 게시물 ID, INQUIRY면 문의 ID).
 *               moveTo가 COMMUNITY·null이면 null
 * @param notice 이동하지 못할 때 보여 줄 안내 문구. 없으면 null
 */
public record NotificationReadResponse(String moveTo, Long moveId, String notice) {

    /** 여행 화면으로 이동 */
    public static NotificationReadResponse moveToTrip(Long tripId) {
        return new NotificationReadResponse("TRIP", tripId, null);
    }

    /** 공개 게시물로 이동 (PUB-08-05 새 댓글) */
    public static NotificationReadResponse moveToPost(Long postId) {
        return new NotificationReadResponse("POST", postId, null);
    }

    /** 내 문의 상세로 이동 (ADM-06-02 문의 답변) */
    public static NotificationReadResponse moveToInquiry(Long inquiryId) {
        return new NotificationReadResponse("INQUIRY", inquiryId, null);
    }

    /** 커뮤니티 목록으로 이동 (ADM-01-02·03 이용 제한·해제, 사유·기간은 커뮤니티 맨 위 안내 띠에서 확인) */
    public static NotificationReadResponse moveToCommunity() {
        return new NotificationReadResponse("COMMUNITY", null, null);
    }

    /** 이동하지 않고 안내만 */
    public static NotificationReadResponse notice(String notice) {
        return new NotificationReadResponse(null, null, notice);
    }

    /** 읽음만 (이동·안내 없음) */
    public static NotificationReadResponse none() {
        return new NotificationReadResponse(null, null, null);
    }
}
