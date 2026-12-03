package com.planmate.notification.service;

import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripStatusReader;
import com.planmate.common.security.TripStatusReader.TripStatus;
import com.planmate.notification.dto.NotificationReadResponse;
import com.planmate.notification.dto.NotificationResponse;
import com.planmate.notification.entity.Notification.Type;
import com.planmate.notification.service.NotificationService.NotificationItem;
import com.planmate.notification.service.NotificationService.ReadTarget;
import com.planmate.participant.service.ParticipantService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 알림 문구 만들기·눌렀을 때 이동 판정 (SUP-03-01·03). 읽기 쪽 전용.
 * - 본문 사본을 저장하지 않으므로 보여 줄 때 종류별 문구를 만든다 (SUP-03-02).
 * - 2-1은 일반 문구만. 여행 제목·댓글 미리보기·"(n곳)"은 2-2에서 붙인다(대상 접근 권한을 확인한 뒤에만).
 * - NotificationService는 이 클래스를 부르지 않는다(이 클래스가 다른 파트 서비스를 쓰므로 순환을 막으려고).
 */
@Component
@RequiredArgsConstructor
public class NotificationMessageMaker {

    // SUP-03-03 일반 문구 (12/2 사용자 확정)
    static final String SCHEDULE_CHANGED_MESSAGE = "참여하던 여행의 일정이 바뀌었어요.";
    static final String TRIP_DELETED_MESSAGE = "참여하던 여행이 삭제됐어요.";
    static final String POST_COMMENT_MESSAGE = "내 게시물에 새 댓글이 달렸어요.";

    private final ParticipantService participantService; // 지금 그 여행 참여 중인지 (A)
    private final TripStatusReader tripStatusReader; // 여행 ACTIVE·TRASHED (B 구현)

    /**
     * SUP-03-01 알림함 줄 → 화면 응답. 2-1은 종류별 일반 문구.
     * memberId는 2-2에서 대상 접근 권한을 확인할 때 쓴다.
     */
    public List<NotificationResponse> toResponses(Long memberId, List<NotificationItem> items) {
        return items.stream()
                .map(item -> new NotificationResponse(item.notificationId(), item.type().name(), message(item.type()),
                        item.read(), item.createdAt()))
                .toList();
    }

    /**
     * SUP-03-01 알림을 누른 뒤 이동할 곳 (읽음은 NotificationService.read가 먼저 처리).
     * - 일정 변경: 지금 그 여행에 참여 중이고 여행이 ACTIVE면 여행 화면, 아니면 "이미 삭제되었거나 볼 수 없는 내용이에요."
     *   (참여 종료자·휴지통·없는 여행은 여행 접근 차단, SUP-03-03)
     * - 여행 삭제: 읽음만
     * - 새 댓글: TODO(2-2) D findCommentNotices로 게시물 이동·"삭제된 글이에요" 판정. 지금은 읽음만
     */
    public NotificationReadResponse resolve(Long memberId, ReadTarget target) {
        if (target.type() == Type.SCHEDULE_CHANGED) {
            return canOpenTrip(memberId, target.tripId())
                    ? NotificationReadResponse.moveToTrip(target.tripId())
                    : NotificationReadResponse.notice(ErrorCode.RESOURCE_NOT_ACCESSIBLE.getMessage());
        }
        return NotificationReadResponse.none();
    }

    private boolean canOpenTrip(Long memberId, Long tripId) {
        if (tripId == null || participantService.findRole(tripId, memberId).isEmpty()) {
            return false;
        }
        return tripStatusReader.findStatus(tripId).filter(status -> status == TripStatus.ACTIVE).isPresent();
    }

    private static String message(Type type) {
        return switch (type) {
            case SCHEDULE_CHANGED -> SCHEDULE_CHANGED_MESSAGE;
            case TRIP_DELETED -> TRIP_DELETED_MESSAGE;
            case POST_COMMENT -> POST_COMMENT_MESSAGE;
        };
    }
}
