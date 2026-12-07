package com.planmate.member.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripStatusReader;
import com.planmate.common.security.TripStatusReader.TripStatus;
import com.planmate.common.util.DateTimeUtil;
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
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.repository.OwnershipTransferRepository;
import com.planmate.participant.service.OwnershipService;
import com.planmate.participant.service.ParticipantService;
import com.planmate.route.service.PersonalTransferService;
import com.planmate.savedplace.service.SavedPlaceService;
import com.planmate.trip.service.TrashService;
import com.planmate.trip.service.TripService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 회원 탈퇴 (ACC-06-01 영향 조회·소유 여행 정리, ACC-06-03 탈퇴 확정). 약속: contracts/member.yaml
 * - 본인 재확인 없음. 커뮤니티 이용 제한 회원도 탈퇴할 수 있다(A-F05·06).
 * - 탈퇴 확정은 한 트랜잭션: 중간에 실패하면 모두 되돌린다(회원은 그대로 ACTIVE, 화면은 다시 누를 수 있음).
 *   세션 종료는 커밋 뒤 컨트롤러가 한다(LoginService).
 * - 잠금 순서(교착 방지): 회원 행 → 여행 행(B 탈퇴 삭제) → 소유권 이전 요청 행 → 공개 게시물·좋아요 행(D).
 *   소유권 이전 요청·수락(회원 행 → 소유자·대상 행 → 요청 행 → 공개 게시물 행)과 같은 방향이다.
 * - 2주 보관(A-U02): 회원 행·다른 사람 여행의 참여자 행·탈퇴로 지운 여행·댓글·문의는 남기고
 *   2주 안에 재가입하면 RejoinService가 되살리고, 2주가 지나면 WithdrawalCleanupService(WithdrawalScheduler)가 지운다.
 *   좋아요·북마크·보관함·알림·집 주소·개인 출발 정보는 바로 지우고 복원하지 않는다(12/1 결정).
 */
@Service
@RequiredArgsConstructor
public class WithdrawalService {

    private final MemberRepository memberRepository;
    private final WithdrawalJobRepository withdrawalJobRepository;
    private final ParticipantService participantService; // 내 여행·역할, 참여자 수 (A)
    private final OwnershipService ownershipService; // 내가 보낸 이전 대기 요청 (A)
    private final OwnershipTransferRepository ownershipTransferRepository; // 탈퇴 때 대기 요청 무효 (A 테이블)
    private final NotificationService notificationService; // 받은 알림 삭제 (A)
    private final TripStatusReader tripStatusReader; // 여행 ACTIVE·TRASHED (B 구현)
    private final TripService tripService; // 여행 제목 (B)
    private final TrashService trashService; // 탈퇴로 지우는 활성 소유 여행 (B deleteForWithdrawal: 휴지통 목록에 안 보이고 2주 보관)
    private final PostLikeService postLikeService; // D
    private final PostBookmarkService postBookmarkService; // D
    private final SavedPlaceService savedPlaceService; // D (원래 E)
    private final PublicPostService publicPostService; // D: 본인 공개 게시물 비공개
    private final PersonalTransferService personalTransferService; // C: 여행별 개인 출발 정보

    /**
     * ACC-06-01 탈퇴 영향: 내가 소유한 여행(활성·휴지통)과 여행별 참여자 수·내가 보낸 이전 대기 요청.
     * 활성 여행 먼저, 같은 상태에서는 여행 ID 순.
     */
    @Transactional(readOnly = true)
    public WithdrawalImpactResponse findImpact(Long memberId) {
        Map<Long, TripStatus> owned = ownedTrips(memberId);
        Map<Long, String> titles = tripService.findTitles(owned.keySet());
        Map<Long, OwnershipTransferResponse> pending = ownershipService.findUsableSentBy(memberId);
        List<WithdrawalImpactResponse.Trip> trips = owned.entrySet().stream()
                .sorted(Comparator.comparing((Map.Entry<Long, TripStatus> e) -> e.getValue() != TripStatus.ACTIVE)
                        .thenComparing(Map.Entry::getKey))
                .map(e -> new WithdrawalImpactResponse.Trip(e.getKey(), titles.get(e.getKey()), e.getValue().name(),
                        otherParticipantCount(e.getKey()), toPending(pending.get(e.getKey()))))
                .toList();
        return new WithdrawalImpactResponse(trips);
    }

