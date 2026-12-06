package com.planmate.notification.service;

import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripStatusReader;
import com.planmate.common.security.TripStatusReader.TripStatus;
import com.planmate.community.dto.CommentNotice;
import com.planmate.community.service.PostCommentService;
import com.planmate.cs.service.InquiryService;
import com.planmate.notification.dto.NotificationReadResponse;
import com.planmate.notification.dto.NotificationResponse;
import com.planmate.notification.entity.Notification.Type;
import com.planmate.notification.service.NotificationService.NotificationItem;
import com.planmate.notification.service.NotificationService.ReadTarget;
import com.planmate.participant.service.ParticipantService;
import com.planmate.trip.service.TripService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 알림 문구 만들기·눌렀을 때 이동 판정 (SUP-03-01·03). 읽기 쪽 전용.
 * - 본문 사본을 저장하지 않으므로 보여 줄 때 종류별 문구를 만든다 (SUP-03-02).
 * - 여행 제목·댓글 미리보기는 대상에 접근할 수 있을 때만 붙이고, 아니면 일반 문구를 쓴다 (SUP-03-01 "권한 상실이면 일반 문구").
 * - 목록 한 번에 B 여행 제목(findTitles)·D 댓글 정보(findCommentNotices)를 각각 최대 1번만 부른다.
 *   다른 파트 함수의 예외는 잡지 않고 그대로 올린다(목록 실패 처리는 화면 몫).
 * - NotificationService는 이 클래스를 부르지 않는다(이 클래스가 다른 파트 서비스를 쓰므로 순환을 막으려고).
 */
@Component
@RequiredArgsConstructor
public class NotificationMessageMaker {

    // SUP-03-03 일반 문구 (12/2 사용자 확정). 대상을 볼 수 없거나 정보가 없을 때
    static final String SCHEDULE_CHANGED_MESSAGE = "참여하던 여행의 일정이 바뀌었어요.";
    static final String TRIP_DELETED_MESSAGE = "참여하던 여행이 삭제됐어요.";
    static final String POST_COMMENT_MESSAGE = "내 게시물에 새 댓글이 달렸어요.";
    // ADM-06-02 문의 답변 (SUP-03-02, 답변 본문·문의 제목은 붙이지 않음)
    static final String INQUIRY_ANSWERED_MESSAGE = "1:1 문의에 답변이 등록됐어요.";
    // COL-02-02 참여 알림 (12/4 사용자 확정): 제목을 볼 수 있으면 제목 문구, 아니면 일반 문구
    static final String TRIP_JOINED_MESSAGE = "참여하던 여행에 새 참여자가 들어왔어요.";
    private static final String TRIP_JOINED_TITLE_FORMAT = "'%s'에 새 참여자가 들어왔어요.";
    // COL-03-02 역할 변경 (기능정의서 문구 그대로)
    static final String ROLE_CHANGED_MESSAGE = "여행의 참여 권한이 변경됐어요.";
    // COL-04-02 내보내기 (12/5 사용자 확정, 정의서는 "비공개 제목·메모를 새로 노출하지 않는 일반 안내") — 제목 넣지 않음
    static final String TRIP_KICKED_MESSAGE = "참여하던 여행에서 내보내졌어요.";
    // ADM-01-02·03 이용 제한·해제 (12/6 사용자 확정, 정의서 SUP-03-03 목록에는 아직 없음) — 사유·기간은 안내 띠에서
    static final String COMMUNITY_RESTRICTED_MESSAGE = "커뮤니티 이용이 제한됐어요. 커뮤니티에서 사유와 기간을 확인해 주세요.";
    static final String RESTRICTION_REVOKED_MESSAGE = "커뮤니티 이용 제한이 해제됐어요.";

