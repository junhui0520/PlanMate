package com.planmate.notification.service;

import com.planmate.collab.service.SyncService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.notification.entity.Notification;
import com.planmate.notification.entity.Notification.TargetType;
import com.planmate.notification.entity.Notification.Type;
import com.planmate.notification.repository.NotificationRepository;
import com.planmate.notification.service.NotificationService.NotificationItem;
import com.planmate.notification.service.NotificationService.ReadTarget;
import com.planmate.notification.service.NotificationService.UnreadTarget;
import com.planmate.participant.dto.ParticipantResponse;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.participant.repository.TripMemberRepository;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

/**
 * SUP-03-02 알림 저장(같은 알림 갱신·커밋 뒤 새 트랜잭션·실패해도 업무 유지), SUP-03-03 받을 사람 판정 확인.
 * 트랜잭션 관리자는 가짜라 실제 DB 트랜잭션 없이 안쪽 코드만 실행된다.
 */
@ExtendWith(MockitoExtension.class)
class NotificationServiceTest {

    private static final Long TRIP_ID = 12L;
    private static final Long OWNER_ID = 1L;
    private static final Long EDITOR_ID = 2L;
    private static final Long VIEWER_ID = 3L;

    @Mock
    private NotificationRepository notificationRepository;
    @Mock
    private TripMemberRepository tripMemberRepository;
    @Mock
    private MemberRepository memberRepository;
    @Mock
    private SyncService syncService;
    @Mock
    private PlatformTransactionManager transactionManager;

    @InjectMocks
    private NotificationService notificationService;

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // ===== COL-06-01 일정 변경 =====

