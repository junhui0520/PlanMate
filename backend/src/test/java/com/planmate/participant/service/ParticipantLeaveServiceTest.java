package com.planmate.participant.service;

import com.planmate.budget.service.BudgetService;
import com.planmate.checklist.service.ChecklistService;
import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.notification.service.NotificationService;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.repository.OwnershipTransferRepository;
import com.planmate.participant.repository.TripMemberRepository;
import com.planmate.route.service.PersonalTransferService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** COL-04-01 나가기·COL-04-02 내보내기·TRP-05-03 복원 개인 자료 삭제 (DB 없이) */
@ExtendWith(MockitoExtension.class)
class ParticipantLeaveServiceTest {

    private static final Long TRIP_ID = 10L;
    private static final Long OWNER_ID = 1L;
    private static final Long MEMBER_ID = 7L;

    @Mock private TripMemberRepository tripMemberRepository;
    @Mock private OwnershipTransferRepository ownershipTransferRepository;
    @Mock private MemberRepository memberRepository;
    @Mock private TripAccessChecker tripAccessChecker;
    @Mock private ChecklistService checklistService;
    @Mock private BudgetService budgetService;
    @Mock private PersonalTransferService personalTransferService;
    @Mock private SyncService syncService;
    @Mock private NotificationService notificationService;

    @InjectMocks
    private ParticipantLeaveService participantLeaveService;

    // ===== COL-04-01 나가기

    @Test
    void 나가기는_개인_자료_3종을_지운_뒤_참여_행을_지우고_연결을_끊는다() {
        TripMember me = tripMember(MEMBER_ID, TripMember.Role.EDITOR);
        given(tripAccessChecker.requireParticipant(TRIP_ID, MEMBER_ID)).willReturn(TripMember.Role.EDITOR);
        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(TRIP_ID, MEMBER_ID)).willReturn(Optional.of(me));

        participantLeaveService.leave(TRIP_ID, MEMBER_ID);

