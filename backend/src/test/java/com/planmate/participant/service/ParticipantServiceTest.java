package com.planmate.participant.service;

import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.notification.service.NotificationService;
import com.planmate.participant.dto.ParticipantListResponse;
import com.planmate.participant.dto.ParticipantResponse;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.repository.OwnershipTransferRepository;
import com.planmate.participant.repository.TripInviteRepository;
import com.planmate.participant.repository.TripMemberRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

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

/** ParticipantService 다른 파트 연동 함수 (TRP-01-03·02-01·02-02·05-03·05-04, COL-03-01, DB 없이) */
@ExtendWith(MockitoExtension.class)
class ParticipantServiceTest {

    @Mock
    private TripMemberRepository tripMemberRepository;

    @Mock
    private MemberRepository memberRepository;

    @Mock
    private TripInviteRepository tripInviteRepository;

    @Mock
    private OwnershipTransferRepository ownershipTransferRepository;

    @Mock
    private TripAccessChecker tripAccessChecker;

    @Mock
    private NotificationService notificationService;

    @Mock
    private SyncService syncService;

    @Mock
    private ObjectProvider<ParticipantLeaveService> participantLeaveServiceProvider;

    @Mock
    private ParticipantLeaveService participantLeaveService;

    @InjectMocks
    private ParticipantService participantService;

    // ===== a) addOwner (TRP-01-03)

    @Test
    void addOwner_소유자_행을_저장한다() {
        given(tripMemberRepository.existsByTripIdAndRole(10L, TripMember.Role.OWNER)).willReturn(false);

        participantService.addOwner(10L, 1L);

        ArgumentCaptor<TripMember> captor = ArgumentCaptor.forClass(TripMember.class);
        verify(tripMemberRepository).saveAndFlush(captor.capture());
        TripMember saved = captor.getValue();
        assertThat(saved.getTripId()).isEqualTo(10L);
        assertThat(saved.getMemberId()).isEqualTo(1L);
        assertThat(saved.getRole()).isEqualTo(TripMember.Role.OWNER);
    }

    @Test
    void addOwner_이미_소유자가_있으면_저장하지_않고_IllegalStateException() {
        given(tripMemberRepository.existsByTripIdAndRole(10L, TripMember.Role.OWNER)).willReturn(true);

        assertThatThrownBy(() -> participantService.addOwner(10L, 1L))
                .isInstanceOf(IllegalStateException.class);
        verify(tripMemberRepository, never()).saveAndFlush(any());
    }

    // ===== b) lockForTripCount (TRP-01-03·05-03, COL-02-02)

    @Test
    void lockForTripCount_정상_회원은_잠금_조회만_한다() {
        given(memberRepository.findByIdForUpdate(1L)).willReturn(Optional.of(member(Member.Status.ACTIVE)));

        participantService.lockForTripCount(1L);

        verify(memberRepository).findByIdForUpdate(1L);
    }

