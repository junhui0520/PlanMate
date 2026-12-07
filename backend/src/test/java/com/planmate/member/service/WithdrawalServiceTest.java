package com.planmate.member.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripStatusReader;
import com.planmate.common.security.TripStatusReader.TripStatus;
import com.planmate.community.service.PostBookmarkService;
import com.planmate.community.service.PostLikeService;
import com.planmate.community.service.PublicPostService;
import com.planmate.member.dto.WithdrawalImpactResponse;
import com.planmate.member.entity.Member;
import com.planmate.member.entity.WithdrawalJob;
import com.planmate.member.repository.MemberRepository;
import com.planmate.member.repository.WithdrawalJobRepository;
import com.planmate.notification.service.NotificationService;
import com.planmate.participant.dto.OwnershipTransferResponse;
import com.planmate.participant.dto.ParticipantResponse;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.repository.OwnershipTransferRepository;
import com.planmate.participant.service.OwnershipService;
import com.planmate.participant.service.ParticipantService;
import com.planmate.route.service.PersonalTransferService;
import com.planmate.savedplace.service.SavedPlaceService;
import com.planmate.trip.service.TrashService;
import com.planmate.trip.service.TripService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** ACC-06-01 탈퇴 영향 조회·ACC-06-03 탈퇴 확정 (DB 없이) */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WithdrawalServiceTest {

    private static final Long ME = 5L;
    private static final Long ACTIVE_TRIP = 21L;
    private static final Long TRASHED_TRIP = 22L;
    private static final Long OTHERS_TRIP = 30L; // 다른 사람이 소유, 나는 편집 참여자

    @Mock private MemberRepository memberRepository;
    @Mock private WithdrawalJobRepository withdrawalJobRepository;
    @Mock private ParticipantService participantService;
    @Mock private OwnershipService ownershipService;
    @Mock private OwnershipTransferRepository ownershipTransferRepository;
    @Mock private NotificationService notificationService;
    @Mock private TripStatusReader tripStatusReader;
    @Mock private TripService tripService;
    @Mock private TrashService trashService;
    @Mock private PostLikeService postLikeService;
    @Mock private PostBookmarkService postBookmarkService;
    @Mock private SavedPlaceService savedPlaceService;
    @Mock private PublicPostService publicPostService;
    @Mock private PersonalTransferService personalTransferService;

    @InjectMocks
    private WithdrawalService withdrawalService;

    // ===== ACC-06-01 영향 조회

    @Test
    void 영향은_소유_여행만_활성_먼저_참여자_수와_보낸_이전_대기를_준다() {
        givenMyTrips();
        given(tripService.findTitles(any())).willReturn(Map.of(ACTIVE_TRIP, "도쿄", TRASHED_TRIP, "오사카"));
        given(participantService.findParticipants(ACTIVE_TRIP)).willReturn(List.of(
                new ParticipantResponse(ME, "나", TripMember.Role.OWNER),
                new ParticipantResponse(8L, "민수", TripMember.Role.EDITOR),
                new ParticipantResponse(9L, "하늘", TripMember.Role.VIEWER)));
        given(participantService.findParticipants(TRASHED_TRIP)).willReturn(List.of(
                new ParticipantResponse(ME, "나", TripMember.Role.OWNER)));
        given(ownershipService.findUsableSentBy(ME)).willReturn(Map.of(ACTIVE_TRIP, new OwnershipTransferResponse(70L,
                ME, "나", 8L, "민수", LocalDateTime.of(2026, 12, 8, 10, 0), OwnershipTransferResponse.Direction.SENT)));

        WithdrawalImpactResponse impact = withdrawalService.findImpact(ME);

        assertThat(impact.trips()).extracting(WithdrawalImpactResponse.Trip::tripId).containsExactly(ACTIVE_TRIP, TRASHED_TRIP);
        assertThat(impact.trips()).extracting(WithdrawalImpactResponse.Trip::status).containsExactly("ACTIVE", "TRASHED");
        assertThat(impact.trips()).extracting(WithdrawalImpactResponse.Trip::participantCount).containsExactly(2, 0);
        assertThat(impact.trips().get(0).pendingTransfer().requestId()).isEqualTo(70L);
        assertThat(impact.trips().get(0).pendingTransfer().toNickname()).isEqualTo("민수");
        assertThat(impact.trips().get(1).pendingTransfer()).isNull();
    }

    // ===== ACC-06-03 탈퇴 확정

    @Test
    void 탈퇴는_회원_행_여행_행_요청_행_게시물_순서로_정리하고_작업을_DONE으로_남긴다() {
        Member member = member(Member.Provider.EMAIL);
        given(memberRepository.findByIdForUpdate(ME)).willReturn(Optional.of(member));
        givenMyTrips();
        given(ownershipService.findUsableSentBy(ME)).willReturn(Map.of());

        withdrawalService.withdraw(ME, List.of(ACTIVE_TRIP, TRASHED_TRIP));

        // 회원: 탈퇴 처리 중·삭제 시각·집 주소 비움
        assertThat(member.getStatus()).isEqualTo(Member.Status.WITHDRAWN);
        assertThat(member.getDeletedAt()).isNotNull();
        assertThat(member.getZipCode()).isNull();
        assertThat(member.getAddress()).isNull();
        assertThat(member.getAddressDetail()).isNull();
        // 활성 소유 여행만 탈퇴 삭제(B deleteForWithdrawal)로 (휴지통 여행·남의 여행은 그대로)
        verify(trashService).deleteForWithdrawal(ACTIVE_TRIP, ME);
        verify(trashService, never()).deleteForWithdrawal(eq(TRASHED_TRIP), anyLong());
        verify(trashService, never()).deleteForWithdrawal(eq(OTHERS_TRIP), anyLong());
        // 잠금 순서: 회원 행 → 여행 행 → 요청 행 → 공개 게시물·좋아요 행
        InOrder order = inOrder(memberRepository, trashService, ownershipTransferRepository, postLikeService,
                postBookmarkService, savedPlaceService, publicPostService, personalTransferService,
                notificationService, withdrawalJobRepository);
        order.verify(memberRepository).findByIdForUpdate(ME);
        order.verify(trashService).deleteForWithdrawal(ACTIVE_TRIP, ME);
        order.verify(ownershipTransferRepository).invalidateAllPendingOfMember(eq(ME), any());
        order.verify(postLikeService).deleteAllByMember(ME);
        order.verify(postBookmarkService).deleteAllByMember(ME);
        order.verify(savedPlaceService).deleteAllByMember(ME);
        order.verify(publicPostService).makePrivateByWithdrawal(ME);
        order.verify(personalTransferService, times(3)).deleteForMember(any(), eq(ME));
        order.verify(notificationService).deleteAllOf(ME);
        ArgumentCaptor<WithdrawalJob> job = ArgumentCaptor.forClass(WithdrawalJob.class);
        order.verify(withdrawalJobRepository).save(job.capture());
        assertThat(job.getValue().getStatus()).isEqualTo(WithdrawalJob.Status.DONE);
        assertThat(job.getValue().getExternalUnlinkStatus()).isEqualTo(WithdrawalJob.UnlinkStatus.NOT_NEEDED);
        assertThat(job.getValue().getCompletedAt()).isNotNull();
        // 내가 참여한 모든 여행(남의 여행 포함)의 개인 출발 정보
        for (Long tripId : List.of(ACTIVE_TRIP, TRASHED_TRIP, OTHERS_TRIP)) {
            verify(personalTransferService).deleteForMember(tripId, ME);
        }
    }

    @Test
    void 소셜_회원은_연결_해제를_PENDING으로_남긴다() {
        given(memberRepository.findByIdForUpdate(ME)).willReturn(Optional.of(member(Member.Provider.KAKAO)));
        given(participantService.findMyTripRoles(ME)).willReturn(Map.of());
        given(ownershipService.findUsableSentBy(ME)).willReturn(Map.of());

        withdrawalService.withdraw(ME, List.of());

        ArgumentCaptor<WithdrawalJob> job = ArgumentCaptor.forClass(WithdrawalJob.class);
        verify(withdrawalJobRepository).save(job.capture());
        assertThat(job.getValue().getExternalUnlinkStatus()).isEqualTo(WithdrawalJob.UnlinkStatus.PENDING);
    }

    @Test
    void 보낸_이전_대기가_있으면_WITHDRAWAL_TRANSFER_PENDING이고_아무것도_바꾸지_않는다() {
        Member member = member(Member.Provider.EMAIL);
        given(memberRepository.findByIdForUpdate(ME)).willReturn(Optional.of(member));
        givenMyTrips();
        given(ownershipService.findUsableSentBy(ME)).willReturn(Map.of(ACTIVE_TRIP, new OwnershipTransferResponse(70L,
                ME, "나", 8L, "민수", LocalDateTime.now(), OwnershipTransferResponse.Direction.SENT)));

        assertThatThrownBy(() -> withdrawalService.withdraw(ME, List.of(ACTIVE_TRIP, TRASHED_TRIP)))
                .extracting("errorCode").isEqualTo(ErrorCode.WITHDRAWAL_TRANSFER_PENDING);
        assertThat(member.isActive()).isTrue();
        verifyNoInteractions(trashService, ownershipTransferRepository, postLikeService, notificationService,
                withdrawalJobRepository);
    }

    @Test
    void 삭제를_고르지_않은_소유_여행이_있으면_WITHDRAWAL_TRIPS_UNRESOLVED() {
        given(memberRepository.findByIdForUpdate(ME)).willReturn(Optional.of(member(Member.Provider.EMAIL)));
        givenMyTrips();
        given(ownershipService.findUsableSentBy(ME)).willReturn(Map.of());

        // 휴지통 여행도 [삭제]를 골라야 한다 (남의 여행 ID는 넣어도 무시)
        assertThatThrownBy(() -> withdrawalService.withdraw(ME, List.of(ACTIVE_TRIP, OTHERS_TRIP)))
                .extracting("errorCode").isEqualTo(ErrorCode.WITHDRAWAL_TRIPS_UNRESOLVED);
        verifyNoInteractions(trashService, withdrawalJobRepository);
    }

    @Test
    void 이미_탈퇴_처리_중이면_WITHDRAWAL_IN_PROGRESS() {
        Member member = member(Member.Provider.EMAIL);
        member.withdraw(LocalDateTime.now());
        given(memberRepository.findByIdForUpdate(ME)).willReturn(Optional.of(member));

        assertThatThrownBy(() -> withdrawalService.withdraw(ME, List.of()))
                .extracting("errorCode").isEqualTo(ErrorCode.WITHDRAWAL_IN_PROGRESS);
        verifyNoInteractions(participantService, trashService, withdrawalJobRepository);
    }

    @Test
    void 정리_중_실패하면_예외를_그대로_올려_트랜잭션이_모두_되돌린다() {
        given(memberRepository.findByIdForUpdate(ME)).willReturn(Optional.of(member(Member.Provider.EMAIL)));
        given(participantService.findMyTripRoles(ME)).willReturn(Map.of());
        given(ownershipService.findUsableSentBy(ME)).willReturn(Map.of());
        given(postLikeService.deleteAllByMember(ME)).willThrow(new IllegalStateException("DB 오류"));

        assertThatThrownBy(() -> withdrawalService.withdraw(ME, List.of())).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(withdrawalJobRepository);
    }

    // ===== ACC-06-04 사전 검사

    @Test
    void 사전_검사는_아무것도_바꾸지_않고_가입_방식을_돌려준다() {
        Member member = member(Member.Provider.NAVER);
        given(memberRepository.findById(ME)).willReturn(Optional.of(member));
        givenMyTrips();
        given(ownershipService.findUsableSentBy(ME)).willReturn(Map.of());

        assertThat(withdrawalService.precheck(ME, List.of(ACTIVE_TRIP, TRASHED_TRIP))).isEqualTo(Member.Provider.NAVER);
        assertThat(member.getStatus()).isEqualTo(Member.Status.ACTIVE);
        verifyNoInteractions(trashService, withdrawalJobRepository, postLikeService, notificationService);
    }

    @Test
    void 사전_검사도_탈퇴와_같은_오류() {
        given(memberRepository.findById(ME)).willReturn(Optional.of(member(Member.Provider.EMAIL)));
        givenMyTrips();
        given(ownershipService.findUsableSentBy(ME)).willReturn(Map.of());

        assertThatThrownBy(() -> withdrawalService.precheck(ME, List.of(ACTIVE_TRIP)))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.WITHDRAWAL_TRIPS_UNRESOLVED));

        Member withdrawn = member(Member.Provider.EMAIL);
        withdrawn.withdraw(java.time.LocalDateTime.now());
        given(memberRepository.findById(ME)).willReturn(Optional.of(withdrawn));
        assertThatThrownBy(() -> withdrawalService.precheck(ME, List.of()))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.WITHDRAWAL_IN_PROGRESS));
    }

    @Test
    void 트랜잭션_조건() throws NoSuchMethodException {
        assertThat(WithdrawalService.class.getMethod("withdraw", Long.class, List.class)
                .getAnnotation(Transactional.class)).isNotNull();
        assertThat(WithdrawalService.class.getMethod("findImpact", Long.class)
                .getAnnotation(Transactional.class).readOnly()).isTrue();
    }

    // 내 여행: 활성 소유 / 휴지통 소유 / 남의 여행(편집)
    private void givenMyTrips() {
        given(participantService.findMyTripRoles(ME)).willReturn(Map.of(
                ACTIVE_TRIP, TripMember.Role.OWNER, TRASHED_TRIP, TripMember.Role.OWNER, OTHERS_TRIP, TripMember.Role.EDITOR));
        given(tripStatusReader.findStatus(ACTIVE_TRIP)).willReturn(Optional.of(TripStatus.ACTIVE));
        given(tripStatusReader.findStatus(TRASHED_TRIP)).willReturn(Optional.of(TripStatus.TRASHED));
        given(tripStatusReader.findStatus(OTHERS_TRIP)).willReturn(Optional.of(TripStatus.ACTIVE));
    }

    private static Member member(Member.Provider provider) {
        Member member = provider == Member.Provider.EMAIL
                ? Member.createEmailMember("여행자", "user@example.com", "{bcrypt}hash")
                : Member.createSocialMember(provider, "provider-user", "여행자");
        ReflectionTestUtils.setField(member, "memberId", ME);
        member.changeHomeAddress("04524", "서울 중구 세종대로 110", "1층");
        return member;
    }
}
