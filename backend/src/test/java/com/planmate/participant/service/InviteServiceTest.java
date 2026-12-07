package com.planmate.participant.service;

import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.security.TripStatusReader;
import com.planmate.common.security.TripStatusReader.TripStatus;
import com.planmate.member.entity.Member;
import com.planmate.member.service.MemberService;
import com.planmate.notification.service.NotificationService;
import com.planmate.participant.dto.InviteInfoResponse;
import com.planmate.participant.dto.InviteJoinResponse;
import com.planmate.participant.dto.InviteLinkResponse;
import com.planmate.participant.entity.TripInvite;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.repository.TripInviteRepository;
import com.planmate.participant.repository.TripMemberRepository;
import com.planmate.trip.dto.TripBasicInfo;
import com.planmate.trip.service.TripService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** COL-01-01·02 초대 링크 발급·폐기, COL-02-01·02 초대 정보·참여 (DB 없이) */
@ExtendWith(MockitoExtension.class)
class InviteServiceTest {

    private static final Long TRIP_ID = 12L;
    private static final Long OWNER_ID = 1L;
    private static final Long MEMBER_ID = 7L;
    private static final String FRONT = "http://localhost:5173";

    @Mock private TripInviteRepository tripInviteRepository;
    @Mock private TripMemberRepository tripMemberRepository;
    @Mock private ParticipantService participantService;
    @Mock private TripAccessChecker tripAccessChecker;
    @Mock private TripStatusReader tripStatusReader;
    @Mock private TripService tripService;
    @Mock private MemberService memberService;
    @Mock private NotificationService notificationService;
    @Mock private SyncService syncService;

    private final InviteTokenCodec codec = new InviteTokenCodec("test-only-invite-secret");
    private InviteService inviteService;

    @BeforeEach
    void setUp() {
        inviteService = service(codec);
    }

    private InviteService service(InviteTokenCodec tokenCodec) {
        return new InviteService(tripInviteRepository, tripMemberRepository, tokenCodec, participantService,
                tripAccessChecker, tripStatusReader, tripService, memberService, notificationService, syncService, FRONT + "/");
    }

    // ===== COL-01-01 지금 링크

    @Test
    void 지금_링크는_소유자_확인_뒤_암호문을_풀어_공유_주소로_준다() {
        String token = codec.newToken();
        TripInvite invite = invite(31L, token, LocalDateTime.now().minusDays(1));
        given(tripInviteRepository.findByTripIdOrderByInviteIdDesc(TRIP_ID)).willReturn(List.of(invite));

        InviteLinkResponse link = inviteService.findLink(TRIP_ID, OWNER_ID);

        verify(tripAccessChecker).requireOwner(TRIP_ID, OWNER_ID, ErrorCode.INVITE_OWNER_ONLY);
        assertThat(link.inviteId()).isEqualTo(31L);
        assertThat(link.inviteUrl()).isEqualTo(FRONT + "/invite/" + token);
        assertThat(link.expired()).isFalse();
        assertThat(link.toString()).doesNotContain(token);
    }

    @Test
    void 다른_키로_만든_링크는_inviteUrl만_null이고_ID와_만료_시각은_그대로_준다() {
        // 공용 DB에 다른 비밀키로 만든 링크가 있을 때: 500이 아니라 [링크 폐기]로 빠져나올 수 있게
        InviteTokenCodec otherKey = new InviteTokenCodec("another-team-member-secret");
        String token = otherKey.newToken();
        TripInvite invite = TripInvite.create(TRIP_ID, otherKey.hash(token), otherKey.encrypt(token),
                LocalDateTime.now().minusDays(1));
        ReflectionTestUtils.setField(invite, "inviteId", 31L);
        given(tripInviteRepository.findByTripIdOrderByInviteIdDesc(TRIP_ID)).willReturn(List.of(invite));

        InviteLinkResponse link = inviteService.findLink(TRIP_ID, OWNER_ID);

        assertThat(link.inviteId()).isEqualTo(31L);
        assertThat(link.expiresAt()).isEqualTo(invite.getExpiresAt());
        assertThat(link.expired()).isFalse();
        assertThat(link.inviteUrl()).isNull();
    }

