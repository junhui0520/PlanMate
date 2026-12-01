package com.planmate.notification.service;

import com.planmate.collab.service.SyncService;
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
import java.util.List;
import java.util.Objects;

/**
 * 알림 저장·받을 사람 판정 (SUP-03-02·03).
 * - 다른 파트는 NOTIFICATION을 직접 쓰지 않고 이 서비스를 부른다 (AGENTS §6).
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

    /** COL-06-01 바뀐 항목 점: 안 읽은 일정 변경 알림의 대상 */
    public record UnreadTarget(TargetType targetType, Long targetId) {
    }

    // 저장할 알림 한 건 (받는 사람마다·대상마다)
    private record Draft(Long receiverId, Type type, TargetType targetType, Long targetId, Long tripId) {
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
     * COL-06-01 바뀐 항목 점: 이 회원의 이 여행 안 읽은 일정 변경 알림 대상(VISIT·CANDIDATE + ID).
     * 보관 기간(30일) 안의 알림만. 읽음 처리하면 점이 사라진다. null 인자면 빈 목록.
     */
    @Transactional(readOnly = true)
    public List<UnreadTarget> findUnreadScheduleChanges(Long memberId, Long tripId) {
        if (memberId == null || tripId == null) {
            return List.of();
        }
        return notificationRepository
                .findUnreadInTripSince(memberId, tripId, Type.SCHEDULE_CHANGED, retentionStart(DateTimeUtil.now()))
                .stream()
                .map(n -> new UnreadTarget(n.getTargetType(), n.getTargetId()))
                .toList();
    }

    // ===== 내부 =====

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
            LocalDateTime since = retentionStart(DateTimeUtil.now());
            drafts.stream().map(Draft::receiverId).distinct().forEach(receiverId ->
                    syncService.sendUnreadCount(receiverId, notificationRepository.countUnreadSince(receiverId, since)));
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