    /**
     * ACC-06-03·04 탈퇴 사전 검사 (확인 문구는 요청 DTO가 검사). 아무것도 바꾸지 않고 회원의 가입 방식을 돌려준다.
     * 네이버·구글 회원은 이 검사 뒤 제공자 확인(로그인)을 거쳐 탈퇴하는데, 그사이 상태가 바뀌어도 withdraw가 잠근 뒤 같은 검사를 다시 한다.
     * 회원 없음 LOGIN_REQUIRED, 이미 탈퇴 처리 중 WITHDRAWAL_IN_PROGRESS, 보낸 이전 대기 WITHDRAWAL_TRANSFER_PENDING,
     * [삭제]를 고르지 않은 소유 여행 WITHDRAWAL_TRIPS_UNRESOLVED (withdraw와 같은 순서·같은 오류)
     */
    @Transactional(readOnly = true)
    public Member.Provider precheck(Long memberId, List<Long> deleteTripIds) {
        Member member = memberRepository.findById(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.LOGIN_REQUIRED));
        if (!member.isActive()) {
            throw new BusinessException(ErrorCode.WITHDRAWAL_IN_PROGRESS);
        }
        requireResolved(memberId, deleteTripIds);
        return member.getProvider();
    }

    /**
     * ACC-06-03 탈퇴 확정 (확인 문구는 요청 DTO가 검사). 순서:
     * 1) 회원 행 잠금 — 이미 탈퇴 처리 중이면(겹친 요청) WITHDRAWAL_IN_PROGRESS. 같은 행이라 여행 생성·복원·참여·이전 요청·수락과 줄을 선다
     * 2) 소유 여행 재검사 — 보낸 이전 대기가 있으면 WITHDRAWAL_TRANSFER_PENDING, [삭제]를 고르지 않은 소유 여행이 있으면 WITHDRAWAL_TRIPS_UNRESOLVED
     * 3) [삭제]를 고른 활성 소유 여행 → 탈퇴 삭제(B, 휴지통 목록에 안 보임·참여자 접근 종료·삭제 알림).
     *    휴지통 여행은 그대로. 둘 다 2주 안 재가입이면 RejoinService, 2주 뒤면 WithdrawalCleanupService가 처리
     * 4) 회원 WITHDRAWN·삭제 시각·집 주소 비우기 → 이 회원이 요청자·대상자인 대기 이전 요청 무효
     * 5) 좋아요·북마크·보관함 삭제, 공개 게시물 비공개(D) → 여행별 개인 출발 정보 삭제(C) → 받은 알림 삭제
     * 6) WITHDRAWAL_JOB 기록(DONE·완료 시각, 소셜 회원은 연결 해제 PENDING)
     * 다른 사람 여행의 참여자 행은 남긴다(참여자 목록에서는 탈퇴 회원이 이미 숨겨짐). 메모 작성자는 화면이 "탈퇴한 회원"으로 보여 준다.
     */
    @Transactional
    public void withdraw(Long memberId, List<Long> deleteTripIds) {
        Member member = memberRepository.findByIdForUpdate(memberId) // 1) 회원 행
                .orElseThrow(() -> new BusinessException(ErrorCode.LOGIN_REQUIRED));
        if (!member.isActive()) {
            throw new BusinessException(ErrorCode.WITHDRAWAL_IN_PROGRESS);
        }

        Map<Long, TripStatus> owned = requireResolved(memberId, deleteTripIds); // 2) 재검사

        owned.forEach((tripId, status) -> { // 3) 여행 행 (휴지통을 거치지 않는 탈퇴 삭제, 참여자에게 삭제 알림)
            if (status == TripStatus.ACTIVE) {
                trashService.deleteForWithdrawal(tripId, memberId);
            }
        });

        LocalDateTime now = DateTimeUtil.now(); // 4)
        member.withdraw(now);
        ownershipTransferRepository.invalidateAllPendingOfMember(memberId, now); // 요청 행

        postLikeService.deleteAllByMember(memberId); // 5) 공개 게시물·좋아요 행
        postBookmarkService.deleteAllByMember(memberId);
        savedPlaceService.deleteAllByMember(memberId);
        publicPostService.makePrivateByWithdrawal(memberId);
        participantService.findMyTripRoles(memberId).keySet()
                .forEach(tripId -> personalTransferService.deleteForMember(tripId, memberId));
        notificationService.deleteAllOf(memberId);

        withdrawalJobRepository.save( // 6)
                WithdrawalJob.completed(memberId, member.getProvider() != Member.Provider.EMAIL, now));
    }

    // 소유 여행 재검사: 보낸 이전 대기가 있으면 WITHDRAWAL_TRANSFER_PENDING, [삭제]를 고르지 않은 소유 여행이 있으면 WITHDRAWAL_TRIPS_UNRESOLVED
    private Map<Long, TripStatus> requireResolved(Long memberId, List<Long> deleteTripIds) {
        Map<Long, TripStatus> owned = ownedTrips(memberId);
        if (!ownershipService.findUsableSentBy(memberId).isEmpty()) {
            throw new BusinessException(ErrorCode.WITHDRAWAL_TRANSFER_PENDING);
        }
        Set<Long> chosen = new HashSet<>(deleteTripIds);
        if (!chosen.containsAll(owned.keySet())) {
            throw new BusinessException(ErrorCode.WITHDRAWAL_TRIPS_UNRESOLVED);
        }
        return owned;
    }

    // 내가 소유한 여행 ID → 상태(활성·휴지통). 영구 삭제돼 상태가 없는 여행은 뺀다
    private Map<Long, TripStatus> ownedTrips(Long memberId) {
        Map<Long, TripStatus> owned = new LinkedHashMap<>();
        participantService.findMyTripRoles(memberId).forEach((tripId, role) -> {
            if (role == TripMember.Role.OWNER) {
                Optional<TripStatus> status = tripStatusReader.findStatus(tripId);
                status.ifPresent(s -> owned.put(tripId, s));
            }
        });
        return owned;
    }

    // 나를 뺀 참여자 수 (탈퇴 처리 중 회원은 A 참여자 목록에서 이미 빠짐)
    private int otherParticipantCount(Long tripId) {
        return (int) participantService.findParticipants(tripId).stream()
                .filter(participant -> participant.role() != TripMember.Role.OWNER)
                .count();
    }

    private static WithdrawalImpactResponse.PendingTransfer toPending(OwnershipTransferResponse transfer) {
        return transfer == null ? null
                : new WithdrawalImpactResponse.PendingTransfer(transfer.requestId(), transfer.toNickname(), transfer.expiresAt());
    }
}