    @Test
    void 링크가_없으면_null이고_소유자가_아니면_INVITE_OWNER_ONLY() {
        given(tripInviteRepository.findByTripIdOrderByInviteIdDesc(TRIP_ID)).willReturn(List.of());
        assertThat(inviteService.findLink(TRIP_ID, OWNER_ID)).isNull();

        willThrow(new BusinessException(ErrorCode.INVITE_OWNER_ONLY))
                .given(tripAccessChecker).requireOwner(TRIP_ID, MEMBER_ID, ErrorCode.INVITE_OWNER_ONLY);
        assertThatThrownBy(() -> inviteService.findLink(TRIP_ID, MEMBER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.INVITE_OWNER_ONLY);
    }

    // ===== COL-01-01 발급

    @Test
    void 유효한_링크가_있으면_새로_만들지_않고_그대로_돌려준다() {
        givenOwnerRowLocked(OWNER_ID);
        String token = codec.newToken();
        given(tripInviteRepository.findByTripIdForUpdate(TRIP_ID))
                .willReturn(List.of(invite(31L, token, LocalDateTime.now().minusDays(2))));

        InviteLinkResponse link = inviteService.issue(TRIP_ID, OWNER_ID);

        assertThat(link.inviteId()).isEqualTo(31L);
        assertThat(link.inviteUrl()).endsWith("/invite/" + token);
        verify(tripInviteRepository, never()).saveAndFlush(any());
        verify(tripInviteRepository, never()).deleteAll(anyList());
    }

    @Test
    void 링크가_없거나_만료됐으면_만료_행을_지우고_7일짜리_새_링크를_만든다() {
        givenOwnerRowLocked(OWNER_ID);
        TripInvite expired = invite(30L, codec.newToken(), LocalDateTime.now().minusDays(8));
        given(tripInviteRepository.findByTripIdForUpdate(TRIP_ID)).willReturn(List.of(expired));

        InviteLinkResponse link = inviteService.issue(TRIP_ID, OWNER_ID);

        verify(tripInviteRepository).deleteAll(List.of(expired));
        ArgumentCaptor<TripInvite> saved = ArgumentCaptor.forClass(TripInvite.class);
        verify(tripInviteRepository).saveAndFlush(saved.capture());
        TripInvite created = saved.getValue();
        String token = link.inviteUrl().substring(link.inviteUrl().lastIndexOf('/') + 1);
        assertThat(InviteTokenCodec.isWellFormed(token)).isTrue();
        assertThat(created.getTripId()).isEqualTo(TRIP_ID);
        assertThat(created.getTokenHash()).isEqualTo(codec.hash(token));
        assertThat(created.getTokenCiphertext()).doesNotContain(token);
        assertThat(codec.decrypt(created.getTokenCiphertext())).isEqualTo(token);
        assertThat(created.getExpiresAt()).isAfter(LocalDateTime.now().plusDays(7).minusMinutes(1));
        assertThat(link.expired()).isFalse();
    }

    @Test
    void 발급은_소유자_행을_먼저_잠그고_초대_행을_잠근다() {
        givenOwnerRowLocked(OWNER_ID);
        given(tripInviteRepository.findByTripIdForUpdate(TRIP_ID)).willReturn(List.of());

        inviteService.issue(TRIP_ID, OWNER_ID);

        InOrder order = inOrder(tripMemberRepository, tripInviteRepository);
        order.verify(tripMemberRepository).findByTripIdAndRoleForUpdate(TRIP_ID, TripMember.Role.OWNER);
        order.verify(tripInviteRepository).findByTripIdForUpdate(TRIP_ID);
    }

    @Test
    void 잠근_뒤_소유자가_바뀌었으면_INVITE_OWNER_ONLY() {
        givenOwnerRowLocked(99L);

        assertThatThrownBy(() -> inviteService.issue(TRIP_ID, OWNER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.INVITE_OWNER_ONLY);
        verify(tripInviteRepository, never()).findByTripIdForUpdate(anyLong());
    }

    @Test
    void 암호화_키가_없으면_만료_링크를_지우기_전에_INVITE_CREATE_FAILED() {
        InviteService noKey = service(new InviteTokenCodec(""));
        givenOwnerRowLocked(OWNER_ID);
        TripInvite expired = invite(30L, codec.newToken(), LocalDateTime.now().minusDays(8));
        given(tripInviteRepository.findByTripIdForUpdate(TRIP_ID)).willReturn(List.of(expired));

        assertThatThrownBy(() -> noKey.issue(TRIP_ID, OWNER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.INVITE_CREATE_FAILED);
        verify(tripInviteRepository, never()).deleteAll(anyList());
        verify(tripInviteRepository, never()).saveAndFlush(any());
    }

    // ===== COL-01-02 폐기

    @Test
    void 폐기는_지금_링크_행을_지운다() {
        givenOwnerRowLocked(OWNER_ID);
        TripInvite invite = invite(31L, codec.newToken(), LocalDateTime.now());
        given(tripInviteRepository.findByTripIdForUpdate(TRIP_ID)).willReturn(List.of(invite));

        inviteService.revoke(TRIP_ID, 31L, OWNER_ID);

        verify(tripAccessChecker).requireOwner(TRIP_ID, OWNER_ID, ErrorCode.INVITE_REVOKE_OWNER_ONLY);
        verify(tripInviteRepository).delete(invite);
    }

    @Test
    void 이미_폐기됐거나_만료됐거나_다른_링크면_INVITE_ALREADY_REVOKED() {
        givenOwnerRowLocked(OWNER_ID);
        given(tripInviteRepository.findByTripIdForUpdate(TRIP_ID))
                .willReturn(List.of())
                .willReturn(List.of(invite(31L, codec.newToken(), LocalDateTime.now().minusDays(8))))
                .willReturn(List.of(invite(32L, codec.newToken(), LocalDateTime.now())));

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> inviteService.revoke(TRIP_ID, 31L, OWNER_ID))
                    .extracting("errorCode").isEqualTo(ErrorCode.INVITE_ALREADY_REVOKED);
        }
        verify(tripInviteRepository, never()).delete(any());
    }

    // ===== COL-02-01 초대 정보

    @Test
    void 비회원은_여행_제목만_받는다() {
        String token = givenUsableInvite();

        InviteInfoResponse info = inviteService.preview(token, Optional.empty());

        assertThat(info).isEqualTo(new InviteInfoResponse("도쿄 3박 4일", null, null, null, false, null));
        verify(participantService, never()).findRole(any(), any());
        verifyNoInteractions(memberService);
    }

    @Test
    void 로그인하면_제목_도시_소유자_역할을_받고_참여_중이면_여행_ID도_받는다() {
        String token = givenUsableInvite();
        given(tripService.findBasicInfo(TRIP_ID)).willReturn(Optional.of(
                new TripBasicInfo(4, LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 23), "JP", 3L, "도쿄",
                        "GOOGLE", "TRANSIT_WALK")));
        given(tripMemberRepository.findByTripIdAndRole(TRIP_ID, TripMember.Role.OWNER))
                .willReturn(Optional.of(TripMember.createOwner(TRIP_ID, OWNER_ID)));
        given(memberService.findNickname(OWNER_ID)).willReturn(Optional.of("지은"));
        given(participantService.findRole(TRIP_ID, MEMBER_ID))
                .willReturn(Optional.empty())
                .willReturn(Optional.of(TripMember.Role.VIEWER));

        assertThat(inviteService.preview(token, Optional.of(MEMBER_ID)))
                .isEqualTo(new InviteInfoResponse("도쿄 3박 4일", "도쿄", "지은", "VIEWER", false, null));
        assertThat(inviteService.preview(token, Optional.of(MEMBER_ID)))
                .isEqualTo(new InviteInfoResponse("도쿄 3박 4일", "도쿄", "지은", "VIEWER", true, TRIP_ID));
    }