    // COL-06-01 일정 변경 (12/2 사용자 확정, 기능정의서는 "문구 미정"). 묶인 행이 2개 이상이면 " (n곳)"
    private static final String SCHEDULE_CHANGED_TITLE_FORMAT = "'%s' 일정이 바뀌었어요.";
    private static final String SCHEDULE_CHANGED_COUNT_FORMAT = " (%d곳)";
    // TRP-05-01 여행 삭제 알림 문구·누르면 안내 (복원 TRP-05-03이 있어 뒷문장까지)
    private static final String TRIP_DELETED_TITLE_FORMAT =
            "'%s' 여행이 삭제됐어요. 소유자가 복원해도 다시 초대받아야 참여할 수 있어요.";
    static final String TRIP_DELETED_NOTICE = "소유자가 삭제한 여행이에요.";
    // PUB-08-05 새 댓글: 미리보기(앞 30자, 넘으면 "...") / 미리보기를 보여 줄 수 없으면 제목만(마침표 없음, 정의서 그대로)
    private static final String POST_COMMENT_PREVIEW_FORMAT = "'%s'에 새 댓글: %s";
    private static final String POST_COMMENT_TRUNCATED_SUFFIX = "...";
    private static final String POST_COMMENT_TITLE_ONLY_FORMAT = "'%s'에 새 댓글이 달렸어요";
    // SUP-03-01 알림이 가리키는 댓글이 지워졌을 때 누르면 안내
    static final String POST_DELETED_NOTICE = "삭제된 글이에요";

    private final ParticipantService participantService; // 지금 그 여행 참여 중인지 (A)
    private final TripStatusReader tripStatusReader; // 여행 ACTIVE·TRASHED (B 구현)
    private final TripService tripService; // 여행 제목 (B findTitles)
    private final PostCommentService postCommentService; // 새 댓글 게시물·공개용 제목·미리보기 (D findCommentNotices)
    private final InquiryService inquiryService; // 문의한 회원 (D findRequesterId, 누를 때만)

    /**
     * SUP-03-01 알림함 줄 → 화면 응답.
     * - 일정 변경: 지금 참여 중이고 여행이 ACTIVE이며 제목이 있으면 제목 문구(+ 묶인 행이 2개 이상이면 "(n곳)"), 아니면 일반 문구
     * - 여행 삭제: 제목이 있으면 TRP-05-01 문구(참여가 끝난 사람에게 가는 알림이라 참여 여부는 보지 않음), 없으면 일반 문구
     * - 새 댓글: 지워진 댓글·볼 수 없는 게시물이면 일반 문구, 미리보기를 못 보여 주면 제목만, 다 있으면 제목 + 미리보기
     * - 문의 답변: 항상 "1:1 문의에 답변이 등록됐어요." (다른 파트를 부르지 않음)
     * - 참여: 지금 참여 중이고 여행이 ACTIVE이며 제목이 있으면 "'{제목}'에 새 참여자가 들어왔어요.", 아니면 일반 문구
     * - 역할 변경: 항상 "여행의 참여 권한이 변경됐어요." / 내보내기: 항상 "참여하던 여행에서 내보내졌어요." (제목 없음)
     * - 이용 제한: 항상 "커뮤니티 이용이 제한됐어요. 커뮤니티에서 사유와 기간을 확인해 주세요."
     * - 이용 제한 해제: 항상 "커뮤니티 이용 제한이 해제됐어요."
     */
    public List<NotificationResponse> toResponses(Long memberId, List<NotificationItem> items) {
        Map<Long, Boolean> openable = new HashMap<>(); // 같은 여행은 참여·상태를 한 번만 확인
        Set<Long> titleTripIds = new LinkedHashSet<>();
        Set<Long> commentIds = new LinkedHashSet<>();
        for (NotificationItem item : items) {
            switch (item.type()) {
                case SCHEDULE_CHANGED, TRIP_JOINED -> {
                    if (item.tripId() != null
                            && openable.computeIfAbsent(item.tripId(), tripId -> canOpenTrip(memberId, tripId))) {
                        titleTripIds.add(item.tripId());
                    }
                }
                case TRIP_DELETED -> {
                    if (item.tripId() != null) {
                        titleTripIds.add(item.tripId());
                    }
                }
                case POST_COMMENT -> {
                    if (item.targetId() != null) {
                        commentIds.add(item.targetId());
                    }
                }
                case INQUIRY_ANSWERED, ROLE_CHANGED, TRIP_KICKED, COMMUNITY_RESTRICTED, RESTRICTION_REVOKED -> {
                    // 고정 문구라 읽을 것이 없다
                }
            }
        }
        Map<Long, String> titles = titleTripIds.isEmpty() ? Map.of() : tripService.findTitles(titleTripIds);
        Map<Long, CommentNotice> notices = commentIds.isEmpty()
                ? Map.of() : postCommentService.findCommentNotices(commentIds);

        return items.stream()
                .map(item -> new NotificationResponse(item.notificationId(), item.type().name(),
                        message(item, openable, titles, notices), item.read(), item.createdAt()))
                .toList();
    }