        InOrder order = inOrder(checklistService, budgetService, personalTransferService, tripMemberRepository,
                ownershipTransferRepository, syncService);
        order.verify(checklistService).deletePersonalItems(TRIP_ID, MEMBER_ID);
        order.verify(budgetService).deletePersonalItems(TRIP_ID, MEMBER_ID);
        order.verify(personalTransferService).deleteForMember(TRIP_ID, MEMBER_ID);
        order.verify(tripMemberRepository).delete(me);
        // COL-05-03 참여 상실: 이 회원이 요청자·대상자인 대기 소유권 이전 무효 (요청 행은 마지막)
        order.verify(ownershipTransferRepository).invalidatePendingOf(eq(TRIP_ID), eq(MEMBER_ID), any());
        order.verify(syncService).disconnectFromTrip(TRIP_ID, MEMBER_ID);
        order.verify(syncService).publishTripChange(TRIP_ID, ChangeType.TRIP_INFO, List.of(TRIP_ID), MEMBER_ID); // 남은 참여자 화면 다시 읽기
        verifyNoInteractions(notificationService); // 나가기는 알림 없음
        // 내 행만 잠근다 (소유자 행은 잠그지 않음)
        verify(tripMemberRepository, never()).findByTripIdAndRoleForUpdate(any(), any());
    }

    @Test
    void 소유자는_나갈_수_없다_OWNER_CANNOT_LEAVE() {
        given(tripAccessChecker.requireParticipant(TRIP_ID, OWNER_ID)).willReturn(TripMember.Role.OWNER);

        assertThatThrownBy(() -> participantLeaveService.leave(TRIP_ID, OWNER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.OWNER_CANNOT_LEAVE);
        verifyNoInteractions(checklistService, budgetService, personalTransferService, syncService);
    }

    @Test
    void 잠그는_사이_소유권을_받았으면_나갈_수_없다() {
        given(tripAccessChecker.requireParticipant(TRIP_ID, MEMBER_ID)).willReturn(TripMember.Role.EDITOR);
        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(TRIP_ID, MEMBER_ID))
                .willReturn(Optional.of(tripMember(MEMBER_ID, TripMember.Role.OWNER)));

        assertThatThrownBy(() -> participantLeaveService.leave(TRIP_ID, MEMBER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.OWNER_CANNOT_LEAVE);
        verify(tripMemberRepository, never()).delete(any());
    }

    @Test
    void 참여자가_아니면_나가기도_RESOURCE_NOT_ACCESSIBLE() {
        given(tripAccessChecker.requireParticipant(TRIP_ID, MEMBER_ID))
                .willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        assertThatThrownBy(() -> participantLeaveService.leave(TRIP_ID, MEMBER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        verifyNoInteractions(checklistService, budgetService, personalTransferService);
    }

    // ===== COL-04-02 내보내기

    @Test
    void 내보내기는_소유자_행_다음_대상_행을_잠그고_개인_자료와_행을_지운_뒤_대상에게_알린다() {
        TripMember target = tripMember(MEMBER_ID, TripMember.Role.VIEWER);
        givenOwnerLocked();
        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(TRIP_ID, MEMBER_ID)).willReturn(Optional.of(target));
        given(memberRepository.findById(MEMBER_ID)).willReturn(Optional.of(member(Member.Status.ACTIVE)));

        participantLeaveService.kick(TRIP_ID, MEMBER_ID, OWNER_ID);

        verify(tripAccessChecker).requireOwner(TRIP_ID, OWNER_ID, ErrorCode.KICK_OWNER_ONLY);
        InOrder order = inOrder(tripMemberRepository, checklistService, budgetService, personalTransferService,
                syncService, notificationService);
        order.verify(tripMemberRepository).findByTripIdAndRoleForUpdate(TRIP_ID, TripMember.Role.OWNER);
        order.verify(tripMemberRepository).findByTripIdAndMemberIdForUpdate(TRIP_ID, MEMBER_ID);
        order.verify(checklistService).deletePersonalItems(TRIP_ID, MEMBER_ID);
        order.verify(budgetService).deletePersonalItems(TRIP_ID, MEMBER_ID);
        order.verify(personalTransferService).deleteForMember(TRIP_ID, MEMBER_ID);
        order.verify(tripMemberRepository).delete(target);
        order.verify(syncService).disconnectFromTrip(TRIP_ID, MEMBER_ID);
        order.verify(syncService).publishTripChange(TRIP_ID, ChangeType.TRIP_INFO, List.of(TRIP_ID), MEMBER_ID); // savedBy = 나간 회원
        order.verify(notificationService).notifyKicked(TRIP_ID, MEMBER_ID);
        verify(ownershipTransferRepository).invalidatePendingOf(eq(TRIP_ID), eq(MEMBER_ID), any());
    }

    @Test
    void 소유자가_아니면_KICK_OWNER_ONLY() {
        willThrow(new BusinessException(ErrorCode.KICK_OWNER_ONLY))
                .given(tripAccessChecker).requireOwner(TRIP_ID, 2L, ErrorCode.KICK_OWNER_ONLY);

        assertThatThrownBy(() -> participantLeaveService.kick(TRIP_ID, MEMBER_ID, 2L))
                .extracting("errorCode").isEqualTo(ErrorCode.KICK_OWNER_ONLY);
        verify(tripMemberRepository, never()).findByTripIdAndMemberIdForUpdate(any(), any());
    }

    @Test
    void 잠그는_사이_소유권이_넘어갔으면_KICK_OWNER_ONLY() {
        given(tripMemberRepository.findByTripIdAndRoleForUpdate(TRIP_ID, TripMember.Role.OWNER))
                .willReturn(Optional.of(tripMember(9L, TripMember.Role.OWNER)));

        assertThatThrownBy(() -> participantLeaveService.kick(TRIP_ID, MEMBER_ID, OWNER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.KICK_OWNER_ONLY);
    }

    @Test
    void 소유자_자신은_내보낼_수_없다_OWNER_CANNOT_LEAVE() {
        assertThatThrownBy(() -> participantLeaveService.kick(TRIP_ID, OWNER_ID, OWNER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.OWNER_CANNOT_LEAVE);
        verify(tripMemberRepository, never()).findByTripIdAndRoleForUpdate(any(), any());
    }

    @Test
    void 대상이_이미_없거나_탈퇴_처리_중이면_PARTICIPANT_ALREADY_LEFT() {
        givenOwnerLocked();
        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());
        assertThatThrownBy(() -> participantLeaveService.kick(TRIP_ID, MEMBER_ID, OWNER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.PARTICIPANT_ALREADY_LEFT);

        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(TRIP_ID, 8L))
                .willReturn(Optional.of(tripMember(8L, TripMember.Role.VIEWER)));
        given(memberRepository.findById(8L)).willReturn(Optional.of(member(Member.Status.WITHDRAWN)));
        assertThatThrownBy(() -> participantLeaveService.kick(TRIP_ID, 8L, OWNER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.PARTICIPANT_ALREADY_LEFT);

        verify(tripMemberRepository, never()).delete(any());
        verifyNoInteractions(checklistService, budgetService, personalTransferService, notificationService);
    }

    @Test
    void 개인_자료_삭제가_실패하면_예외를_그대로_올려_전부_되돌린다() {
        TripMember target = tripMember(MEMBER_ID, TripMember.Role.EDITOR);
        givenOwnerLocked();
        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(TRIP_ID, MEMBER_ID)).willReturn(Optional.of(target));
        given(memberRepository.findById(MEMBER_ID)).willReturn(Optional.of(member(Member.Status.ACTIVE)));
        given(budgetService.deletePersonalItems(TRIP_ID, MEMBER_ID)).willThrow(new IllegalStateException("DB 오류"));

        assertThatThrownBy(() -> participantLeaveService.kick(TRIP_ID, MEMBER_ID, OWNER_ID))
                .isInstanceOf(IllegalStateException.class);
        verify(tripMemberRepository, never()).delete(any());
        verifyNoInteractions(syncService, notificationService);
    }

    // ===== TRP-05-03 복원

    @Test
    void 복원_때_소유자를_뺀_참여자마다_개인_자료를_지운다() {
        given(tripMemberRepository.findByTripIdAndRoleNot(TRIP_ID, TripMember.Role.OWNER))
                .willReturn(List.of(tripMember(7L, TripMember.Role.EDITOR), tripMember(8L, TripMember.Role.VIEWER)));

        assertThat(participantLeaveService.deletePersonalDataExceptOwner(TRIP_ID)).isEqualTo(2);

        for (Long memberId : List.of(7L, 8L)) {
            verify(checklistService).deletePersonalItems(TRIP_ID, memberId);
            verify(budgetService).deletePersonalItems(TRIP_ID, memberId);
            verify(personalTransferService).deleteForMember(TRIP_ID, memberId);
        }
        verify(tripMemberRepository, never()).delete(any()); // 행 삭제는 ParticipantService ⑤가 한다
        verifyNoInteractions(syncService); // 휴지통 이동 때 이미 끊김
    }

    @Test
    void 트랜잭션_조건() throws NoSuchMethodException {
        assertThat(tx("leave", Long.class, Long.class).propagation()).isEqualTo(Propagation.REQUIRED);
        assertThat(tx("kick", Long.class, Long.class, Long.class).propagation()).isEqualTo(Propagation.REQUIRED);
        assertThat(tx("deletePersonalDataExceptOwner", Long.class).propagation()).isEqualTo(Propagation.MANDATORY);
    }

    private static Transactional tx(String name, Class<?>... types) throws NoSuchMethodException {
        Transactional tx = ParticipantLeaveService.class.getMethod(name, types).getAnnotation(Transactional.class);
        assertThat(tx).as(name).isNotNull();
        return tx;
    }

    private void givenOwnerLocked() {
        given(tripMemberRepository.findByTripIdAndRoleForUpdate(TRIP_ID, TripMember.Role.OWNER))
                .willReturn(Optional.of(tripMember(OWNER_ID, TripMember.Role.OWNER)));
    }

    // ===== ACC-06-03 탈퇴 2주 뒤 정리

    @Test
    void 탈퇴_정리_참여_끊기는_개인_자료_3종_뒤_참여_행만_지우고_알림_연결종료_이전무효는_없다() {
        TripMember me = tripMember(MEMBER_ID, TripMember.Role.EDITOR);
        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(TRIP_ID, MEMBER_ID)).willReturn(Optional.of(me));

        assertThat(participantLeaveService.endParticipationForWithdrawalCleanup(TRIP_ID, MEMBER_ID)).isEqualTo(1);

        InOrder order = inOrder(checklistService, budgetService, personalTransferService, tripMemberRepository);
        order.verify(checklistService).deletePersonalItems(TRIP_ID, MEMBER_ID);
        order.verify(budgetService).deletePersonalItems(TRIP_ID, MEMBER_ID);
        order.verify(personalTransferService).deleteForMember(TRIP_ID, MEMBER_ID);
        order.verify(tripMemberRepository).delete(me);
        order.verify(tripMemberRepository).flush();
        verifyNoInteractions(syncService, notificationService, ownershipTransferRepository, tripAccessChecker);
    }

    @Test
    void 탈퇴_정리_참여_끊기는_소유자_행이거나_이미_없으면_아무것도_지우지_않는다() {
        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(TRIP_ID, OWNER_ID))
                .willReturn(Optional.of(tripMember(OWNER_ID, TripMember.Role.OWNER)));
        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());

        assertThat(participantLeaveService.endParticipationForWithdrawalCleanup(TRIP_ID, OWNER_ID)).isZero();
        assertThat(participantLeaveService.endParticipationForWithdrawalCleanup(TRIP_ID, MEMBER_ID)).isZero();
        verify(tripMemberRepository, never()).delete(any());
        verifyNoInteractions(checklistService, budgetService, personalTransferService);
    }

    @Test
    void 탈퇴_정리_참여_끊기는_부르는_쪽_트랜잭션_안에서만() throws NoSuchMethodException {
        org.springframework.transaction.annotation.Transactional tx = ParticipantLeaveService.class
                .getMethod("endParticipationForWithdrawalCleanup", Long.class, Long.class)
                .getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        assertThat(tx.propagation()).isEqualTo(org.springframework.transaction.annotation.Propagation.MANDATORY);
    }

    private static TripMember tripMember(Long memberId, TripMember.Role role) {
        TripMember tripMember = TripMember.createOwner(TRIP_ID, memberId);
        ReflectionTestUtils.setField(tripMember, "role", role);
        return tripMember;
    }

    private static Member member(Member.Status status) {
        Member member = Member.createEmailMember("여행자", "user@example.com", "{bcrypt}hash");
        ReflectionTestUtils.setField(member, "status", status);
        return member;
    }
}