    @Test
    void lockForTripCount_회원이_없으면_LOGIN_REQUIRED() {
        given(memberRepository.findByIdForUpdate(1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> participantService.lockForTripCount(1L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.LOGIN_REQUIRED);
    }

    @Test
    void lockForTripCount_탈퇴_처리_중이면_ACCOUNT_UNAVAILABLE() {
        given(memberRepository.findByIdForUpdate(1L)).willReturn(Optional.of(member(Member.Status.WITHDRAWN)));

        assertThatThrownBy(() -> participantService.lockForTripCount(1L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.ACCOUNT_UNAVAILABLE);
    }

    // ===== c) findMyTripRoles (TRP-01-01·02-01·02-03·05-02)

    @Test
    void findMyTripRoles_참여_관계를_여행ID_역할_Map으로() {
        given(tripMemberRepository.findByMemberId(1L)).willReturn(List.of(
                tripMember(10L, 1L, TripMember.Role.OWNER),
                tripMember(20L, 1L, TripMember.Role.EDITOR)));

        Map<Long, TripMember.Role> roles = participantService.findMyTripRoles(1L);

        assertThat(roles).containsExactlyInAnyOrderEntriesOf(Map.of(
                10L, TripMember.Role.OWNER,
                20L, TripMember.Role.EDITOR));
        assertThatThrownBy(() -> roles.put(30L, TripMember.Role.VIEWER))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void findMyTripRoles_참여_관계가_없으면_빈_Map() {
        given(tripMemberRepository.findByMemberId(1L)).willReturn(List.of());

        assertThat(participantService.findMyTripRoles(1L)).isEmpty();
    }

    @Test
    void findMyTripRoles_memberId가_null이면_빈_Map이고_저장소를_부르지_않는다() {
        assertThat(participantService.findMyTripRoles(null)).isEmpty();
        verifyNoInteractions(tripMemberRepository);
    }

    // ===== d) findRole (TRP-02-02)

    @Test
    void findRole_참여_중이면_역할() {
        given(tripMemberRepository.findByTripIdAndMemberId(10L, 1L))
                .willReturn(Optional.of(tripMember(10L, 1L, TripMember.Role.VIEWER)));

        assertThat(participantService.findRole(10L, 1L)).contains(TripMember.Role.VIEWER);
    }

    @Test
    void findRole_참여_중이_아니면_빈_값() {
        given(tripMemberRepository.findByTripIdAndMemberId(10L, 1L)).willReturn(Optional.empty());

        assertThat(participantService.findRole(10L, 1L)).isEmpty();
    }

    @Test
    void findRole_null이면_빈_값이고_저장소를_부르지_않는다() {
        assertThat(participantService.findRole(null, 1L)).isEmpty();
        assertThat(participantService.findRole(10L, null)).isEmpty();
        verifyNoInteractions(tripMemberRepository);
    }

    // ===== e) deleteParticipantsExceptOwner (TRP-05-03)

    @Test
    void deleteParticipantsExceptOwner_OWNER를_빼고_지운_수를_그대로_돌려준다() {
        given(participantLeaveServiceProvider.getObject()).willReturn(participantLeaveService);
        given(tripMemberRepository.deleteByTripIdAndRoleNot(10L, TripMember.Role.OWNER)).willReturn(2);

        assertThat(participantService.deleteParticipantsExceptOwner(10L)).isEqualTo(2);
        verify(tripMemberRepository).deleteByTripIdAndRoleNot(10L, TripMember.Role.OWNER);
    }

    @Test
    void deleteParticipantsExceptOwner_복원하면_휴지통_전_초대_링크도_지운다() {
        given(participantLeaveServiceProvider.getObject()).willReturn(participantLeaveService);

        participantService.deleteParticipantsExceptOwner(10L);

        verify(tripInviteRepository).deleteByTripId(10L); // COL-01-02 복원해도 되살리지 않음
    }

    @Test
    void deleteParticipantsExceptOwner_빠지는_참여자의_개인_자료를_행보다_먼저_지운다() {
        given(participantLeaveServiceProvider.getObject()).willReturn(participantLeaveService);

        participantService.deleteParticipantsExceptOwner(10L);

        // A-U03: 개인 경비·개인 체크리스트·개인 출발 정보 → 그다음 참여 행
        InOrder order = inOrder(participantLeaveService, tripMemberRepository, ownershipTransferRepository);
        order.verify(participantLeaveService).deletePersonalDataExceptOwner(10L);
        order.verify(tripMemberRepository).deleteByTripIdAndRoleNot(10L, TripMember.Role.OWNER);
        // COL-05-03 복원 때 남은 대기 소유권 이전은 무효
        order.verify(ownershipTransferRepository).invalidateAllPending(eq(10L), any());
    }

    // ===== f) findTripIdsOwnedByWithdrawnMembers (TRP-05-04)

    @Test
    void findTripIdsOwnedByWithdrawnMembers_OWNER_WITHDRAWN으로_조회해_Set으로() {
        given(tripMemberRepository.findTripIdsByRoleAndMemberStatus(TripMember.Role.OWNER, Member.Status.WITHDRAWN))
                .willReturn(List.of(10L, 20L, 10L));

        Set<Long> tripIds = participantService.findTripIdsOwnedByWithdrawnMembers();

        assertThat(tripIds).containsExactlyInAnyOrder(10L, 20L);
    }

    // ===== g) findParticipants (COL-03-01)

    @Test
    void findParticipants_ACTIVE로_조회하고_소유자_편집_조회_순_같은_역할은_참여_순() {
        // 저장소는 참여 순(TRIP_MEMBER_ID)으로 준다
        given(tripMemberRepository.findParticipants(10L, Member.Status.ACTIVE)).willReturn(List.of(
                new ParticipantResponse(4L, "조회1", TripMember.Role.VIEWER),
                new ParticipantResponse(2L, "편집1", TripMember.Role.EDITOR),
                new ParticipantResponse(1L, "소유자", TripMember.Role.OWNER),
                new ParticipantResponse(5L, "조회2", TripMember.Role.VIEWER),
                new ParticipantResponse(3L, "편집2", TripMember.Role.EDITOR)));

        List<ParticipantResponse> result = participantService.findParticipants(10L);

        assertThat(result).extracting(ParticipantResponse::memberId).containsExactly(1L, 2L, 3L, 4L, 5L);
        assertThat(result).extracting(ParticipantResponse::nickname)
                .containsExactly("소유자", "편집1", "편집2", "조회1", "조회2");
        verify(tripMemberRepository).findParticipants(10L, Member.Status.ACTIVE);
    }

    @Test
    void findParticipants_tripId가_null이면_빈_목록이고_저장소를_부르지_않는다() {
        assertThat(participantService.findParticipants(null)).isEmpty();
        verifyNoInteractions(tripMemberRepository);
    }

    // ===== g-2) findParticipantList (COL-03-01 화면)

    @Test
    void findParticipantList_참여자_확인_뒤_역할_순_본인_표시() {
        given(tripMemberRepository.findParticipants(10L, Member.Status.ACTIVE)).willReturn(List.of(
                new ParticipantResponse(1L, "지은", TripMember.Role.OWNER),
                new ParticipantResponse(4L, "하늘", TripMember.Role.VIEWER),
                new ParticipantResponse(2L, "민수", TripMember.Role.EDITOR)));

        ParticipantListResponse result = participantService.findParticipantList(10L, 2L);

        verify(tripAccessChecker).requireParticipant(10L, 2L);
        assertThat(result.count()).isEqualTo(3);
        assertThat(result.participants()).extracting(ParticipantListResponse.Item::memberId).containsExactly(1L, 2L, 4L);
        assertThat(result.participants()).extracting(ParticipantListResponse.Item::me).containsExactly(false, true, false);
        // 같은 닉네임이 없으면 번호를 붙이지 않는다
        assertThat(result.participants()).extracting(ParticipantListResponse.Item::displayName)
                .containsExactly("지은", "민수", "하늘");
    }

    @Test
    void findParticipantList_같은_닉네임이_있을_때만_참여_순_번호를_붙인다() {
        // 참여 순: 지은(소유자) → 지은(조회) → 민수(편집) → 지은(편집)
        given(tripMemberRepository.findParticipants(10L, Member.Status.ACTIVE)).willReturn(List.of(
                new ParticipantResponse(1L, "지은", TripMember.Role.OWNER),
                new ParticipantResponse(3L, "지은", TripMember.Role.VIEWER),
                new ParticipantResponse(5L, "민수", TripMember.Role.EDITOR),
                new ParticipantResponse(6L, "지은", TripMember.Role.EDITOR)));

        ParticipantListResponse result = participantService.findParticipantList(10L, 1L);

        // 화면 순서는 역할 순(소유자 → 편집 → 조회), 번호는 참여 순
        assertThat(result.participants()).extracting(ParticipantListResponse.Item::displayName)
                .containsExactly("지은 (1)", "민수", "지은 (3)", "지은 (2)");
        assertThat(result.participants()).extracting(ParticipantListResponse.Item::nickname)
                .containsExactly("지은", "민수", "지은", "지은");
    }

    @Test
    void findParticipantList_참여자가_아니면_목록을_읽지_않는다() {
        given(tripAccessChecker.requireParticipant(10L, 9L))
                .willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        assertThatThrownBy(() -> participantService.findParticipantList(10L, 9L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        verify(tripMemberRepository, never()).findParticipants(any(), any());
    }

    // ===== g-3) changeRole (COL-03-02)

    @Test
    void changeRole_조회를_편집으로_바꾸고_대상_알림과_TRIP_INFO를_보낸다() {
        TripMember target = tripMember(10L, 7L, TripMember.Role.VIEWER);
        givenOwnerLocked(10L, 1L);
        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(10L, 7L)).willReturn(Optional.of(target));
        given(memberRepository.findById(7L)).willReturn(Optional.of(member(Member.Status.ACTIVE)));

        participantService.changeRole(10L, 7L, TripMember.Role.EDITOR, 1L);

        assertThat(target.getRole()).isEqualTo(TripMember.Role.EDITOR);
        verify(tripAccessChecker).requireOwner(10L, 1L, ErrorCode.PARTICIPANT_STATE_CHANGED);
        verify(notificationService).notifyRoleChanged(10L, 7L);
        verify(syncService).publishTripChange(10L, ChangeType.TRIP_INFO, List.of(10L), 1L);
        // 잠금 순서: 소유자 행 → 대상 행
        InOrder order = inOrder(tripMemberRepository);
        order.verify(tripMemberRepository).findByTripIdAndRoleForUpdate(10L, TripMember.Role.OWNER);
        order.verify(tripMemberRepository).findByTripIdAndMemberIdForUpdate(10L, 7L);
        // 편집이 되는 쪽은 대기 소유권 이전을 건드리지 않는다
        verifyNoInteractions(ownershipTransferRepository);
    }

    @Test
    void changeRole_편집에서_조회로_바뀌면_대상의_대기_소유권_이전을_무효로() {
        TripMember target = tripMember(10L, 7L, TripMember.Role.EDITOR);
        givenOwnerLocked(10L, 1L);
        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(10L, 7L)).willReturn(Optional.of(target));
        given(memberRepository.findById(7L)).willReturn(Optional.of(member(Member.Status.ACTIVE)));

        participantService.changeRole(10L, 7L, TripMember.Role.VIEWER, 1L);

        assertThat(target.getRole()).isEqualTo(TripMember.Role.VIEWER);
        // 잠금 순서: 소유자 행 → 대상 행 → (역할 저장) → 요청 행
        InOrder order = inOrder(tripMemberRepository, ownershipTransferRepository);
        order.verify(tripMemberRepository).findByTripIdAndMemberIdForUpdate(10L, 7L);
        order.verify(tripMemberRepository).flush();
        order.verify(ownershipTransferRepository).invalidatePendingOf(eq(10L), eq(7L), any());
    }

    @Test
    void changeRole_같은_역할이면_알림도_전파도_없다() {
        givenOwnerLocked(10L, 1L);
        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(10L, 7L))
                .willReturn(Optional.of(tripMember(10L, 7L, TripMember.Role.EDITOR)));
        given(memberRepository.findById(7L)).willReturn(Optional.of(member(Member.Status.ACTIVE)));

        participantService.changeRole(10L, 7L, TripMember.Role.EDITOR, 1L);

        verifyNoInteractions(notificationService, syncService);
    }

    @Test
    void changeRole_OWNER로_바꾸거나_소유자_자신이면_ROLE_OWNER_VIA_TRANSFER() {
        assertThatThrownBy(() -> participantService.changeRole(10L, 7L, TripMember.Role.OWNER, 1L))
                .extracting("errorCode").isEqualTo(ErrorCode.ROLE_OWNER_VIA_TRANSFER);
        assertThatThrownBy(() -> participantService.changeRole(10L, 1L, TripMember.Role.VIEWER, 1L))
                .extracting("errorCode").isEqualTo(ErrorCode.ROLE_OWNER_VIA_TRANSFER);
        verify(tripMemberRepository, never()).findByTripIdAndRoleForUpdate(any(), any());
    }

    @Test
    void changeRole_소유자가_아니면_PARTICIPANT_STATE_CHANGED() {
        willThrow(new BusinessException(ErrorCode.PARTICIPANT_STATE_CHANGED))
                .given(tripAccessChecker).requireOwner(10L, 2L, ErrorCode.PARTICIPANT_STATE_CHANGED);

        assertThatThrownBy(() -> participantService.changeRole(10L, 7L, TripMember.Role.EDITOR, 2L))
                .extracting("errorCode").isEqualTo(ErrorCode.PARTICIPANT_STATE_CHANGED);
        verify(tripMemberRepository, never()).findByTripIdAndMemberIdForUpdate(any(), any());
    }

    @Test
    void changeRole_잠그는_사이_소유권이_넘어갔으면_PARTICIPANT_STATE_CHANGED() {
        given(tripMemberRepository.findByTripIdAndRoleForUpdate(10L, TripMember.Role.OWNER))
                .willReturn(Optional.of(tripMember(10L, 9L, TripMember.Role.OWNER)));

        assertThatThrownBy(() -> participantService.changeRole(10L, 7L, TripMember.Role.EDITOR, 1L))
                .extracting("errorCode").isEqualTo(ErrorCode.PARTICIPANT_STATE_CHANGED);
    }

    @Test
    void changeRole_대상이_없거나_탈퇴_처리_중이면_PARTICIPANT_STATE_CHANGED() {
        givenOwnerLocked(10L, 1L);
        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(10L, 7L)).willReturn(Optional.empty());
        assertThatThrownBy(() -> participantService.changeRole(10L, 7L, TripMember.Role.EDITOR, 1L))
                .extracting("errorCode").isEqualTo(ErrorCode.PARTICIPANT_STATE_CHANGED);

        TripMember withdrawn = tripMember(10L, 8L, TripMember.Role.VIEWER);
        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(10L, 8L)).willReturn(Optional.of(withdrawn));
        given(memberRepository.findById(8L)).willReturn(Optional.of(member(Member.Status.WITHDRAWN)));
        assertThatThrownBy(() -> participantService.changeRole(10L, 8L, TripMember.Role.EDITOR, 1L))
                .extracting("errorCode").isEqualTo(ErrorCode.PARTICIPANT_STATE_CHANGED);
        assertThat(withdrawn.getRole()).isEqualTo(TripMember.Role.VIEWER);
        verifyNoInteractions(notificationService, syncService);
    }

    private void givenOwnerLocked(Long tripId, Long ownerId) {
        given(tripMemberRepository.findByTripIdAndRoleForUpdate(tripId, TripMember.Role.OWNER))
                .willReturn(Optional.of(tripMember(tripId, ownerId, TripMember.Role.OWNER)));
    }

    // ===== h) 트랜잭션 조건

    @Test
    void 저장_함수는_MANDATORY_조회_함수는_readOnly() throws NoSuchMethodException {
        assertMandatory("addOwner", Long.class, Long.class);
        assertMandatory("lockForTripCount", Long.class);
        assertMandatory("deleteParticipantsExceptOwner", Long.class);
        assertReadOnly("findMyTripRoles", Long.class);
        assertReadOnly("findRole", Long.class, Long.class);
        assertReadOnly("findTripIdsOwnedByWithdrawnMembers");
        assertReadOnly("findParticipants", Long.class);
        assertReadOnly("findParticipantList", Long.class, Long.class);
    }

    private static void assertMandatory(String name, Class<?>... types) throws NoSuchMethodException {
        Transactional tx = ParticipantService.class.getMethod(name, types).getAnnotation(Transactional.class);
        assertThat(tx).as(name).isNotNull();
        assertThat(tx.propagation()).as(name).isEqualTo(Propagation.MANDATORY);
    }

    private static void assertReadOnly(String name, Class<?>... types) throws NoSuchMethodException {
        Transactional tx = ParticipantService.class.getMethod(name, types).getAnnotation(Transactional.class);
        assertThat(tx).as(name).isNotNull();
        assertThat(tx.readOnly()).as(name).isTrue();
    }

    private static Member member(Member.Status status) {
        Member member = Member.createEmailMember("여행자", "user@example.com", "{bcrypt}hash");
        ReflectionTestUtils.setField(member, "memberId", 1L);
        ReflectionTestUtils.setField(member, "status", status);
        return member;
    }

    private static TripMember tripMember(Long tripId, Long memberId, TripMember.Role role) {
        TripMember tripMember = TripMember.createOwner(tripId, memberId);
        ReflectionTestUtils.setField(tripMember, "role", role);
        return tripMember;
    }
}
