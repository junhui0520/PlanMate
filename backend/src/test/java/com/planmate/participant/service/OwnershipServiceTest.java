package com.planmate.participant.service;

import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.security.TripStatusReader;
import com.planmate.community.service.PublicPostService;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.member.service.MemberService;
import com.planmate.participant.dto.OwnershipTransferResponse;
import com.planmate.participant.entity.OwnershipTransfer;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.repository.OwnershipTransferRepository;
import com.planmate.participant.repository.TripMemberRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** COL-05-01 요청·COL-05-02 수락·COL-05-03 취소·거절·만료·무효 (DB 없이) */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT) // 공통 준비(참여자·회원 상태)를 테스트마다 다 쓰지는 않는다
class OwnershipServiceTest {

    private static final Long TRIP_ID = 14L;
    private static final Long OWNER_ID = 1L;
    private static final Long EDITOR_ID = 7L;
    private static final Long REQUEST_ID = 50L;

    @Mock private OwnershipTransferRepository ownershipTransferRepository;
    @Mock private TripMemberRepository tripMemberRepository;
    @Mock private MemberRepository memberRepository;
    @Mock private MemberService memberService;
    @Mock private TripAccessChecker tripAccessChecker;
    @Mock private PublicPostService publicPostService;
    @Mock private SyncService syncService;
    @Mock private ParticipantService participantService;
    @Mock private TripStatusReader tripStatusReader;

    @InjectMocks
    private OwnershipService ownershipService;

    // ===== COL-05-01 요청

    @Test
    void 요청은_소유자_행_대상_행_요청_행_순서로_잠그고_48시간_대기를_만든다() {
        givenOwnerLocked(OWNER_ID);
        givenTargetLocked(EDITOR_ID, TripMember.Role.EDITOR);
        givenActive(OWNER_ID, EDITOR_ID);
        given(memberService.findNickname(EDITOR_ID)).willReturn(Optional.of("민수"));

        LocalDateTime before = LocalDateTime.now();
        OwnershipTransferResponse response = ownershipService.request(TRIP_ID, EDITOR_ID, OWNER_ID);

        verify(tripAccessChecker).requireOwner(TRIP_ID, OWNER_ID, ErrorCode.PARTICIPANT_STATE_CHANGED);
        ArgumentCaptor<OwnershipTransfer> saved = ArgumentCaptor.forClass(OwnershipTransfer.class);
        InOrder order = inOrder(participantService, tripMemberRepository, ownershipTransferRepository);
        order.verify(participantService).lockForTripCount(OWNER_ID); // ACC-06-03 요청자 회원 행이 맨 먼저
        order.verify(tripMemberRepository).findByTripIdAndRoleForUpdate(TRIP_ID, TripMember.Role.OWNER);
        order.verify(tripMemberRepository).findByTripIdAndMemberIdForUpdate(TRIP_ID, EDITOR_ID);
        order.verify(ownershipTransferRepository).findByTripIdAndStatusForUpdate(TRIP_ID, OwnershipTransfer.Status.PENDING);
        order.verify(ownershipTransferRepository).saveAndFlush(saved.capture());
        OwnershipTransfer created = saved.getValue();
        assertThat(created.getStatus()).isEqualTo(OwnershipTransfer.Status.PENDING);
        assertThat(created.getFromId()).isEqualTo(OWNER_ID);
        assertThat(created.getToId()).isEqualTo(EDITOR_ID);
        assertThat(created.getExpiresAt()).isBetween(before.plusHours(48), LocalDateTime.now().plusHours(48));
        assertThat(response.direction()).isEqualTo(OwnershipTransferResponse.Direction.SENT);
        assertThat(response.toNickname()).isEqualTo("민수");
        verifyNoInteractions(publicPostService, syncService); // 수락 전에는 소유자 그대로, 알림·전파 없음
    }