    @Test
    void 모양이_틀리거나_없거나_만료됐거나_휴지통이면_INVITE_UNAVAILABLE() {
        assertThatThrownBy(() -> inviteService.preview("bad", Optional.empty()))
                .extracting("errorCode").isEqualTo(ErrorCode.INVITE_UNAVAILABLE);
        verifyNoInteractions(tripInviteRepository);

        String missing = codec.newToken();
        given(tripInviteRepository.findByTokenHash(codec.hash(missing))).willReturn(Optional.empty());
        assertThatThrownBy(() -> inviteService.preview(missing, Optional.empty()))
                .extracting("errorCode").isEqualTo(ErrorCode.INVITE_UNAVAILABLE);

        String expired = codec.newToken();
        given(tripInviteRepository.findByTokenHash(codec.hash(expired)))
                .willReturn(Optional.of(invite(31L, expired, LocalDateTime.now().minusDays(7).minusSeconds(1))));
        assertThatThrownBy(() -> inviteService.preview(expired, Optional.empty()))
                .extracting("errorCode").isEqualTo(ErrorCode.INVITE_UNAVAILABLE);

        String trashed = codec.newToken();
        given(tripInviteRepository.findByTokenHash(codec.hash(trashed)))
                .willReturn(Optional.of(invite(32L, trashed, LocalDateTime.now())));
        given(tripStatusReader.findStatus(TRIP_ID)).willReturn(Optional.of(TripStatus.TRASHED));
        assertThatThrownBy(() -> inviteService.preview(trashed, Optional.empty()))
                .extracting("errorCode").isEqualTo(ErrorCode.INVITE_UNAVAILABLE);
        verifyNoInteractions(tripService);
    }

