package com.planmate.notification.entity;

import com.planmate.common.util.DateTimeUtil;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.type.YesNoConverter;

import java.time.LocalDateTime;

/**
 * NOTIFICATION (알림). schema.sql 그대로 전체 칼럼 (SUP-03-02).
 * 같은 받는 회원 + 종류 + 대상 종류 + 대상 ID는 1행(UQ_NOTIFICATION_01): 다시 생기면 새 행 대신 renew().
 * 본문 사본은 저장하지 않는다(문구는 보여 줄 때 만든다, SUP-03-03).
 * 회원·여행과 @ManyToOne으로 묶지 않고 ID 값만 들고 있는다 (AGENTS §6).
 * 회원이 삭제되면 DB가 함께 지우고(FK_NOTIFICATION_01), 여행이 삭제되면 TRIP_ID만 비운다(FK_NOTIFICATION_02).
 */
@Entity
@Table(name = "NOTIFICATION")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Notification {

    /** SUP-03-02 보관 기간: 만든 시각 기준 30일. 안 읽은 수 세기와 하루 1번 삭제가 같이 쓴다 */
    public static final int RETENTION_DAYS = 30;

    /**
     * 알림 종류 (SUP-03-03 A-P24).
     * 1단계는 부르는 곳이 있는 3종류만 둔다. 참여·역할 변경·내보내기·이용 제한·해제·신고 결과·관리자 조치·문의 답변은
     * 그 기능을 만들 때 추가한다.
     */
    public enum Type {
        /** COL-06-01 일정 변경(방문 항목·후보·메모) */
        SCHEDULE_CHANGED,
        /** TRP-05-01 여행 삭제(휴지통 이동) */
        TRIP_DELETED,
        /** PUB-08-05 공개 게시물에 새 댓글 */
        POST_COMMENT,
        /** ADM-06-02 1:1 문의 최초 답변 (수정 답변은 다시 안 보냄) */
        INQUIRY_ANSWERED,
        /** COL-02-02 새 참여자가 초대 링크로 참여 (받는 사람: 소유자) */
        TRIP_JOINED,
        /** COL-03-02 여행 역할 변경 (받는 사람: 대상 본인) */
        ROLE_CHANGED,
        /** COL-04-02 여행에서 내보내짐 (받는 사람: 대상 본인) */
        TRIP_KICKED,
        /** ADM-01-02 커뮤니티 이용 제한 (받는 사람: 대상 본인) */
        COMMUNITY_RESTRICTED,
        /** ADM-01-03 이용 제한 관리자 해제 (받는 사람: 대상 본인, 기간 만료는 알림 없음) */
        RESTRICTION_REVOKED,
        /** ADM-02-03 신고 처리 결과 (받는 사람: 신고자) */
        REPORT_RESULT,
        /** ADM-02-03 게시물 관리자 비공개 (받는 사람: 게시물 작성자) */
        POST_ADMIN_HIDDEN,
        /** ADM-02-04 게시물 관리자 비공개 해제 (받는 사람: 게시물 작성자) */
        POST_ADMIN_UNHIDDEN,
        /** ADM-02-03 댓글 관리자 삭제 (받는 사람: 댓글 작성자) */
        COMMENT_ADMIN_DELETED
    }

    /**
     * 대상 종류 (SUP-03-03). 일정 변경 알림은 VISIT / CANDIDATE (COL-06-01), 문의 답변은 INQUIRY (ADM-06-02),
     * 이용 제한·해제는 RESTRICTION (ADM-01-02·03, 대상 ID = 제한 ID),
     * 신고 결과는 REPORT(신고 ID), 게시물 관리자 비공개·해제는 POST(게시물 ID), 댓글 관리자 삭제는 COMMENT(지워진 댓글 ID) (ADM-02)
     */
    public enum TargetType { VISIT, CANDIDATE, TRIP, COMMENT, INQUIRY, RESTRICTION, REPORT, POST }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_NOTIFICATION_GENERATOR")
    @SequenceGenerator(name = "SEQ_NOTIFICATION_GENERATOR", sequenceName = "SEQ_NOTIFICATION", allocationSize = 1)
    @Column(name = "NOTIFICATION_ID")
    private Long notificationId;

    // 받는 회원
    @Column(name = "RECEIVER_ID", nullable = false, updatable = false)
    private Long receiverId;

    @Enumerated(EnumType.STRING)
    @Column(name = "TYPE", nullable = false, length = 40, updatable = false)
    private Type type;

    @Enumerated(EnumType.STRING)
    @Column(name = "TARGET_TYPE", length = 20, updatable = false)
    private TargetType targetType;

    @Column(name = "TARGET_ID", updatable = false)
    private Long targetId;

    // 여행 알림이면 여행 ID (댓글 알림 등은 null). 여행이 영구 삭제되면 DB가 비운다
    @Column(name = "TRIP_ID")
    private Long tripId;

    // 읽음 여부. 같은 알림이 다시 생기면 N으로 (SUP-03-02)
    @Convert(converter = YesNoConverter.class)
    @Column(name = "IS_READ", nullable = false, length = 1)
    private Boolean isRead;

    // 만든 시각. 같은 알림이 다시 생기면 지금 시각으로 (맨 위에 보임, SUP-03-02)
    @Column(name = "CREATED_AT", nullable = false)
    private LocalDateTime createdAt;

    /** SUP-03-02 새 알림: 안 읽음, 지금 시각 */
    public static Notification create(Long receiverId, Type type, TargetType targetType, Long targetId, Long tripId) {
        Notification notification = new Notification();
        notification.receiverId = receiverId;
        notification.type = type;
        notification.targetType = targetType;
        notification.targetId = targetId;
        notification.tripId = tripId;
        notification.isRead = false;
        notification.createdAt = DateTimeUtil.now();
        return notification;
    }

    /** SUP-03-02 같은 사람·종류·대상의 알림이 다시 생김: 새 행 대신 안 읽음으로, 만든 시각을 지금으로 */
    public void renew() {
        this.isRead = false;
        this.createdAt = DateTimeUtil.now();
    }
}