    @Test
    void 자기_자신_조회_종료_탈퇴_처리_중_대상이면_TRANSFER_EDITOR_ONLY() {
        assertThatThrownBy(() -> ownershipService.request(TRIP_ID, OWNER_ID, OWNER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.TRANSFER_EDITOR_ONLY);

        givenOwnerLocked(OWNER_ID);
        givenTargetLocked(EDITOR_ID, TripMember.Role.VIEWER);
        givenActive(EDITOR_ID);
        assertThatThrownBy(() -> ownershipService.request(TRIP_ID, EDITOR_ID, OWNER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.TRANSFER_EDITOR_ONLY);

        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(TRIP_ID, 8L)).willReturn(Optional.empty());
        assertThatThrownBy(() -> ownershipService.request(TRIP_ID, 8L, OWNER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.TRANSFER_EDITOR_ONLY);

        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(TRIP_ID, 9L))
                .willReturn(Optional.of(tripMember(9L, TripMember.Role.EDITOR)));
        given(memberRepository.findById(9L)).willReturn(Optional.of(member(Member.Status.WITHDRAWN)));
        assertThatThrownBy(() -> ownershipService.request(TRIP_ID, 9L, OWNER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.TRANSFER_EDITOR_ONLY);
        verify(ownershipTransferRepository, never()).saveAndFlush(any());
    }

    @Test
    void 소유자가_아니면_PARTICIPANT_STATE_CHANGED() {
        willThrow(new BusinessException(ErrorCode.PARTICIPANT_STATE_CHANGED))
                .given(tripAccessChecker).requireOwner(TRIP_ID, EDITOR_ID, ErrorCode.PARTICIPANT_STATE_CHANGED);

        assertThatThrownBy(() -> ownershipService.request(TRIP_ID, 8L, EDITOR_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.PARTICIPANT_STATE_CHANGED);
        verifyNoInteractions(ownershipTransferRepository);
    }

    @Test
    void 쓸_수_있는_대기가_있으면_TRANSFER_PENDING_EXISTS() {
        givenOwnerLocked(OWNER_ID);
        givenTargetLocked(EDITOR_ID, TripMember.Role.EDITOR);
        givenActive(OWNER_ID, EDITOR_ID);
        givenMembers(tripMember(OWNER_ID, TripMember.Role.OWNER), tripMember(EDITOR_ID, TripMember.Role.EDITOR));
        given(ownershipTransferRepository.findByTripIdAndStatusForUpdate(TRIP_ID, OwnershipTransfer.Status.PENDING))
                .willReturn(Optional.of(transfer(LocalDateTime.now().minusHours(1))));

        assertThatThrownBy(() -> ownershipService.request(TRIP_ID, EDITOR_ID, OWNER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.TRANSFER_PENDING_EXISTS);
        verify(ownershipTransferRepository, never()).saveAndFlush(any());
    }

    @Test
    void 지난_대기는_EXPIRED로_정리한_뒤_새_요청을_넣는다() {
        givenOwnerLocked(OWNER_ID);
        givenTargetLocked(EDITOR_ID, TripMember.Role.EDITOR);
        givenActive(OWNER_ID, EDITOR_ID);
        OwnershipTransfer old = transfer(LocalDateTime.now().minusHours(49));
        given(ownershipTransferRepository.findByTripIdAndStatusForUpdate(TRIP_ID, OwnershipTransfer.Status.PENDING))
                .willReturn(Optional.of(old));

        ownershipService.request(TRIP_ID, EDITOR_ID, OWNER_ID);

        assertThat(old.getStatus()).isEqualTo(OwnershipTransfer.Status.EXPIRED);
        assertThat(old.getResolvedAt()).isNotNull();
        InOrder order = inOrder(ownershipTransferRepository);
        order.verify(ownershipTransferRepository).flush();
        order.verify(ownershipTransferRepository).saveAndFlush(any());
    }

    @Test
    void 동시에_들어온_요청이_유일_인덱스에_막히면_TRANSFER_PENDING_EXISTS() {
        givenOwnerLocked(OWNER_ID);
        givenTargetLocked(EDITOR_ID, TripMember.Role.EDITOR);
        givenActive(OWNER_ID, EDITOR_ID);
        given(ownershipTransferRepository.saveAndFlush(any())).willThrow(new DataIntegrityViolationException("UQ"));

        assertThatThrownBy(() -> ownershipService.request(TRIP_ID, EDITOR_ID, OWNER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.TRANSFER_PENDING_EXISTS);
    }

    // ===== 지금 대기 요청

    @Test
    void 지금_요청은_요청자에게_SENT_대상자에게_RECEIVED_다른_참여자에게_null() {
        OwnershipTransfer pending = transfer(LocalDateTime.now().minusHours(1));
        given(ownershipTransferRepository.findByTripIdAndStatus(TRIP_ID, OwnershipTransfer.Status.PENDING))
                .willReturn(Optional.of(pending));
        givenMembers(tripMember(OWNER_ID, TripMember.Role.OWNER), tripMember(EDITOR_ID, TripMember.Role.EDITOR));
        givenActive(OWNER_ID, EDITOR_ID);
        given(memberService.findNickname(OWNER_ID)).willReturn(Optional.of("지은"));

        assertThat(ownershipService.findPending(TRIP_ID, OWNER_ID).direction())
                .isEqualTo(OwnershipTransferResponse.Direction.SENT);
        OwnershipTransferResponse received = ownershipService.findPending(TRIP_ID, EDITOR_ID);
        assertThat(received.direction()).isEqualTo(OwnershipTransferResponse.Direction.RECEIVED);
        assertThat(received.fromNickname()).isEqualTo("지은");
        assertThat(received.requestId()).isEqualTo(REQUEST_ID);
        assertThat(ownershipService.findPending(TRIP_ID, 9L)).isNull();
        verify(tripAccessChecker).requireParticipant(TRIP_ID, 9L);
    }

    @Test
    void 지났거나_역할이_바뀐_대기는_읽을_때_없음으로_보고_바꾸지_않는다() {
        OwnershipTransfer expired = transfer(LocalDateTime.now().minusHours(48));
        given(ownershipTransferRepository.findByTripIdAndStatus(TRIP_ID, OwnershipTransfer.Status.PENDING))
                .willReturn(Optional.of(expired));
        assertThat(ownershipService.findPending(TRIP_ID, EDITOR_ID)).isNull();
        assertThat(expired.getStatus()).isEqualTo(OwnershipTransfer.Status.PENDING);

        OwnershipTransfer roleLost = transfer(LocalDateTime.now().minusHours(1));
        given(ownershipTransferRepository.findByTripIdAndStatus(TRIP_ID, OwnershipTransfer.Status.PENDING))
                .willReturn(Optional.of(roleLost));
        givenMembers(tripMember(OWNER_ID, TripMember.Role.OWNER), tripMember(EDITOR_ID, TripMember.Role.VIEWER));
        givenActive(OWNER_ID, EDITOR_ID);
        assertThat(ownershipService.findPending(TRIP_ID, EDITOR_ID)).isNull();
    }

    @Test
    void 지금_요청은_트랜잭션_읽기_전용() throws NoSuchMethodException {
        Transactional tx = OwnershipService.class.getMethod("findPending", Long.class, Long.class)
                .getAnnotation(Transactional.class);
        assertThat(tx.readOnly()).isTrue();
    }

    // ===== COL-05-02 수락

    @Test
    void 수락은_옛_소유자를_먼저_편집으로_저장한_뒤_대상을_소유자로_바꾸고_게시물_작성자도_넘긴다() {
        TripMember owner = tripMember(OWNER_ID, TripMember.Role.OWNER);
        TripMember target = tripMember(EDITOR_ID, TripMember.Role.EDITOR);
        OwnershipTransfer pending = transfer(LocalDateTime.now().minusHours(1));
        givenAcceptLocks(owner, target, pending);
        givenActive(OWNER_ID, EDITOR_ID);
        // 저장(flush)할 때마다 두 사람 역할을 적어 둔다: OWNER가 2명인 순간이 저장되면 안 된다 (UQ_TRIP_MEMBER_02)
        List<String> flushed = new ArrayList<>();
        willAnswer(invocation -> flushed.add(owner.getRole() + "/" + target.getRole())).given(tripMemberRepository).flush();

        ownershipService.accept(REQUEST_ID, EDITOR_ID);

        assertThat(flushed).containsExactly("EDITOR/EDITOR", "EDITOR/OWNER");

        assertThat(owner.getRole()).isEqualTo(TripMember.Role.EDITOR);
        assertThat(target.getRole()).isEqualTo(TripMember.Role.OWNER);
        assertThat(pending.getStatus()).isEqualTo(OwnershipTransfer.Status.ACCEPTED);
        assertThat(pending.getResolvedAt()).isNotNull();
        InOrder order = inOrder(participantService, tripAccessChecker, tripMemberRepository, ownershipTransferRepository,
                publicPostService, syncService);
        order.verify(participantService).lockForTripCount(EDITOR_ID); // ACC-06-03 수락자 회원 행이 맨 먼저
        order.verify(tripAccessChecker).requireParticipant(TRIP_ID, EDITOR_ID);
        order.verify(tripMemberRepository).findByTripIdAndRoleForUpdate(TRIP_ID, TripMember.Role.OWNER);
        order.verify(tripMemberRepository).findByTripIdAndMemberIdForUpdate(TRIP_ID, EDITOR_ID);
        order.verify(ownershipTransferRepository).findByIdForUpdate(REQUEST_ID);
        order.verify(publicPostService).changeAuthor(TRIP_ID, EDITOR_ID);
        // 두 사람 모두의 열린 화면이 역할을 다시 읽게 savedBy 없이
        order.verify(syncService).publishTripChange(TRIP_ID, ChangeType.TRIP_INFO, List.of(TRIP_ID), null);
    }

    @Test
    void 수락_때_만료_취소면_TRANSFER_EXPIRED_수락_거절이면_ALREADY_RESOLVED_무효면_ROLE_CHANGED() {
        TripMember owner = tripMember(OWNER_ID, TripMember.Role.OWNER);
        TripMember target = tripMember(EDITOR_ID, TripMember.Role.EDITOR);
        givenActive(OWNER_ID, EDITOR_ID);

        assertAcceptFails(owner, target, transfer(LocalDateTime.now().minusHours(48)), ErrorCode.TRANSFER_EXPIRED);
        assertAcceptFails(owner, target, resolved(OwnershipTransfer.Status.CANCELED), ErrorCode.TRANSFER_EXPIRED);
        assertAcceptFails(owner, target, resolved(OwnershipTransfer.Status.EXPIRED), ErrorCode.TRANSFER_EXPIRED);
        assertAcceptFails(owner, target, resolved(OwnershipTransfer.Status.ACCEPTED), ErrorCode.TRANSFER_ALREADY_RESOLVED);
        assertAcceptFails(owner, target, resolved(OwnershipTransfer.Status.REJECTED), ErrorCode.TRANSFER_ALREADY_RESOLVED);
        assertAcceptFails(owner, target, resolved(OwnershipTransfer.Status.INVALID), ErrorCode.TRANSFER_ROLE_CHANGED);
        assertThat(owner.getRole()).isEqualTo(TripMember.Role.OWNER);
        verifyNoInteractions(publicPostService, syncService);
    }

    @Test
    void 수락_때_대상이_편집이_아니거나_소유자가_바뀌었거나_탈퇴_처리_중이면_TRANSFER_ROLE_CHANGED() {
        givenActive(OWNER_ID, EDITOR_ID);
        assertAcceptFails(tripMember(OWNER_ID, TripMember.Role.OWNER), tripMember(EDITOR_ID, TripMember.Role.VIEWER),
                transfer(LocalDateTime.now()), ErrorCode.TRANSFER_ROLE_CHANGED);
        assertAcceptFails(tripMember(9L, TripMember.Role.OWNER), tripMember(EDITOR_ID, TripMember.Role.EDITOR),
                transfer(LocalDateTime.now()), ErrorCode.TRANSFER_ROLE_CHANGED);

        given(memberRepository.findById(OWNER_ID)).willReturn(Optional.of(member(Member.Status.WITHDRAWN)));
        assertAcceptFails(tripMember(OWNER_ID, TripMember.Role.OWNER), tripMember(EDITOR_ID, TripMember.Role.EDITOR),
                transfer(LocalDateTime.now()), ErrorCode.TRANSFER_ROLE_CHANGED);
        verifyNoInteractions(publicPostService, syncService);
    }

    @Test
    void 대상자가_아니면_요청이_있는지도_알리지_않는다() {
        given(ownershipTransferRepository.findById(REQUEST_ID)).willReturn(Optional.of(transfer(LocalDateTime.now())));

        assertThatThrownBy(() -> ownershipService.accept(REQUEST_ID, OWNER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        assertThatThrownBy(() -> ownershipService.reject(REQUEST_ID, 9L))
                .extracting("errorCode").isEqualTo(ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        assertThatThrownBy(() -> ownershipService.cancel(REQUEST_ID, EDITOR_ID)) // 취소는 요청자만
                .extracting("errorCode").isEqualTo(ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        verify(tripMemberRepository, never()).findByTripIdAndRoleForUpdate(any(), any());
    }

    // ===== COL-05-03 거절·취소

    @Test
    void 거절은_대상자가_취소는_요청자가_요청_행만_잠그고_끝낸다() {
        OwnershipTransfer forReject = transfer(LocalDateTime.now().minusHours(1));
        givenMembers(tripMember(OWNER_ID, TripMember.Role.OWNER), tripMember(EDITOR_ID, TripMember.Role.EDITOR));
        givenActive(OWNER_ID, EDITOR_ID);
        given(ownershipTransferRepository.findById(REQUEST_ID)).willReturn(Optional.of(forReject));
        given(ownershipTransferRepository.findByIdForUpdate(REQUEST_ID)).willReturn(Optional.of(forReject));

        ownershipService.reject(REQUEST_ID, EDITOR_ID);
        assertThat(forReject.getStatus()).isEqualTo(OwnershipTransfer.Status.REJECTED);

        OwnershipTransfer forCancel = transfer(LocalDateTime.now().minusHours(1));
        given(ownershipTransferRepository.findById(REQUEST_ID)).willReturn(Optional.of(forCancel));
        given(ownershipTransferRepository.findByIdForUpdate(REQUEST_ID)).willReturn(Optional.of(forCancel));
        ownershipService.cancel(REQUEST_ID, OWNER_ID);
        assertThat(forCancel.getStatus()).isEqualTo(OwnershipTransfer.Status.CANCELED);

        verify(tripMemberRepository, never()).findByTripIdAndRoleForUpdate(any(), any());
        verify(tripMemberRepository, never()).findByTripIdAndMemberIdForUpdate(any(), any());
        verifyNoInteractions(publicPostService, syncService);
    }

    @Test
    void 거절_취소가_수락_만료와_겹치면_TRANSFER_ALREADY_RESOLVED() {
        givenMembers(tripMember(OWNER_ID, TripMember.Role.OWNER), tripMember(EDITOR_ID, TripMember.Role.EDITOR));
        givenActive(OWNER_ID, EDITOR_ID);
        for (OwnershipTransfer t : List.of(resolved(OwnershipTransfer.Status.ACCEPTED),
                resolved(OwnershipTransfer.Status.REJECTED), transfer(LocalDateTime.now().minusHours(48)))) {
            given(ownershipTransferRepository.findById(REQUEST_ID)).willReturn(Optional.of(t));
            given(ownershipTransferRepository.findByIdForUpdate(REQUEST_ID)).willReturn(Optional.of(t));
            assertThatThrownBy(() -> ownershipService.cancel(REQUEST_ID, OWNER_ID))
                    .extracting("errorCode").isEqualTo(ErrorCode.TRANSFER_ALREADY_RESOLVED);
            assertThatThrownBy(() -> ownershipService.reject(REQUEST_ID, EDITOR_ID))
                    .extracting("errorCode").isEqualTo(ErrorCode.TRANSFER_ALREADY_RESOLVED);
        }
    }

    // ===== ACC-06 탈퇴용

    @Test
    void 탈퇴_중인_요청자는_요청하지_못하고_탈퇴_회원에게는_요청할_수_없다() {
        willThrow(new BusinessException(ErrorCode.ACCOUNT_UNAVAILABLE)).given(participantService).lockForTripCount(OWNER_ID);
        assertThatThrownBy(() -> ownershipService.request(TRIP_ID, EDITOR_ID, OWNER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.ACCOUNT_UNAVAILABLE);
        verifyNoInteractions(ownershipTransferRepository);
    }

    @Test
    void 보낸_쓸_수_있는_대기_요청만_여행별로_준다() {
        OwnershipTransfer usable = transfer(LocalDateTime.now().minusHours(1));
        OwnershipTransfer onTrashed = OwnershipTransfer.create(15L, OWNER_ID, EDITOR_ID, LocalDateTime.now().minusHours(1));
        OwnershipTransfer expired = OwnershipTransfer.create(16L, OWNER_ID, EDITOR_ID, LocalDateTime.now().minusHours(49));
        given(ownershipTransferRepository.findByFromIdAndStatus(OWNER_ID, OwnershipTransfer.Status.PENDING))
                .willReturn(List.of(usable, onTrashed, expired));
        given(tripStatusReader.findStatus(TRIP_ID)).willReturn(Optional.of(TripStatusReader.TripStatus.ACTIVE));
        given(tripStatusReader.findStatus(15L)).willReturn(Optional.of(TripStatusReader.TripStatus.TRASHED));
        given(tripStatusReader.findStatus(16L)).willReturn(Optional.of(TripStatusReader.TripStatus.ACTIVE));
        givenMembers(tripMember(OWNER_ID, TripMember.Role.OWNER), tripMember(EDITOR_ID, TripMember.Role.EDITOR));
        givenActive(OWNER_ID, EDITOR_ID);

        assertThat(ownershipService.findUsableSentBy(OWNER_ID)).containsOnlyKeys(TRIP_ID);
    }

    // ===== 준비

    private void assertAcceptFails(TripMember owner, TripMember target, OwnershipTransfer transfer, ErrorCode expected) {
        givenAcceptLocks(owner, target, transfer);
        assertThatThrownBy(() -> ownershipService.accept(REQUEST_ID, EDITOR_ID))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(expected);
    }

    private void givenAcceptLocks(TripMember owner, TripMember target, OwnershipTransfer transfer) {
        given(ownershipTransferRepository.findById(REQUEST_ID)).willReturn(Optional.of(transfer));
        given(tripMemberRepository.findByTripIdAndRoleForUpdate(TRIP_ID, TripMember.Role.OWNER)).willReturn(Optional.of(owner));
        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(TRIP_ID, EDITOR_ID)).willReturn(Optional.of(target));
        given(ownershipTransferRepository.findByIdForUpdate(REQUEST_ID)).willReturn(Optional.of(transfer));
    }

    private void givenOwnerLocked(Long ownerId) {
        given(tripMemberRepository.findByTripIdAndRoleForUpdate(TRIP_ID, TripMember.Role.OWNER))
                .willReturn(Optional.of(tripMember(ownerId, TripMember.Role.OWNER)));
    }

    private void givenTargetLocked(Long memberId, TripMember.Role role) {
        given(tripMemberRepository.findByTripIdAndMemberIdForUpdate(TRIP_ID, memberId))
                .willReturn(Optional.of(tripMember(memberId, role)));
    }

    private void givenMembers(TripMember... members) {
        for (TripMember m : members) {
            given(tripMemberRepository.findByTripIdAndMemberId(TRIP_ID, m.getMemberId())).willReturn(Optional.of(m));
        }
    }

    private void givenActive(Long... memberIds) {
        for (Long id : memberIds) {
            given(memberRepository.findById(id)).willReturn(Optional.of(member(Member.Status.ACTIVE)));
        }
    }

    // 요청 시각 requestedAt에 만든 대기 요청 (만료 = +48시간)
    private static OwnershipTransfer transfer(LocalDateTime requestedAt) {
        OwnershipTransfer transfer = OwnershipTransfer.create(TRIP_ID, OWNER_ID, EDITOR_ID, requestedAt);
        ReflectionTestUtils.setField(transfer, "requestId", REQUEST_ID);
        return transfer;
    }

    private static OwnershipTransfer resolved(OwnershipTransfer.Status status) {
        OwnershipTransfer transfer = transfer(LocalDateTime.now().minusHours(1));
        transfer.resolve(status, LocalDateTime.now());
        return transfer;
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