    /**
     * SUP-03-01 알림을 누른 뒤 이동할 곳 (읽음은 NotificationService.read가 먼저 처리).
     * - 일정 변경: 지금 그 여행에 참여 중이고 여행이 ACTIVE면 여행 화면, 아니면 "이미 삭제되었거나 볼 수 없는 내용이에요."
     *   (참여 종료자·휴지통·없는 여행은 여행 접근 차단, SUP-03-03)
     * - 여행 삭제: 이동 없이 "소유자가 삭제한 여행이에요." (TRP-05-01)
     * - 새 댓글: 지워진 댓글이면 "삭제된 글이에요", 게시물을 지금 볼 수 없으면 "이미 삭제되었거나 볼 수 없는 내용이에요.",
     *   그 밖(미리보기를 못 보여 주는 경우 포함)은 게시물로 이동 (PUB-08-05)
     * - 문의 답변: 문의가 있고 문의한 회원이 알림 받는 사람이면 내 문의 상세,
     *   아니면(문의 삭제·남의 문의·탈퇴로 비었음) "이미 삭제되었거나 볼 수 없는 내용이에요." (ADM-06-02)
     * - 참여: 지금 참여 중이고 여행이 ACTIVE면 여행 화면, 아니면 "이미 삭제되었거나 볼 수 없는 내용이에요." (COL-02-02)
     * - 역할 변경: 참여와 같음 (COL-03-02)
     * - 내보내기: 이동 없이 "이미 삭제되었거나 볼 수 없는 내용이에요." (COL-04-02)
     * - 이용 제한·해제: 커뮤니티 목록으로 이동 (ADM-01-02·03, 제한 중이면 맨 위 안내 띠에 사유·기간)
     */
    public NotificationReadResponse resolve(Long memberId, ReadTarget target) {
        return switch (target.type()) {
            case SCHEDULE_CHANGED, TRIP_JOINED, ROLE_CHANGED -> canOpenTrip(memberId, target.tripId())
                    ? NotificationReadResponse.moveToTrip(target.tripId())
                    : NotificationReadResponse.notice(ErrorCode.RESOURCE_NOT_ACCESSIBLE.getMessage());
            case TRIP_KICKED -> NotificationReadResponse.notice(ErrorCode.RESOURCE_NOT_ACCESSIBLE.getMessage());
            case TRIP_DELETED -> NotificationReadResponse.notice(TRIP_DELETED_NOTICE);
            case POST_COMMENT -> resolvePostComment(target.targetId());
            case INQUIRY_ANSWERED -> resolveInquiry(memberId, target.targetId());
            case COMMUNITY_RESTRICTED, RESTRICTION_REVOKED -> NotificationReadResponse.moveToCommunity();
        };
    }

    private NotificationReadResponse resolveInquiry(Long memberId, Long inquiryId) {
        boolean mine = inquiryId != null && inquiryService.findRequesterId(inquiryId)
                .filter(requesterId -> requesterId.equals(memberId))
                .isPresent();
        return mine
                ? NotificationReadResponse.moveToInquiry(inquiryId)
                : NotificationReadResponse.notice(ErrorCode.RESOURCE_NOT_ACCESSIBLE.getMessage());
    }

