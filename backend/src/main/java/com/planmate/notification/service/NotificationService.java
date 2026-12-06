package com.planmate.notification.service;

import com.planmate.collab.service.SyncService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.notification.entity.Notification;
import com.planmate.notification.entity.Notification.TargetType;
import com.planmate.notification.entity.Notification.Type;
import com.planmate.notification.repository.NotificationRepository;
import com.planmate.participant.dto.ParticipantResponse;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.repository.TripMemberRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 알림 저장·받을 사람 판정 (SUP-03-02·03), 알림함 목록·안 읽은 수·읽음 (SUP-03-01).
 * - 다른 파트는 NOTIFICATION을 직접 쓰지 않고 이 서비스를 부른다 (AGENTS §6).
 * - 문구·이동 판정은 NotificationMessageMaker가 한다. 이 서비스는 그 클래스를 부르지 않는다
 *   (MessageMaker가 ParticipantService 등 다른 서비스를 쓰므로, 나중에 그쪽이 이 서비스를 불러도 순환이 생기지 않게).
 * - 본문 사본은 저장하지 않는다 (문구는 2단계 NotificationMessageMaker가 보여 줄 때 만든다).
 * - 받는 사람은 부를 때(부른 쪽 트랜잭션 안) 정하고, 저장은 부른 쪽 트랜잭션이 커밋된 뒤 새 트랜잭션에서 한다.
 *   업무가 롤백되면 알림도 없다.
 * - 알림 저장이 실패해도 원래 업무는 성공으로 둔다. 재시도 없이 운영 로그에만 남긴다 (A-P23, 11/23).
 *   단, 같은 알림이 동시에 생겨 유일 조건(UQ_NOTIFICATION_01)에 걸리면 1번만 다시 해서 기존 행을 갱신한다.
 * - 탈퇴 처리 중(WITHDRAWN) 회원에게는 보내지 않는다.
 * ParticipantService는 쓰지 않는다: 참여 알림(COL-02-02) 때 ParticipantService가 이 서비스를 부르면 순환 의존이 생긴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final TripMemberRepository tripMemberRepository;
    private final MemberRepository memberRepository;
    private final SyncService syncService; // 안 읽은 수 배지 전송 (B, SUP-03-01)
    private final PlatformTransactionManager transactionManager; // 커밋 뒤 저장은 새 트랜잭션

    /** SUP-03-01 알림함 한 페이지 줄 수 */
    public static final int PAGE_SIZE = 20;

    // 만든 시각 최신, 같으면 ID 큰 것 먼저 (SUP-03-01 목록 순서·묶음 대표)
    private static final Comparator<Notification> LATEST_FIRST = Comparator
            .comparing(Notification::getCreatedAt, Comparator.reverseOrder())
            .thenComparing(Notification::getNotificationId, Comparator.reverseOrder());

    /** COL-06-01 바뀐 항목 점: 안 읽은 일정 변경 알림의 대상 */
    public record UnreadTarget(TargetType targetType, Long targetId) {
    }

    /**
     * SUP-03-01 알림함 한 줄 (groupLines가 묶은 결과).
     * notificationId는 대표 행 ID(누르면 이 ID로 읽음), createdAt은 대표 시각, count는 묶인 행 수(2-2 문구용).
     */
    public record NotificationItem(Long notificationId, Type type, TargetType targetType, Long targetId, Long tripId,
                                   boolean read, LocalDateTime createdAt, int count) {
    }

    /** SUP-03-01 누른 알림의 대상 (이동 판정은 NotificationMessageMaker.resolve) */
    public record ReadTarget(Type type, TargetType targetType, Long targetId, Long tripId) {
    }

    // 저장할 알림 한 건 (받는 사람마다·대상마다)
    private record Draft(Long receiverId, Type type, TargetType targetType, Long targetId, Long tripId) {
    }

    // 알림함 줄을 나누는 값: 일정 변경은 (종류, 여행 ID, 읽음 여부), 다른 종류는 (종류, 알림 ID)
    private record LineKey(Type type, Long tripId, Boolean read, Long notificationId) {
    }

    // ===== 다른 파트가 부르는 것 =====

    /**
     * COL-06-01 일정 변경 알림. B가 일정 저장(ScheduleSaveService)·후보 변경(CandidateService) 트랜잭션 안에서 부른다.
     * - targetType은 VISIT·CANDIDATE만. 메모 변경은 그 메모의 방문 항목 ID를 VISIT으로 넘긴다.
     * - 받는 사람: 그 여행의 활성 참여자 중 바꾼 사람(changedBy)만 뺀다. changedBy가 null이면 아무도 빼지 않는다.
     *   참여가 끝난 사람은 참여자 목록에 없으므로 받지 않는다 (SUP-03-03 A-P24).
     * - tripId가 null이거나 대상이 비면 아무것도 하지 않는다. null 대상은 빼고 중복은 하나로.
     *
     * @throws IllegalArgumentException targetType이 VISIT·CANDIDATE가 아님 (부르는 코드 실수)
     */
    public void notifyScheduleChanged(Long tripId, Long changedBy, TargetType targetType, Collection<Long> targetIds) {
        if (targetType != TargetType.VISIT && targetType != TargetType.CANDIDATE) {
            throw new IllegalArgumentException("일정 변경 알림 대상 종류는 VISIT·CANDIDATE만 됩니다: " + targetType);
        }
        if (tripId == null || targetIds == null) {
            return;
        }
        try {
            List<Long> ids = targetIds.stream().filter(Objects::nonNull).distinct().toList();
            if (ids.isEmpty()) {
                return;
            }
            List<Draft> drafts = new ArrayList<>();
            for (ParticipantResponse participant : activeParticipants(tripId)) {
                if (Objects.equals(participant.memberId(), changedBy)) {
                    continue;
                }
                ids.forEach(id -> drafts.add(
                        new Draft(participant.memberId(), Type.SCHEDULE_CHANGED, targetType, id, tripId)));
            }
            saveAfterCommit(Type.SCHEDULE_CHANGED, drafts);
        } catch (RuntimeException e) {
            logFailure(Type.SCHEDULE_CHANGED, 0, e);
        }
    }

    /**
     * TRP-05-01 여행 삭제 알림. B가 휴지통 이동(TrashService.moveToTrash) 트랜잭션 안에서 부른다.
     * 받는 사람: 그때의 활성 참여자 중 소유자(OWNER 역할 또는 ownerId)만 뺀다. 대상은 TRIP·tripId.
     * tripId가 null이면 아무것도 하지 않는다.
     */
    public void notifyTripDeleted(Long tripId, Long ownerId) {
        if (tripId == null) {
            return;
        }
        try {
            List<Draft> drafts = activeParticipants(tripId).stream()
                    .filter(p -> p.role() != TripMember.Role.OWNER && !Objects.equals(p.memberId(), ownerId))
                    .map(p -> new Draft(p.memberId(), Type.TRIP_DELETED, TargetType.TRIP, tripId, tripId))
                    .toList();
            saveAfterCommit(Type.TRIP_DELETED, drafts);
        } catch (RuntimeException e) {
            logFailure(Type.TRIP_DELETED, 0, e);
        }
    }

    /**
     * PUB-08-05 공개 게시물 새 댓글 알림. D가 댓글 저장(PostCommentService.write) 트랜잭션 안에서 부른다.
     * 받는 사람: 게시물 작성자 한 명. 대상은 COMMENT·commentId, 여행 ID 없음.
     * 작성자·댓글 ID가 null이거나, 본인 댓글이거나, 작성자가 없거나 탈퇴 처리 중이면 보내지 않는다.
     */
    public void notifyPostComment(Long postAuthorId, Long writerId, Long commentId) {
        if (postAuthorId == null || commentId == null || postAuthorId.equals(writerId)) {
            return;
        }
        try {
            boolean active = memberRepository.findById(postAuthorId).map(Member::isActive).orElse(false);
            if (!active) {
                return;
            }
            saveAfterCommit(Type.POST_COMMENT,
                    List.of(new Draft(postAuthorId, Type.POST_COMMENT, TargetType.COMMENT, commentId, null)));
        } catch (RuntimeException e) {
            logFailure(Type.POST_COMMENT, 1, e);
        }
    }

    /**
     * COL-02-02 참여 알림 (SUP-03-03 A-P24 "참여: 소유자"). A InviteService가 참여 등록 트랜잭션 안에서 부른다.
     * 받는 사람: 그 여행 소유자 한 명(참여한 본인이면 보내지 않음). 대상은 TRIP·tripId.
     * 같은 여행에 여러 명이 참여해도 소유자의 같은 알림 한 줄을 안 읽음·지금 시각으로 갱신한다(UQ_NOTIFICATION_01).
     * 값이 null이거나, 소유자가 없거나 탈퇴 처리 중이면 보내지 않는다.
     */
    public void notifyTripJoined(Long tripId, Long ownerId, Long joinedMemberId) {
        if (tripId == null || ownerId == null || ownerId.equals(joinedMemberId)) {
            return;
        }
        try {
            boolean active = memberRepository.findById(ownerId).map(Member::isActive).orElse(false);
            if (!active) {
                return;
            }
            saveAfterCommit(Type.TRIP_JOINED,
                    List.of(new Draft(ownerId, Type.TRIP_JOINED, TargetType.TRIP, tripId, tripId)));
        } catch (RuntimeException e) {
            logFailure(Type.TRIP_JOINED, 1, e);
        }
    }

    /**
     * COL-03-02 역할 변경 알림 (A-P24 역할 → 대상). A ParticipantService.changeRole 트랜잭션 안에서 부른다.
     * 받는 사람: 역할이 바뀐 회원 한 명. 대상은 TRIP·tripId. 여러 번 바꿔도 같은 한 줄을 안 읽음·지금 시각으로 갱신한다.
     */
    public void notifyRoleChanged(Long tripId, Long targetMemberId) {
        notifyTripMember(Type.ROLE_CHANGED, tripId, targetMemberId);
    }

    /**
     * COL-04-02 내보내기 알림 (A-P24 퇴장 → 대상). A ParticipantLeaveService.kick 트랜잭션 안에서 부른다.
     * 받는 사람: 내보내진 회원 한 명. 대상은 TRIP·tripId. 문구에 여행 제목을 넣지 않는다(비공개 제목을 새로 보여 주지 않음).
     */
    public void notifyKicked(Long tripId, Long targetMemberId) {
        notifyTripMember(Type.TRIP_KICKED, tripId, targetMemberId);
    }

    // 여행 대상 알림 한 명 (값이 null이거나 받는 회원이 없거나 탈퇴 처리 중이면 보내지 않음)
    private void notifyTripMember(Type type, Long tripId, Long receiverId) {
        if (tripId == null || receiverId == null) {
            return;
        }
        try {
            boolean active = memberRepository.findById(receiverId).map(Member::isActive).orElse(false);
            if (!active) {
                return;
            }
            saveAfterCommit(type, List.of(new Draft(receiverId, type, TargetType.TRIP, tripId, tripId)));
        } catch (RuntimeException e) {
            logFailure(type, 1, e);
        }
    }

    /**
     * ADM-06-02 1:1 문의 최초 답변 알림 (SUP-03-02·03). D가 답변 저장(InquiryService.answer) 트랜잭션 안에서,
     * 처음 등록할 때만 부른다(수정 답변은 부르지 않음).
     * 받는 사람: 문의한 회원 한 명. 대상은 INQUIRY·inquiryId, 여행 ID 없음. 답변 본문·제목은 저장하지 않는다.
     * 받는 사람·문의 ID가 null이거나, 회원이 없거나 탈퇴 처리 중이면 보내지 않는다.
     */
    public void notifyInquiryAnswered(Long receiverId, Long inquiryId) {
        if (receiverId == null || inquiryId == null) {
            return;
        }
        try {
            boolean active = memberRepository.findById(receiverId).map(Member::isActive).orElse(false);
            if (!active) {
                return;
            }
            saveAfterCommit(Type.INQUIRY_ANSWERED,
                    List.of(new Draft(receiverId, Type.INQUIRY_ANSWERED, TargetType.INQUIRY, inquiryId, null)));
        } catch (RuntimeException e) {
            logFailure(Type.INQUIRY_ANSWERED, 1, e);
        }
    }

    /**
     * ADM-01-02 커뮤니티 이용 제한 알림 (A-P24 제한 → 본인). A MemberRestrictionService.restrict 트랜잭션 안에서 부른다.
     * 받는 사람: 제한된 회원 한 명. 대상은 RESTRICTION·제한 ID, 여행 ID 없음. 사유·관리자 메모는 저장하지 않는다.
     */
    public void notifyRestricted(Long receiverId, Long restrictionId) {
        notifyOne(Type.COMMUNITY_RESTRICTED, TargetType.RESTRICTION, receiverId, restrictionId);
    }

    /**
     * ADM-01-03 이용 제한 관리자 해제 알림 (A-P24 해제 → 본인). A MemberRestrictionService.revoke 트랜잭션 안에서 부른다.
     * 받는 사람: 해제된 회원 한 명. 대상은 RESTRICTION·제한 ID. 기간 만료는 시간으로만 판정하므로 알림이 없다.
     */
    public void notifyRestrictionRevoked(Long receiverId, Long restrictionId) {
        notifyOne(Type.RESTRICTION_REVOKED, TargetType.RESTRICTION, receiverId, restrictionId);
    }

    /**
     * ADM-02-03 신고 처리 결과 (A-P24 신고 결과 → 신고자). A ReportReviewService.process 트랜잭션 안에서 부른다.
     * 받는 사람: 신고자 한 명. 대상은 REPORT·신고 ID. 문구(조치·기각·대상 없음)는 보여 줄 때 그 신고의 처리 결과로 고른다.
     */
    public void notifyReportResult(Long reporterId, Long reportId) {
        notifyOne(Type.REPORT_RESULT, TargetType.REPORT, reporterId, reportId);
    }

    /** ADM-02-03 게시물 관리자 비공개 안내 (A-P24 → 작성자). 대상은 POST·게시물 ID */
    public void notifyPostAdminHidden(Long authorId, Long postId) {
        notifyOne(Type.POST_ADMIN_HIDDEN, TargetType.POST, authorId, postId);
    }

    /** ADM-02-04 게시물 관리자 비공개 해제 안내 (A-P24 → 작성자). 대상은 POST·게시물 ID */
    public void notifyPostAdminUnhidden(Long authorId, Long postId) {
        notifyOne(Type.POST_ADMIN_UNHIDDEN, TargetType.POST, authorId, postId);
    }

    /** ADM-02-03 댓글 관리자 삭제 안내 (A-P24 → 작성자). 대상은 COMMENT·지워진 댓글 ID (문구에 내용을 넣지 않음) */
    public void notifyCommentAdminDeleted(Long authorId, Long commentId) {
        notifyOne(Type.COMMENT_ADMIN_DELETED, TargetType.COMMENT, authorId, commentId);
    }

    // 여행 밖 알림 한 명 (값이 null이거나 받는 회원이 없거나 탈퇴 처리 중이면 보내지 않음, 여행 ID 없음)
    private void notifyOne(Type type, TargetType targetType, Long receiverId, Long targetId) {
        if (receiverId == null || targetId == null) {
            return;
        }
        try {
            boolean active = memberRepository.findById(receiverId).map(Member::isActive).orElse(false);
            if (!active) {
                return;
            }
            saveAfterCommit(type, List.of(new Draft(receiverId, type, targetType, targetId, null)));
        } catch (RuntimeException e) {
            logFailure(type, 1, e);
        }
    }

    /**
     * TRP-05-04 여행 영구 삭제 전 그 여행의 알림 삭제. B가 영구 삭제 새 트랜잭션(TrashService.purgeOne) 안에서,
     * 여행 행을 지우기 "전에" 부른다(TRIP_ID는 여행 삭제 시 DB가 비우므로 먼저 지우면 찾을 수 없다).
     * tripId가 null이면 0. 지운 행 수를 돌려준다.
     */
    @Transactional
    public int deleteByTripId(Long tripId) {
        if (tripId == null) {
            return 0;
        }
        return notificationRepository.deleteByTripId(tripId);
    }

    /**
     * ACC-06-03 탈퇴: 이 회원이 받은 알림을 모두 지운다(복원 없음, 12/1 결정). A 탈퇴 처리 트랜잭션 안에서 부른다.
     * memberId가 null이면 0. 지운 행 수를 돌려준다.
     */
    @Transactional
    public int deleteAllOf(Long memberId) {
        if (memberId == null) {
            return 0;
        }
        return notificationRepository.deleteByReceiverId(memberId);
    }

    /**
     * COL-06-01 바뀐 항목 점: 이 회원의 이 여행 안 읽은 일정 변경 알림 대상(VISIT·CANDIDATE + ID).
     * 보관 기간(30일) 안의 알림만. 읽음 처리하면 점이 사라진다. null 인자면 빈 목록.
     */
    @Transactional(readOnly = true)
    public List<UnreadTarget> findUnreadScheduleChanges(Long memberId, Long tripId) {
        if (memberId == null || tripId == null) {
            return List.of();
        }
        return notificationRepository
                .findInTripByReadSince(memberId, tripId, Type.SCHEDULE_CHANGED, false, retentionStart(DateTimeUtil.now()))
                .stream()
                .map(n -> new UnreadTarget(n.getTargetType(), n.getTargetId()))
                .toList();
    }

    // ===== SUP-03-01 알림함 (NotificationController가 부름) =====

    /**
     * SUP-03-01 알림함 목록: 보관 기간(30일) 안 알림을 묶은 뒤 줄의 시각 최신순(같으면 대표 ID 큰 순) 20줄씩.
     * page는 0부터. 범위를 넘는 page는 빈 목록(오류 아님). 묶는 규칙은 groupLines.
     */
    @Transactional(readOnly = true)
    public Page<NotificationItem> findItems(Long memberId, int page) {
        if (page < 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        List<NotificationItem> lines = groupLines(
                notificationRepository.findAllSince(memberId, retentionStart(DateTimeUtil.now())));
        PageRequest pageable = PageRequest.of(page, PAGE_SIZE);
        long from = pageable.getOffset(); // page × 20을 long으로 계산해 큰 page도 넘치지 않게
        List<NotificationItem> content = from >= lines.size()
                ? List.of()
                : lines.subList((int) from, (int) Math.min(from + PAGE_SIZE, lines.size()));
        return new PageImpl<>(content, pageable, lines.size());
    }

    /** SUP-03-01 안 읽은 수(배지): 보관 기간 안 안 읽은 알림을 묶은 줄 수. 99+ 표시는 화면이 한다 */
    @Transactional(readOnly = true)
    public long countUnread(Long memberId) {
        return countUnreadLines(memberId, retentionStart(DateTimeUtil.now()));
    }

    /**
     * SUP-03-01 알림 누름 = 읽음. 본인 알림이고 보관 기간 안일 때만(남의 알림·없는 ID·30일 지남 → RESOURCE_NOT_ACCESSIBLE).
     * - 누른 행이 안 읽음이면: 일정 변경은 같은 여행의 안 읽은 일정 변경 중 만든 시각 <= 지금인 것을 모두 읽음
     *   (여행 ID가 없으면 그 행만), 다른 종류는 그 행만. 그 뒤 묶음 기준 안 읽은 수를 배지로 보낸다(B가 커밋 뒤 전송).
     * - 누른 행이 이미 읽음이면 아무것도 바꾸지 않고 성공(12/2 결정).
     * 이동할 곳은 NotificationMessageMaker.resolve가 돌려준 값으로 정한다(읽음은 이동 가능 여부와 상관없이 유지).
     */
    @Transactional
    public ReadTarget read(Long memberId, Long notificationId) {
        LocalDateTime now = DateTimeUtil.now();
        LocalDateTime since = retentionStart(now);
        Notification notification = Optional.ofNullable(notificationId)
                .flatMap(notificationRepository::findById)
                .filter(n -> n.getReceiverId().equals(memberId) && n.getCreatedAt().isAfter(since))
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        // 벌크 수정이 영속성 컨텍스트를 비우므로 먼저 값을 꺼내 둔다
        ReadTarget target = new ReadTarget(notification.getType(), notification.getTargetType(),
                notification.getTargetId(), notification.getTripId());
        if (Boolean.TRUE.equals(notification.getIsRead())) {
            return target;
        }
        if (target.type() == Type.SCHEDULE_CHANGED && target.tripId() != null) {
            notificationRepository.updateReadInTripBetween(memberId, target.tripId(), Type.SCHEDULE_CHANGED, true, since, now);
        } else {
            notificationRepository.updateReadById(memberId, notificationId, true);
        }
        syncService.sendUnreadCount(memberId, countUnreadLines(memberId, since));
        return target;
    }

    /** SUP-03-01 모두 읽음: 요청 시각까지 도착한 본인 알림을 모두 읽음 → 배지 전송. 읽은 뒤 안 읽은 수(묶음 기준)를 돌려준다 */
    @Transactional
    public long readAll(Long memberId) {
        LocalDateTime now = DateTimeUtil.now();
        notificationRepository.updateReadUntil(memberId, true, now);
        long unread = countUnreadLines(memberId, retentionStart(now));
        syncService.sendUnreadCount(memberId, unread);
        return unread;
    }

    /**
     * 알림함 줄 묶기 (SUP-03-01, 12/2 결정). 목록·안 읽은 수·저장 뒤 배지가 모두 이 규칙을 쓴다.
     * - 일정 변경(SCHEDULE_CHANGED)은 (여행 ID, 읽음 여부)가 같으면 한 줄(VISIT·CANDIDATE 구분 없음, 여행 ID null끼리 한 묶음).
     * - 다른 종류는 행마다 한 줄.
     * - 대표 = 묶음 안 가장 최근 행(만든 시각 최신, 같으면 ID 큰 것). 줄의 시각 = 대표 시각, count = 묶인 행 수.
     * - 줄 순서: 줄의 시각 최신순, 같으면 대표 ID 큰 순.
     */
    static List<NotificationItem> groupLines(List<Notification> rows) {
        List<Notification> sorted = rows.stream().sorted(LATEST_FIRST).toList();
        // 최신 행부터 보므로 묶음에 처음 들어오는 행이 대표이고, 넣은 순서가 곧 줄 순서다
        Map<LineKey, Notification> representatives = new LinkedHashMap<>();
        Map<LineKey, Integer> counts = new HashMap<>();
        for (Notification row : sorted) {
            LineKey key = row.getType() == Type.SCHEDULE_CHANGED
                    ? new LineKey(row.getType(), row.getTripId(), row.getIsRead(), null)
                    : new LineKey(row.getType(), null, null, row.getNotificationId());
            representatives.putIfAbsent(key, row);
            counts.merge(key, 1, Integer::sum);
        }
        return representatives.entrySet().stream()
                .map(e -> {
                    Notification n = e.getValue();
                    return new NotificationItem(n.getNotificationId(), n.getType(), n.getTargetType(), n.getTargetId(),
                            n.getTripId(), Boolean.TRUE.equals(n.getIsRead()), n.getCreatedAt(), counts.get(e.getKey()));
                })
                .toList();
    }

    // ===== 내부 =====

    // 묶음 기준 안 읽은 줄 수 (안 읽은 행만 묶으면 안 읽은 줄만 남는다)
    private long countUnreadLines(Long memberId, LocalDateTime since) {
        return groupLines(notificationRepository.findByReadSince(memberId, false, since)).size();
    }

    // 탈퇴 처리 중 회원은 빼고 (SUP-03-03)
    private List<ParticipantResponse> activeParticipants(Long tripId) {
        return tripMemberRepository.findParticipants(tripId, Member.Status.ACTIVE);
    }

    // 트랜잭션 안이면 커밋이 끝난 뒤에, 밖이면 바로 저장 (SyncService.afterCommit과 같은 방식, 롤백되면 저장하지 않음)
    private void saveAfterCommit(Type type, List<Draft> drafts) {
        if (drafts.isEmpty()) {
            return;
        }
        Runnable action = () -> saveSafely(type, drafts);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    // 실패해도 밖으로 던지지 않는다 (afterCommit에서 던지면 이미 커밋된 원래 요청이 실패로 보인다)
    private void saveSafely(Type type, List<Draft> drafts) {
        try {
            try {
                saveInNewTransaction(drafts);
            } catch (DataIntegrityViolationException e) {
                // 같은 알림이 동시에 생김(UQ_NOTIFICATION_01): 1번만 다시 하면 기존 행을 찾아 갱신한다
                saveInNewTransaction(drafts);
            }
        } catch (RuntimeException e) {
            logFailure(type, receiverCount(drafts), e);
        }
    }

    // afterCommit 안의 DB 작업은 새 트랜잭션이어야 한다(REQUIRES_NEW).
    // 배지 전송(sendUnreadCount)도 이 안에서 불러야 B가 이 트랜잭션 커밋 뒤에 보낸다
    private void saveInNewTransaction(List<Draft> drafts) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.executeWithoutResult(status -> {
            for (Draft d : drafts) {
                notificationRepository
                        .findByReceiverIdAndTypeAndTargetTypeAndTargetId(d.receiverId(), d.type(), d.targetType(), d.targetId())
                        .ifPresentOrElse(Notification::renew, () -> notificationRepository.save(
                                Notification.create(d.receiverId(), d.type(), d.targetType(), d.targetId(), d.tripId())));
            }
            // 배지 수는 알림함과 같은 묶음 기준 (SUP-03-01)
            LocalDateTime since = retentionStart(DateTimeUtil.now());
            drafts.stream().map(Draft::receiverId).distinct().forEach(receiverId ->
                    syncService.sendUnreadCount(receiverId, countUnreadLines(receiverId, since)));
        });
    }

    // 보관 기간 시작: 이 시각보다 뒤에 만든 알림만 센다 (SUP-03-02 30일)
    private static LocalDateTime retentionStart(LocalDateTime now) {
        return now.minusDays(Notification.RETENTION_DAYS);
    }

    private static int receiverCount(List<Draft> drafts) {
        return (int) drafts.stream().map(Draft::receiverId).distinct().count();
    }

    // 운영 로그에는 종류·받는 사람 수·오류 종류만 남긴다(이메일 등 개인정보 금지)
    private static void logFailure(Type type, int receivers, RuntimeException e) {
        log.warn("알림을 저장하지 못했습니다. type={}, 받는 사람 수={}, reason={}",
                type, receivers, e.getClass().getSimpleName());
    }
}
