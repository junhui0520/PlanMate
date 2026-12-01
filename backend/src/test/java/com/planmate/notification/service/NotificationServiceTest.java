package com.planmate.notification.service;

import com.planmate.collab.service.SyncService;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.notification.entity.Notification;
import com.planmate.notification.entity.Notification.TargetType;
import com.planmate.notification.entity.Notification.Type;
import com.planmate.notification.repository.NotificationRepository;
import com.planmate.notification.service.NotificationService.UnreadTarget;
import com.planmate.participant.dto.ParticipantResponse;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.participant.repository.TripMemberRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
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
    void 받는_사람마다_30일_안의_안_읽은_수를_배지로_보낸다() {
        givenParticipants();
        given(notificationRepository.countUnreadSince(eq(EDITOR_ID), any())).willReturn(5L);
        given(notificationRepository.countUnreadSince(eq(VIEWER_ID), any())).willReturn(1L);
        LocalDateTime before = LocalDateTime.now();

        // 같은 사람에게 대상이 2개여도 배지는 한 번
        notificationService.notifyScheduleChanged(TRIP_ID, OWNER_ID, TargetType.VISIT, List.of(301L, 302L));

        then(syncService).should().sendUnreadCount(EDITOR_ID, 5L);
        then(syncService).should().sendUnreadCount(VIEWER_ID, 1L);
        then(syncService).should(times(2)).sendUnreadCount(anyLong(), anyLong());
        ArgumentCaptor<LocalDateTime> since = ArgumentCaptor.forClass(LocalDateTime.class);
        then(notificationRepository).should().countUnreadSince(eq(EDITOR_ID), since.capture());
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
        given(notificationRepository.findUnreadInTripSince(eq(EDITOR_ID), eq(TRIP_ID), eq(Type.SCHEDULE_CHANGED), any()))
                .willReturn(List.of(visit, candidate));
        LocalDateTime before = LocalDateTime.now();

        List<UnreadTarget> targets = notificationService.findUnreadScheduleChanges(EDITOR_ID, TRIP_ID);

        assertThat(targets).containsExactly(new UnreadTarget(TargetType.VISIT, 301L),
                new UnreadTarget(TargetType.CANDIDATE, 7L));
        ArgumentCaptor<LocalDateTime> since = ArgumentCaptor.forClass(LocalDateTime.class);
        then(notificationRepository).should()
                .findUnreadInTripSince(eq(EDITOR_ID), eq(TRIP_ID), eq(Type.SCHEDULE_CHANGED), since.capture());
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

    // ===== 도우미 =====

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