    // ===== COL-02-02 참여

    @Test
    void 참여하면_VIEWER로_등록하고_소유자에게_알린다() {
        String token = givenLockedInvite();
        given(participantService.findRole(TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());
        given(participantService.findMyTripRoles(MEMBER_ID)).willReturn(Map.of(20L, TripMember.Role.OWNER));
        given(tripStatusReader.findStatus(20L)).willReturn(Optional.of(TripStatus.ACTIVE));
        given(tripMemberRepository.countParticipants(TRIP_ID, Member.Status.ACTIVE)).willReturn(19L);
        given(tripMemberRepository.findByTripIdAndRole(TRIP_ID, TripMember.Role.OWNER))
                .willReturn(Optional.of(TripMember.createOwner(TRIP_ID, OWNER_ID)));

        assertThat(inviteService.join(token, MEMBER_ID)).isEqualTo(new InviteJoinResponse(TRIP_ID, true));

        ArgumentCaptor<TripMember> saved = ArgumentCaptor.forClass(TripMember.class);
        verify(tripMemberRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getRole()).isEqualTo(TripMember.Role.VIEWER);
        assertThat(saved.getValue().getMemberId()).isEqualTo(MEMBER_ID);
        // 참여 알림 뒤 남은 참여자 화면에 TRIP_INFO (저장한 사람 = 들어온 회원)
        InOrder notifyThenSync = inOrder(notificationService, syncService);
        notifyThenSync.verify(notificationService).notifyTripJoined(TRIP_ID, OWNER_ID, MEMBER_ID);
        notifyThenSync.verify(syncService).publishTripChange(TRIP_ID, ChangeType.TRIP_INFO, List.of(TRIP_ID), MEMBER_ID);
        // 잠금 순서: 초대 행 → 회원 행
        InOrder order = inOrder(tripInviteRepository, participantService);
        order.verify(tripInviteRepository).findByTokenHashForUpdate(codec.hash(token));
        order.verify(participantService).lockForTripCount(MEMBER_ID);
    }

    @Test
    void 이미_참여_중이면_역할_그대로_새_행_없이_여행_ID만() {
        String token = givenLockedInvite();
        given(participantService.findRole(TRIP_ID, MEMBER_ID)).willReturn(Optional.of(TripMember.Role.EDITOR));

        assertThat(inviteService.join(token, MEMBER_ID)).isEqualTo(new InviteJoinResponse(TRIP_ID, false));

        verify(participantService, never()).lockForTripCount(any());
        verify(tripMemberRepository, never()).saveAndFlush(any());
        verifyNoInteractions(notificationService, syncService);
    }

    @Test
    void 활성_여행이_이미_3개면_INVITE_TRIP_LIMIT_EXCEEDED_휴지통_여행은_세지_않는다() {
        String token = givenLockedInvite();
        given(participantService.findRole(TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());
        given(participantService.findMyTripRoles(MEMBER_ID)).willReturn(Map.of(
                20L, TripMember.Role.OWNER, 21L, TripMember.Role.VIEWER, 22L, TripMember.Role.EDITOR,
                23L, TripMember.Role.OWNER));
        given(tripStatusReader.findStatus(20L)).willReturn(Optional.of(TripStatus.ACTIVE));
        given(tripStatusReader.findStatus(21L)).willReturn(Optional.of(TripStatus.ACTIVE));
        given(tripStatusReader.findStatus(22L)).willReturn(Optional.of(TripStatus.ACTIVE));
        given(tripStatusReader.findStatus(23L)).willReturn(Optional.of(TripStatus.TRASHED));

        assertThatThrownBy(() -> inviteService.join(token, MEMBER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.INVITE_TRIP_LIMIT_EXCEEDED);
        verify(tripMemberRepository, never()).saveAndFlush(any());
        verifyNoInteractions(syncService);
    }

    @Test
    void 정원_20명이면_PARTICIPANT_FULL() {
        String token = givenLockedInvite();
        given(participantService.findRole(TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());
        given(participantService.findMyTripRoles(MEMBER_ID)).willReturn(Map.of());
        given(tripMemberRepository.countParticipants(TRIP_ID, Member.Status.ACTIVE)).willReturn(20L);

        assertThatThrownBy(() -> inviteService.join(token, MEMBER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.PARTICIPANT_FULL);
        verify(tripMemberRepository, never()).saveAndFlush(any());
        verifyNoInteractions(notificationService, syncService);
    }

    @Test
    void 만료되거나_폐기된_링크로는_참여할_수_없다() {
        String expired = codec.newToken();
        given(tripInviteRepository.findByTokenHashForUpdate(codec.hash(expired)))
                .willReturn(Optional.of(invite(31L, expired, LocalDateTime.now().minusDays(8))));
        assertThatThrownBy(() -> inviteService.join(expired, MEMBER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.INVITE_UNAVAILABLE);

        String revoked = codec.newToken();
        given(tripInviteRepository.findByTokenHashForUpdate(codec.hash(revoked))).willReturn(Optional.empty());
        assertThatThrownBy(() -> inviteService.join(revoked, MEMBER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.INVITE_UNAVAILABLE);

        assertThatThrownBy(() -> inviteService.join("bad-token", MEMBER_ID))
                .extracting("errorCode").isEqualTo(ErrorCode.INVITE_UNAVAILABLE);
        verify(participantService, never()).lockForTripCount(any());
        verify(tripMemberRepository, never()).saveAndFlush(any());
    }

    // ===== 도우미

    private void givenOwnerRowLocked(Long ownerId) {
        given(tripMemberRepository.findByTripIdAndRoleForUpdate(TRIP_ID, TripMember.Role.OWNER))
                .willReturn(Optional.of(TripMember.createOwner(TRIP_ID, ownerId)));
    }

    // 활성 여행의 유효한 링크 (잠그지 않고 찾기) + 제목
    private String givenUsableInvite() {
        String token = codec.newToken();
        given(tripInviteRepository.findByTokenHash(codec.hash(token)))
                .willReturn(Optional.of(invite(31L, token, LocalDateTime.now())));
        given(tripStatusReader.findStatus(TRIP_ID)).willReturn(Optional.of(TripStatus.ACTIVE));
        given(tripService.findTitles(List.of(TRIP_ID))).willReturn(Map.of(TRIP_ID, "도쿄 3박 4일"));
        return token;
    }

    // 활성 여행의 유효한 링크 (잠금 조회)
    private String givenLockedInvite() {
        String token = codec.newToken();
        given(tripInviteRepository.findByTokenHashForUpdate(codec.hash(token)))
                .willReturn(Optional.of(invite(31L, token, LocalDateTime.now())));
        given(tripStatusReader.findStatus(TRIP_ID)).willReturn(Optional.of(TripStatus.ACTIVE));
        return token;
    }

    // issuedAt에 발급된 링크 (만료 = issuedAt + 7일)
    private TripInvite invite(Long inviteId, String token, LocalDateTime issuedAt) {
        TripInvite invite = TripInvite.create(TRIP_ID, codec.hash(token), codec.encrypt(token), issuedAt);
        ReflectionTestUtils.setField(invite, "inviteId", inviteId);
        return invite;
    }
}