    @Test
    void 일정_변경은_바꾼_사람을_뺀_활성_참여자에게_새_트랜잭션으로_저장한다() {
        givenParticipants();

        notificationService.notifyScheduleChanged(TRIP_ID, OWNER_ID, TargetType.VISIT, List.of(301L));

        then(tripMemberRepository).should().findParticipants(TRIP_ID, Member.Status.ACTIVE);
        List<Notification> saved = savedNotifications(2);
        assertThat(saved).extracting(Notification::getReceiverId).containsExactly(EDITOR_ID, VIEWER_ID);
        assertThat(saved).allSatisfy(n -> {
            assertThat(n.getType()).isEqualTo(Type.SCHEDULE_CHANGED);
            assertThat(n.getTargetType()).isEqualTo(TargetType.VISIT);
            assertThat(n.getTargetId()).isEqualTo(301L);
            assertThat(n.getTripId()).isEqualTo(TRIP_ID);
            assertThat(n.getIsRead()).isFalse();
        });
        // 저장은 REQUIRES_NEW 새 트랜잭션
        ArgumentCaptor<TransactionDefinition> definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        then(transactionManager).should().getTransaction(definition.capture());
        assertThat(definition.getValue().getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Test
    void 바꾼_사람이_없으면_아무도_빼지_않는다() {
        givenParticipants();

        notificationService.notifyScheduleChanged(TRIP_ID, null, TargetType.CANDIDATE, List.of(7L));

        assertThat(savedNotifications(3)).extracting(Notification::getReceiverId)
                .containsExactly(OWNER_ID, EDITOR_ID, VIEWER_ID);
    }

    @Test
    void 일정_변경_대상_종류가_VISIT_CANDIDATE가_아니면_코드_실수로_본다() {
        for (TargetType wrong : Arrays.asList(TargetType.TRIP, TargetType.COMMENT, null)) {
            assertThatThrownBy(() -> notificationService.notifyScheduleChanged(TRIP_ID, OWNER_ID, wrong, List.of(1L)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        then(tripMemberRepository).shouldHaveNoInteractions();
        then(notificationRepository).shouldHaveNoInteractions();
    }

    @Test
    void 여행_ID가_없거나_대상이_비면_아무것도_하지_않는다() {
        notificationService.notifyScheduleChanged(null, OWNER_ID, TargetType.VISIT, List.of(1L));
        notificationService.notifyScheduleChanged(TRIP_ID, OWNER_ID, TargetType.VISIT, List.of());
        notificationService.notifyScheduleChanged(TRIP_ID, OWNER_ID, TargetType.VISIT, null);
        notificationService.notifyScheduleChanged(TRIP_ID, OWNER_ID, TargetType.VISIT, Arrays.asList(null, null));

        then(tripMemberRepository).shouldHaveNoInteractions();
        then(notificationRepository).shouldHaveNoInteractions();
        then(transactionManager).shouldHaveNoInteractions();
    }

    @Test
    void null_대상은_빼고_중복_대상은_하나로_저장한다() {
        given(tripMemberRepository.findParticipants(TRIP_ID, Member.Status.ACTIVE))
                .willReturn(List.of(participant(OWNER_ID, Role.OWNER), participant(EDITOR_ID, Role.EDITOR)));

        notificationService.notifyScheduleChanged(TRIP_ID, OWNER_ID, TargetType.VISIT,
                Arrays.asList(301L, null, 301L, 302L));

        assertThat(savedNotifications(2)).extracting(Notification::getTargetId).containsExactly(301L, 302L);
    }

    // ===== TRP-05-01 여행 삭제 =====

    @Test
    void 여행_삭제는_소유자를_뺀_참여자에게_보낸다() {
        givenParticipants();

        notificationService.notifyTripDeleted(TRIP_ID, OWNER_ID);

        List<Notification> saved = savedNotifications(2);
        assertThat(saved).extracting(Notification::getReceiverId).containsExactly(EDITOR_ID, VIEWER_ID);
        assertThat(saved).allSatisfy(n -> {
            assertThat(n.getType()).isEqualTo(Type.TRIP_DELETED);
            assertThat(n.getTargetType()).isEqualTo(TargetType.TRIP);
            assertThat(n.getTargetId()).isEqualTo(TRIP_ID);
            assertThat(n.getTripId()).isEqualTo(TRIP_ID);
        });
    }

    @Test
    void 여행_삭제는_OWNER_역할과_넘겨받은_소유자_ID를_모두_뺀다() {
        givenParticipants();

        notificationService.notifyTripDeleted(TRIP_ID, EDITOR_ID);

        assertThat(savedNotifications(1)).extracting(Notification::getReceiverId).containsExactly(VIEWER_ID);
    }

    @Test
    void 여행_ID가_없으면_삭제_알림도_없다() {
        notificationService.notifyTripDeleted(null, OWNER_ID);

        then(tripMemberRepository).shouldHaveNoInteractions();
        then(notificationRepository).shouldHaveNoInteractions();
    }

    // ===== PUB-08-05 새 댓글 =====

    @Test
    void 새_댓글은_게시물_작성자에게_여행_ID_없이_보낸다() {
        givenMember(EDITOR_ID, true);

        notificationService.notifyPostComment(EDITOR_ID, VIEWER_ID, 55L);

        Notification saved = savedNotifications(1).get(0);
        assertThat(saved.getReceiverId()).isEqualTo(EDITOR_ID);
        assertThat(saved.getType()).isEqualTo(Type.POST_COMMENT);
        assertThat(saved.getTargetType()).isEqualTo(TargetType.COMMENT);
        assertThat(saved.getTargetId()).isEqualTo(55L);
        assertThat(saved.getTripId()).isNull();
    }

    @Test
    void 본인_댓글이거나_값이_없으면_댓글_알림이_없다() {
        notificationService.notifyPostComment(EDITOR_ID, EDITOR_ID, 55L);
        notificationService.notifyPostComment(null, VIEWER_ID, 55L);
        notificationService.notifyPostComment(EDITOR_ID, VIEWER_ID, null);

        then(memberRepository).shouldHaveNoInteractions();
        then(notificationRepository).shouldHaveNoInteractions();
    }

    @Test
    void 게시물_작성자가_탈퇴_처리_중이거나_없으면_댓글_알림이_없다() {
        givenMember(EDITOR_ID, false);
        given(memberRepository.findById(VIEWER_ID)).willReturn(Optional.empty());

        notificationService.notifyPostComment(EDITOR_ID, OWNER_ID, 55L);
        notificationService.notifyPostComment(VIEWER_ID, OWNER_ID, 56L);

        then(notificationRepository).shouldHaveNoInteractions();
        then(transactionManager).shouldHaveNoInteractions();
    }

    // ===== ACC-06-03 탈퇴 =====

    @Test
    void 탈퇴하면_받은_알림을_모두_지우고_null이면_아무것도_안_한다() {
        given(notificationRepository.deleteByReceiverId(VIEWER_ID)).willReturn(3);

        assertThat(notificationService.deleteAllOf(VIEWER_ID)).isEqualTo(3);
        assertThat(notificationService.deleteAllOf(null)).isZero();
        then(notificationRepository).should().deleteByReceiverId(VIEWER_ID);
    }

    // ===== COL-03-02 역할 변경 · COL-04-02 내보내기 =====

    @Test
    void 역할_변경과_내보내기_알림은_대상_본인에게_여행을_대상으로_보낸다() {
        givenMember(VIEWER_ID, true);

        notificationService.notifyRoleChanged(TRIP_ID, VIEWER_ID);
        notificationService.notifyKicked(TRIP_ID, VIEWER_ID);

        List<Notification> saved = savedNotifications(2);
        assertThat(saved).extracting(Notification::getType).containsExactly(Type.ROLE_CHANGED, Type.TRIP_KICKED);
        assertThat(saved).allSatisfy(n -> {
            assertThat(n.getReceiverId()).isEqualTo(VIEWER_ID);
            assertThat(n.getTargetType()).isEqualTo(TargetType.TRIP);
            assertThat(n.getTargetId()).isEqualTo(TRIP_ID);
            assertThat(n.getTripId()).isEqualTo(TRIP_ID);
        });
    }

    @Test
    void 값이_없거나_대상이_탈퇴_처리_중이면_역할_변경_내보내기_알림이_없다() {
        givenMember(VIEWER_ID, false);

        notificationService.notifyRoleChanged(null, VIEWER_ID);
        notificationService.notifyKicked(TRIP_ID, null);
        notificationService.notifyRoleChanged(TRIP_ID, VIEWER_ID);
        notificationService.notifyKicked(TRIP_ID, VIEWER_ID);

        then(notificationRepository).shouldHaveNoInteractions();
        then(transactionManager).shouldHaveNoInteractions();
    }

    // ===== COL-02-02 참여 =====

    @Test
    void 참여_알림은_소유자에게_여행을_대상으로_보낸다() {
        givenMember(OWNER_ID, true);

        notificationService.notifyTripJoined(TRIP_ID, OWNER_ID, VIEWER_ID);

        Notification saved = savedNotifications(1).get(0);
        assertThat(saved.getReceiverId()).isEqualTo(OWNER_ID);
        assertThat(saved.getType()).isEqualTo(Type.TRIP_JOINED);
        assertThat(saved.getTargetType()).isEqualTo(TargetType.TRIP);
        assertThat(saved.getTargetId()).isEqualTo(TRIP_ID);
        assertThat(saved.getTripId()).isEqualTo(TRIP_ID);
    }

    @Test
    void 값이_없거나_참여한_본인이_소유자면_참여_알림이_없다() {
        notificationService.notifyTripJoined(null, OWNER_ID, VIEWER_ID);
        notificationService.notifyTripJoined(TRIP_ID, null, VIEWER_ID);
        notificationService.notifyTripJoined(TRIP_ID, OWNER_ID, OWNER_ID);

        then(memberRepository).shouldHaveNoInteractions();
        then(notificationRepository).shouldHaveNoInteractions();
    }

    @Test
    void 소유자가_탈퇴_처리_중이거나_없으면_참여_알림이_없다() {
        givenMember(OWNER_ID, false);
        given(memberRepository.findById(EDITOR_ID)).willReturn(Optional.empty());

        notificationService.notifyTripJoined(TRIP_ID, OWNER_ID, VIEWER_ID);
        notificationService.notifyTripJoined(TRIP_ID, EDITOR_ID, VIEWER_ID);

        then(notificationRepository).shouldHaveNoInteractions();
        then(transactionManager).shouldHaveNoInteractions();
    }

    // ===== ADM-06-02 문의 답변 =====

    @Test
    void 문의_답변은_문의한_회원에게_여행_ID_없이_문의_ID로_보낸다() {
        givenMember(VIEWER_ID, true);

        notificationService.notifyInquiryAnswered(VIEWER_ID, 77L);

        Notification saved = savedNotifications(1).get(0);
        assertThat(saved.getReceiverId()).isEqualTo(VIEWER_ID);
        assertThat(saved.getType()).isEqualTo(Type.INQUIRY_ANSWERED);
        assertThat(saved.getTargetType()).isEqualTo(TargetType.INQUIRY);
        assertThat(saved.getTargetId()).isEqualTo(77L);
        assertThat(saved.getTripId()).isNull();
    }

    @Test
    void 받는_사람이나_문의_ID가_없으면_문의_답변_알림이_없다() {
        notificationService.notifyInquiryAnswered(null, 77L);
        notificationService.notifyInquiryAnswered(VIEWER_ID, null);

        then(memberRepository).shouldHaveNoInteractions();
        then(notificationRepository).shouldHaveNoInteractions();
    }

    @Test
    void 문의한_회원이_탈퇴_처리_중이거나_없으면_문의_답변_알림이_없다() {
        givenMember(VIEWER_ID, false);
        given(memberRepository.findById(EDITOR_ID)).willReturn(Optional.empty());

        notificationService.notifyInquiryAnswered(VIEWER_ID, 77L);
        notificationService.notifyInquiryAnswered(EDITOR_ID, 78L);

        then(notificationRepository).shouldHaveNoInteractions();
        then(transactionManager).shouldHaveNoInteractions();
    }

    // ===== ADM-01-02·03 이용 제한·해제 =====

    @Test
    void 이용_제한과_해제_알림은_본인에게_여행_ID_없이_제한_ID로_보낸다() {
        givenMember(VIEWER_ID, true);

        notificationService.notifyRestricted(VIEWER_ID, 31L);
        notificationService.notifyRestrictionRevoked(VIEWER_ID, 31L);

        List<Notification> saved = savedNotifications(2);
        assertThat(saved).extracting(Notification::getType)
                .containsExactly(Type.COMMUNITY_RESTRICTED, Type.RESTRICTION_REVOKED);
        assertThat(saved).allSatisfy(n -> {
            assertThat(n.getReceiverId()).isEqualTo(VIEWER_ID);
            assertThat(n.getTargetType()).isEqualTo(TargetType.RESTRICTION);
            assertThat(n.getTargetId()).isEqualTo(31L);
            assertThat(n.getTripId()).isNull();
        });
    }

    @Test
    void 받는_사람이_없거나_탈퇴_처리_중이거나_값이_비면_이용_제한_알림이_없다() {
        givenMember(VIEWER_ID, false);
        given(memberRepository.findById(EDITOR_ID)).willReturn(Optional.empty());

        notificationService.notifyRestricted(VIEWER_ID, 31L);
        notificationService.notifyRestrictionRevoked(EDITOR_ID, 31L);
        notificationService.notifyRestricted(null, 31L);
        notificationService.notifyRestrictionRevoked(VIEWER_ID, null);

        then(notificationRepository).shouldHaveNoInteractions();
        then(transactionManager).shouldHaveNoInteractions();
    }

    // ===== ADM-02-03·04 신고 결과·관리자 조치 =====

    @Test
    void 신고_결과와_관리자_조치_알림은_받는_사람에게_여행_ID_없이_대상_ID로_보낸다() {
        givenMember(VIEWER_ID, true);

        notificationService.notifyReportResult(VIEWER_ID, 31L);
        notificationService.notifyPostAdminHidden(VIEWER_ID, 9L);
        notificationService.notifyPostAdminUnhidden(VIEWER_ID, 9L);
        notificationService.notifyCommentAdminDeleted(VIEWER_ID, 55L);

        List<Notification> saved = savedNotifications(4);
        assertThat(saved).extracting(Notification::getType).containsExactly(Type.REPORT_RESULT,
                Type.POST_ADMIN_HIDDEN, Type.POST_ADMIN_UNHIDDEN, Type.COMMENT_ADMIN_DELETED);
        assertThat(saved).extracting(Notification::getTargetType).containsExactly(TargetType.REPORT,
                TargetType.POST, TargetType.POST, TargetType.COMMENT);
        assertThat(saved).extracting(Notification::getTargetId).containsExactly(31L, 9L, 9L, 55L);
        assertThat(saved).allSatisfy(n -> {
            assertThat(n.getReceiverId()).isEqualTo(VIEWER_ID);
            assertThat(n.getTripId()).isNull();
        });
    }

    @Test
    void 받는_사람이_없거나_탈퇴_처리_중이거나_값이_비면_신고_알림이_없다() {
        givenMember(VIEWER_ID, false);

        notificationService.notifyReportResult(VIEWER_ID, 31L);
        notificationService.notifyPostAdminHidden(null, 9L); // 작성자 탈퇴로 비었음
        notificationService.notifyCommentAdminDeleted(VIEWER_ID, null);
        notificationService.notifyPostAdminUnhidden(null, null);

        then(notificationRepository).shouldHaveNoInteractions();
        then(transactionManager).shouldHaveNoInteractions();
    }

    // ===== SUP-03-02 같은 알림 갱신 =====

    @Test
    void 같은_사람_종류_대상의_알림이_있으면_새로_만들지_않고_안_읽음과_지금_시각으로_바꾼다() {
        givenMember(EDITOR_ID, true);
        Notification existing = Notification.create(EDITOR_ID, Type.POST_COMMENT, TargetType.COMMENT, 55L, null);
        LocalDateTime old = LocalDateTime.of(2026, 11, 1, 9, 0);
        ReflectionTestUtils.setField(existing, "isRead", true);
        ReflectionTestUtils.setField(existing, "createdAt", old);
        given(notificationRepository.findByReceiverIdAndTypeAndTargetTypeAndTargetId(
                EDITOR_ID, Type.POST_COMMENT, TargetType.COMMENT, 55L)).willReturn(Optional.of(existing));

        notificationService.notifyPostComment(EDITOR_ID, VIEWER_ID, 55L);

        assertThat(existing.getIsRead()).isFalse();
        assertThat(existing.getCreatedAt()).isAfter(old);
        then(notificationRepository).should(never()).save(any());
    }

    @Test
    void 받는_사람마다_30일_안의_안_읽은_수를_묶음_기준으로_배지로_보낸다() {
        givenParticipants();
        LocalDateTime t = LocalDateTime.of(2026, 12, 2, 9, 0);
        // 편집 참여자: 같은 여행 일정 변경 3행(→ 1줄) + 여행 삭제 1행 = 2줄
        given(notificationRepository.findByReadSince(eq(EDITOR_ID), eq(false), any())).willReturn(List.of(
                row(1L, Type.SCHEDULE_CHANGED, TRIP_ID, false, t),
                row(2L, Type.SCHEDULE_CHANGED, TRIP_ID, false, t.plusMinutes(1)),
                row(3L, Type.SCHEDULE_CHANGED, TRIP_ID, false, t.plusMinutes(2)),
                row(4L, Type.TRIP_DELETED, 99L, false, t)));
        given(notificationRepository.findByReadSince(eq(VIEWER_ID), eq(false), any())).willReturn(List.of(
                row(5L, Type.SCHEDULE_CHANGED, TRIP_ID, false, t)));
        LocalDateTime before = LocalDateTime.now();

        // 같은 사람에게 대상이 2개여도 배지는 한 번
        notificationService.notifyScheduleChanged(TRIP_ID, OWNER_ID, TargetType.VISIT, List.of(301L, 302L));

        then(syncService).should().sendUnreadCount(EDITOR_ID, 2L);
        then(syncService).should().sendUnreadCount(VIEWER_ID, 1L);
        then(syncService).should(times(2)).sendUnreadCount(anyLong(), anyLong());
        ArgumentCaptor<LocalDateTime> since = ArgumentCaptor.forClass(LocalDateTime.class);
        then(notificationRepository).should().findByReadSince(eq(EDITOR_ID), eq(false), since.capture());
        assertThat(since.getValue()).isBetween(before.minusDays(30), LocalDateTime.now().minusDays(30));
    }

    // ===== 커밋 뒤 저장 =====

    @Test
    void 트랜잭션_안이면_커밋_전에는_저장하지_않고_커밋_뒤에_저장한다() {
        givenParticipants();
        TransactionSynchronizationManager.initSynchronization();

        notificationService.notifyScheduleChanged(TRIP_ID, OWNER_ID, TargetType.VISIT, List.of(301L));
        then(notificationRepository).should(never()).save(any()); // 아직 커밋 전
        then(transactionManager).shouldHaveNoInteractions();

        List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
        assertThat(synchronizations).hasSize(1);
        synchronizations.forEach(TransactionSynchronization::afterCommit);
        savedNotifications(2);
    }

    @Test
    void 롤백되면_알림을_저장하지_않는다() {
        givenParticipants();
        TransactionSynchronizationManager.initSynchronization();

        notificationService.notifyScheduleChanged(TRIP_ID, OWNER_ID, TargetType.VISIT, List.of(301L));
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        then(notificationRepository).should(never()).save(any());
        then(syncService).shouldHaveNoInteractions();
    }

    @Test
    void 받는_사람이_없으면_커밋_뒤_작업도_등록하지_않는다() {
        given(tripMemberRepository.findParticipants(TRIP_ID, Member.Status.ACTIVE))
                .willReturn(List.of(participant(OWNER_ID, Role.OWNER)));
        TransactionSynchronizationManager.initSynchronization();

        notificationService.notifyScheduleChanged(TRIP_ID, OWNER_ID, TargetType.VISIT, List.of(301L));

        assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
    }

    // ===== 실패해도 원래 업무 유지 =====

    @Test
    void 저장_중_예외가_나도_밖으로_나가지_않고_배지도_보내지_않는다() {
        givenParticipants();
        given(notificationRepository.save(any())).willThrow(new IllegalStateException("db"));

        assertThatCode(() -> notificationService.notifyScheduleChanged(TRIP_ID, OWNER_ID, TargetType.VISIT, List.of(301L)))
                .doesNotThrowAnyException();
        then(notificationRepository).should(times(1)).save(any()); // 유일 조건 위반이 아니면 다시 하지 않음
        then(syncService).shouldHaveNoInteractions();
    }

    @Test
    void 커밋_뒤_작업_안에서_예외가_나도_밖으로_나가지_않는다() {
        givenParticipants();
        given(notificationRepository.findByReceiverIdAndTypeAndTargetTypeAndTargetId(any(), any(), any(), any()))
                .willThrow(new IllegalStateException("db"));
        TransactionSynchronizationManager.initSynchronization();

        notificationService.notifyScheduleChanged(TRIP_ID, OWNER_ID, TargetType.VISIT, List.of(301L));

        assertThatCode(() -> TransactionSynchronizationManager.getSynchronizations()
                .forEach(TransactionSynchronization::afterCommit)).doesNotThrowAnyException();
    }

    @Test
    void 받는_사람을_정하다_예외가_나도_밖으로_나가지_않는다() {
        given(tripMemberRepository.findParticipants(TRIP_ID, Member.Status.ACTIVE))
                .willThrow(new IllegalStateException("db"));

        assertThatCode(() -> notificationService.notifyTripDeleted(TRIP_ID, OWNER_ID)).doesNotThrowAnyException();
        then(notificationRepository).shouldHaveNoInteractions();
    }

    @Test
    void 같은_알림이_동시에_생겨_유일_조건에_걸리면_새_트랜잭션으로_1번만_다시_한다() {
        givenMember(EDITOR_ID, true);
        Notification existing = Notification.create(EDITOR_ID, Type.POST_COMMENT, TargetType.COMMENT, 55L, null);
        ReflectionTestUtils.setField(existing, "isRead", true);
        given(notificationRepository.findByReceiverIdAndTypeAndTargetTypeAndTargetId(
                EDITOR_ID, Type.POST_COMMENT, TargetType.COMMENT, 55L))
                .willReturn(Optional.empty())
                .willReturn(Optional.of(existing)); // 다시 할 때는 다른 요청이 넣은 행이 보임
        given(notificationRepository.save(any())).willThrow(new DataIntegrityViolationException("UQ_NOTIFICATION_01"));

        notificationService.notifyPostComment(EDITOR_ID, VIEWER_ID, 55L);

        then(transactionManager).should(times(2)).getTransaction(any());
        then(notificationRepository).should(times(1)).save(any());
        assertThat(existing.getIsRead()).isFalse();
        then(syncService).should().sendUnreadCount(EDITOR_ID, 0L);
    }

    @Test
    void 다시_해도_유일_조건에_걸리면_더_하지_않고_밖으로_던지지_않는다() {
        givenMember(EDITOR_ID, true);
        given(notificationRepository.save(any())).willThrow(new DataIntegrityViolationException("UQ_NOTIFICATION_01"));

        assertThatCode(() -> notificationService.notifyPostComment(EDITOR_ID, VIEWER_ID, 55L))
                .doesNotThrowAnyException();
        then(notificationRepository).should(times(2)).save(any());
        then(syncService).shouldHaveNoInteractions();
    }

    // ===== 조회·삭제 =====

    @Test
    void 바뀐_항목_점은_30일_안의_안_읽은_일정_변경_알림_대상이다() {
        Notification visit = Notification.create(EDITOR_ID, Type.SCHEDULE_CHANGED, TargetType.VISIT, 301L, TRIP_ID);
        Notification candidate = Notification.create(EDITOR_ID, Type.SCHEDULE_CHANGED, TargetType.CANDIDATE, 7L, TRIP_ID);
        given(notificationRepository.findInTripByReadSince(
                eq(EDITOR_ID), eq(TRIP_ID), eq(Type.SCHEDULE_CHANGED), eq(false), any()))
                .willReturn(List.of(visit, candidate));
        LocalDateTime before = LocalDateTime.now();

        List<UnreadTarget> targets = notificationService.findUnreadScheduleChanges(EDITOR_ID, TRIP_ID);

        assertThat(targets).containsExactly(new UnreadTarget(TargetType.VISIT, 301L),
                new UnreadTarget(TargetType.CANDIDATE, 7L));
        ArgumentCaptor<LocalDateTime> since = ArgumentCaptor.forClass(LocalDateTime.class);
        then(notificationRepository).should()
                .findInTripByReadSince(eq(EDITOR_ID), eq(TRIP_ID), eq(Type.SCHEDULE_CHANGED), eq(false), since.capture());
        assertThat(since.getValue()).isBetween(before.minusDays(30), LocalDateTime.now().minusDays(30));
    }

    @Test
    void 조회_삭제에_null을_넘기면_빈_목록과_0() {
        assertThat(notificationService.findUnreadScheduleChanges(null, TRIP_ID)).isEmpty();
        assertThat(notificationService.findUnreadScheduleChanges(EDITOR_ID, null)).isEmpty();
        assertThat(notificationService.deleteByTripId(null)).isZero();
        then(notificationRepository).shouldHaveNoInteractions();
    }

    @Test
    void 영구_삭제_전_여행_알림을_지운_행_수를_돌려준다() {
        given(notificationRepository.deleteByTripId(TRIP_ID)).willReturn(4);

        assertThat(notificationService.deleteByTripId(TRIP_ID)).isEqualTo(4);
    }

    // ===== SUP-03-01 묶기 =====

    @Test
    void 같은_여행_일정_변경_3행은_한_줄이고_대표는_가장_최근_행이다() {
        LocalDateTime t = LocalDateTime.of(2026, 12, 2, 9, 0);
        Notification oldest = row(10L, Type.SCHEDULE_CHANGED, TRIP_ID, false, t);
        Notification latest = row(11L, Type.SCHEDULE_CHANGED, TRIP_ID, false, t.plusMinutes(5));
        Notification middle = row(12L, Type.SCHEDULE_CHANGED, TRIP_ID, false, t.plusMinutes(2));
        ReflectionTestUtils.setField(latest, "targetType", TargetType.CANDIDATE); // VISIT·CANDIDATE 구분 없이 묶음

        List<NotificationItem> lines = NotificationService.groupLines(List.of(oldest, latest, middle));

        assertThat(lines).hasSize(1);
        NotificationItem line = lines.get(0);
        assertThat(line.notificationId()).isEqualTo(11L);
        assertThat(line.createdAt()).isEqualTo(t.plusMinutes(5));
        assertThat(line.targetType()).isEqualTo(TargetType.CANDIDATE);
        assertThat(line.count()).isEqualTo(3);
        assertThat(line.read()).isFalse();
    }

    @Test
    void 만든_시각이_같으면_ID가_큰_행이_대표다() {
        LocalDateTime t = LocalDateTime.of(2026, 12, 2, 9, 0);

        List<NotificationItem> lines = NotificationService.groupLines(List.of(
                row(20L, Type.SCHEDULE_CHANGED, TRIP_ID, false, t), row(21L, Type.SCHEDULE_CHANGED, TRIP_ID, false, t)));

        assertThat(lines).extracting(NotificationItem::notificationId).containsExactly(21L);
    }

    @Test
    void 읽음과_안_읽음_다른_여행은_따로_묶이고_다른_종류는_행마다_한_줄이다() {
        LocalDateTime t = LocalDateTime.of(2026, 12, 2, 9, 0);

        List<NotificationItem> lines = NotificationService.groupLines(List.of(
                row(1L, Type.SCHEDULE_CHANGED, TRIP_ID, false, t),
                row(2L, Type.SCHEDULE_CHANGED, TRIP_ID, true, t.plusMinutes(1)),   // 같은 여행이지만 읽음
                row(3L, Type.SCHEDULE_CHANGED, 99L, false, t.plusMinutes(2)),      // 다른 여행
                row(4L, Type.SCHEDULE_CHANGED, null, false, t.plusMinutes(3)),     // 여행 ID 없음
                row(5L, Type.SCHEDULE_CHANGED, null, false, t.plusMinutes(4)),     // 여행 ID 없음끼리 한 묶음
                row(6L, Type.POST_COMMENT, null, false, t.plusMinutes(5)),
                row(7L, Type.POST_COMMENT, null, false, t.plusMinutes(6)),         // 다른 종류는 행마다
                row(8L, Type.TRIP_DELETED, TRIP_ID, false, t.plusMinutes(7)),
                row(9L, Type.TRIP_DELETED, TRIP_ID, false, t.plusMinutes(8))));

        // 줄 순서: 줄의 시각 최신순
        assertThat(lines).extracting(NotificationItem::notificationId).containsExactly(9L, 8L, 7L, 6L, 5L, 3L, 2L, 1L);
        assertThat(lines).extracting(NotificationItem::count).containsExactly(1, 1, 1, 1, 2, 1, 1, 1);
    }

    // ===== SUP-03-01 목록·안 읽은 수 =====

    @Test
    void 목록은_20줄씩이고_범위를_넘는_page는_빈_목록이다() {
        LocalDateTime t = LocalDateTime.of(2026, 12, 2, 9, 0);
        List<Notification> rows = new ArrayList<>();
        for (long id = 1; id <= 21; id++) {
            rows.add(row(id, Type.TRIP_DELETED, id, false, t.plusMinutes(id)));
        }
        given(notificationRepository.findAllSince(eq(EDITOR_ID), any())).willReturn(rows);

        Page<NotificationItem> first = notificationService.findItems(EDITOR_ID, 0);
        Page<NotificationItem> second = notificationService.findItems(EDITOR_ID, 1);
        Page<NotificationItem> beyond = notificationService.findItems(EDITOR_ID, 5);
        Page<NotificationItem> huge = notificationService.findItems(EDITOR_ID, Integer.MAX_VALUE);

        assertThat(first.getContent()).hasSize(20);
        assertThat(first.getContent().get(0).notificationId()).isEqualTo(21L); // 최신 먼저
        assertThat(first.hasNext()).isTrue();
        assertThat(first.getTotalElements()).isEqualTo(21);
        assertThat(second.getContent()).extracting(NotificationItem::notificationId).containsExactly(1L);
        assertThat(second.hasNext()).isFalse();
        assertThat(beyond.getContent()).isEmpty();
        assertThat(beyond.getTotalElements()).isEqualTo(21);
        assertThat(huge.getContent()).isEmpty();
    }

    @Test
    void 목록은_30일_안의_행만_읽고_음수_page는_입력값_오류다() {
        given(notificationRepository.findAllSince(eq(EDITOR_ID), any())).willReturn(List.of());
        LocalDateTime before = LocalDateTime.now();

        assertThat(notificationService.findItems(EDITOR_ID, 0).getContent()).isEmpty();
        assertError(() -> notificationService.findItems(EDITOR_ID, -1), ErrorCode.INVALID_INPUT);

        ArgumentCaptor<LocalDateTime> since = ArgumentCaptor.forClass(LocalDateTime.class);
        then(notificationRepository).should().findAllSince(eq(EDITOR_ID), since.capture());
        assertThat(since.getValue()).isBetween(before.minusDays(30), LocalDateTime.now().minusDays(30));
    }

    @Test
    void 안_읽은_수는_묶은_줄_수다() {
        LocalDateTime t = LocalDateTime.of(2026, 12, 2, 9, 0);
        given(notificationRepository.findByReadSince(eq(EDITOR_ID), eq(false), any())).willReturn(List.of(
                row(1L, Type.SCHEDULE_CHANGED, TRIP_ID, false, t),
                row(2L, Type.SCHEDULE_CHANGED, TRIP_ID, false, t.plusMinutes(1)),
                row(3L, Type.SCHEDULE_CHANGED, TRIP_ID, false, t.plusMinutes(2)),
                row(4L, Type.POST_COMMENT, null, false, t)));

        assertThat(notificationService.countUnread(EDITOR_ID)).isEqualTo(2);
    }

    // ===== SUP-03-01 읽음 =====

    @Test
    void 남의_알림_없는_ID_30일_지난_알림은_볼_수_없다() {
        LocalDateTime now = LocalDateTime.now();
        given(notificationRepository.findById(1L))
                .willReturn(Optional.of(row(1L, Type.POST_COMMENT, null, false, now, VIEWER_ID)));
        given(notificationRepository.findById(2L)).willReturn(Optional.empty());
        given(notificationRepository.findById(3L))
                .willReturn(Optional.of(row(3L, Type.POST_COMMENT, null, false, now.minusDays(30).minusMinutes(1))));

        assertError(() -> notificationService.read(EDITOR_ID, 1L), ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        assertError(() -> notificationService.read(EDITOR_ID, 2L), ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        assertError(() -> notificationService.read(EDITOR_ID, 3L), ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        assertError(() -> notificationService.read(EDITOR_ID, null), ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        then(notificationRepository).should(never()).updateReadById(any(), any(), any());
        then(syncService).shouldHaveNoInteractions();
    }

    @Test
    void 안_읽은_일정_변경을_누르면_같은_여행_묶음을_지금까지_읽고_묶음_기준_수를_보낸다() {
        LocalDateTime t = LocalDateTime.now().minusHours(1);
        given(notificationRepository.findById(11L))
                .willReturn(Optional.of(row(11L, Type.SCHEDULE_CHANGED, TRIP_ID, false, t)));
        given(notificationRepository.findByReadSince(eq(EDITOR_ID), eq(false), any())).willReturn(List.of(
                row(4L, Type.POST_COMMENT, null, false, t)));
        LocalDateTime before = LocalDateTime.now();

        ReadTarget target = notificationService.read(EDITOR_ID, 11L);

        assertThat(target).isEqualTo(new ReadTarget(Type.SCHEDULE_CHANGED, TargetType.VISIT, 11L, TRIP_ID));
        ArgumentCaptor<LocalDateTime> since = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> until = ArgumentCaptor.forClass(LocalDateTime.class);
        then(notificationRepository).should().updateReadInTripBetween(eq(EDITOR_ID), eq(TRIP_ID),
                eq(Type.SCHEDULE_CHANGED), eq(true), since.capture(), until.capture());
        assertThat(until.getValue()).isBetween(before, LocalDateTime.now());
        assertThat(since.getValue()).isEqualTo(until.getValue().minusDays(30));
        then(notificationRepository).should(never()).updateReadById(any(), any(), any());
        then(syncService).should().sendUnreadCount(EDITOR_ID, 1L);
    }

    @Test
    void 여행_ID가_없는_일정_변경과_다른_종류는_그_행만_읽는다() {
        LocalDateTime t = LocalDateTime.now().minusHours(1);
        given(notificationRepository.findById(11L))
                .willReturn(Optional.of(row(11L, Type.SCHEDULE_CHANGED, null, false, t)));
        given(notificationRepository.findById(12L))
                .willReturn(Optional.of(row(12L, Type.POST_COMMENT, null, false, t)));

        notificationService.read(EDITOR_ID, 11L);
        notificationService.read(EDITOR_ID, 12L);

        then(notificationRepository).should().updateReadById(EDITOR_ID, 11L, true);
        then(notificationRepository).should().updateReadById(EDITOR_ID, 12L, true);
        then(notificationRepository).should(never())
                .updateReadInTripBetween(any(), any(), any(), any(), any(), any());
        then(syncService).should(times(2)).sendUnreadCount(EDITOR_ID, 0L);
    }

    @Test
    void 이미_읽은_알림을_다시_누르면_아무것도_바꾸지_않고_대상만_돌려준다() {
        given(notificationRepository.findById(11L)).willReturn(
                Optional.of(row(11L, Type.SCHEDULE_CHANGED, TRIP_ID, true, LocalDateTime.now().minusHours(1))));

        ReadTarget target = notificationService.read(EDITOR_ID, 11L);

        assertThat(target.tripId()).isEqualTo(TRIP_ID);
        then(notificationRepository).should(never())
                .updateReadInTripBetween(any(), any(), any(), any(), any(), any());
        then(notificationRepository).should(never()).updateReadById(any(), any(), any());
        then(syncService).shouldHaveNoInteractions();
    }

    @Test
    void 모두_읽음은_요청_시각까지_읽고_남은_안_읽은_수를_돌려준다() {
        LocalDateTime before = LocalDateTime.now();

        long unread = notificationService.readAll(EDITOR_ID);

        assertThat(unread).isZero();
        ArgumentCaptor<LocalDateTime> until = ArgumentCaptor.forClass(LocalDateTime.class);
        then(notificationRepository).should().updateReadUntil(eq(EDITOR_ID), eq(true), until.capture());
        assertThat(until.getValue()).isBetween(before, LocalDateTime.now());
        then(syncService).should().sendUnreadCount(EDITOR_ID, 0L);
    }

    // ===== 도우미 =====

    // 알림 한 행 (받는 사람 = 편집 참여자, 대상 VISIT·ID = 알림 ID)
    private static Notification row(Long id, Type type, Long tripId, boolean read, LocalDateTime createdAt) {
        return row(id, type, tripId, read, createdAt, EDITOR_ID);
    }

    private static Notification row(Long id, Type type, Long tripId, boolean read, LocalDateTime createdAt,
                                    Long receiverId) {
        Notification n = Notification.create(receiverId, type, TargetType.VISIT, id, tripId);
        ReflectionTestUtils.setField(n, "notificationId", id);
        ReflectionTestUtils.setField(n, "isRead", read);
        ReflectionTestUtils.setField(n, "createdAt", createdAt);
        return n;
    }

    private static void assertError(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(code);
    }

    // 소유자 1, 편집 2, 조회 3 (참여 순)
    private void givenParticipants() {
        given(tripMemberRepository.findParticipants(TRIP_ID, Member.Status.ACTIVE)).willReturn(List.of(
                participant(OWNER_ID, Role.OWNER), participant(EDITOR_ID, Role.EDITOR), participant(VIEWER_ID, Role.VIEWER)));
    }

    private static ParticipantResponse participant(Long memberId, Role role) {
        return new ParticipantResponse(memberId, "회원" + memberId, role);
    }

    private void givenMember(Long memberId, boolean active) {
        Member member = mock(Member.class);
        given(member.isActive()).willReturn(active);
        given(memberRepository.findById(memberId)).willReturn(Optional.of(member));
    }

    private List<Notification> savedNotifications(int count) {
        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        then(notificationRepository).should(times(count)).save(captor.capture());
        return captor.getAllValues();
    }
}