    private NotificationReadResponse resolvePostComment(Long commentId) {
        CommentNotice notice = commentId == null ? null
                : postCommentService.findCommentNotices(List.of(commentId)).get(commentId);
        if (notice == null) {
            return NotificationReadResponse.notice(POST_DELETED_NOTICE);
        }
        if (notice.publicTitle() == null) {
            return NotificationReadResponse.notice(ErrorCode.RESOURCE_NOT_ACCESSIBLE.getMessage());
        }
        return NotificationReadResponse.moveToPost(notice.postId());
    }

    // 지금 참여 중 + 여행 ACTIVE (SUP-03-03 참여 종료자는 여행 접근 차단)
    private boolean canOpenTrip(Long memberId, Long tripId) {
        if (tripId == null || participantService.findRole(tripId, memberId).isEmpty()) {
            return false;
        }
        return tripStatusReader.findStatus(tripId).filter(status -> status == TripStatus.ACTIVE).isPresent();
    }

    private static String message(NotificationItem item, Map<Long, Boolean> openable, Map<Long, String> titles,
                                  Map<Long, CommentNotice> notices) {
        return switch (item.type()) {
            case SCHEDULE_CHANGED -> scheduleChangedMessage(item, openable, titles);
            case TRIP_DELETED -> {
                String title = item.tripId() == null ? null : titles.get(item.tripId());
                yield title == null ? TRIP_DELETED_MESSAGE : TRIP_DELETED_TITLE_FORMAT.formatted(title);
            }
            case POST_COMMENT -> postCommentMessage(item.targetId() == null ? null : notices.get(item.targetId()));
            case INQUIRY_ANSWERED -> INQUIRY_ANSWERED_MESSAGE;
            case TRIP_JOINED -> tripJoinedMessage(item, openable, titles);
            case ROLE_CHANGED -> ROLE_CHANGED_MESSAGE;
            case TRIP_KICKED -> TRIP_KICKED_MESSAGE;
            case COMMUNITY_RESTRICTED -> COMMUNITY_RESTRICTED_MESSAGE;
            case RESTRICTION_REVOKED -> RESTRICTION_REVOKED_MESSAGE;
        };
    }

    private static String tripJoinedMessage(NotificationItem item, Map<Long, Boolean> openable,
                                            Map<Long, String> titles) {
        String title = item.tripId() != null && Objects.equals(openable.get(item.tripId()), Boolean.TRUE)
                ? titles.get(item.tripId()) : null;
        return title == null ? TRIP_JOINED_MESSAGE : TRIP_JOINED_TITLE_FORMAT.formatted(title);
    }

    private static String scheduleChangedMessage(NotificationItem item, Map<Long, Boolean> openable,
                                                 Map<Long, String> titles) {
        if (item.tripId() == null || !Objects.equals(openable.get(item.tripId()), Boolean.TRUE)) {
            return SCHEDULE_CHANGED_MESSAGE;
        }
        String title = titles.get(item.tripId());
        if (title == null) {
            return SCHEDULE_CHANGED_MESSAGE;
        }
        String message = SCHEDULE_CHANGED_TITLE_FORMAT.formatted(title);
        return item.count() >= 2 ? message + SCHEDULE_CHANGED_COUNT_FORMAT.formatted(item.count()) : message;
    }

    private static String postCommentMessage(CommentNotice notice) {
        if (notice == null || notice.publicTitle() == null) {
            return POST_COMMENT_MESSAGE; // 지워진 댓글·지금 볼 수 없는 게시물
        }
        if (notice.preview() == null) {
            return POST_COMMENT_TITLE_ONLY_FORMAT.formatted(notice.publicTitle()); // 탈퇴 처리 중 작성자의 댓글
        }
        String message = POST_COMMENT_PREVIEW_FORMAT.formatted(notice.publicTitle(), notice.preview());
        return notice.truncated() ? message + POST_COMMENT_TRUNCATED_SUFFIX : message;
    }
}
