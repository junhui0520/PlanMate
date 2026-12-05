package com.planmate.participant.service;

import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.security.TripStatusReader;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.community.service.PublicPostService;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.member.service.MemberService;
import com.planmate.participant.dto.OwnershipTransferResponse;
import com.planmate.participant.entity.OwnershipTransfer;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.repository.OwnershipTransferRepository;
import com.planmate.participant.repository.TripMemberRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 소유권 이전 (COL-05-01 요청, COL-05-02 수락, COL-05-03 취소·거절·만료·무효). 약속: contracts/participant.yaml
 * - 여행당 대기(PENDING) 1건·48시간(A-P17). 커뮤니티 이용 제한은 요청·수락을 막지 않는다. 알림은 없다(A-P24, 여행 화면 확인).
 * - 만료는 스케줄러 없이 서버 시각으로 판정한다. 읽을 때는 지난 대기·쓸 수 없는 대기를 "없음"으로 보고 바꾸지 않으며,
 *   새 요청을 저장할 때 그 행을 EXPIRED/INVALID로 정리한다(유일 인덱스 때문). 실패 응답에서는 상태를 저장하지 않는다(되돌려짐).
 * - 무효(INVALID): 나가기·내보내기·편집 → 조회·복원은 ParticipantService·ParticipantLeaveService가
 *   OwnershipTransferRepository로 바로 바꾼다(이 서비스는 D를 부르므로 그쪽에서 주입받으면 순환 의존).
 *   여행 휴지통·탈퇴는 B·탈퇴 코드를 고치지 않고 읽기·처리 때 쓸 수 없는 요청으로 본다(영구 삭제는 DB CASCADE).
 * 잠금 순서(1·2단계와 같은 방향): 요청·수락 = (요청자·수락자 회원 행, ACC-06-03) → 소유자 행 → 대상 행 → 요청 행
 * → (수락만) 공개 게시물 행 / 거절·취소 = 요청 행만. 탈퇴 확정은 회원 행 → 여행 행 → 요청 행 → 공개 게시물 행.
 */
@Service
@RequiredArgsConstructor
public class OwnershipService {

    private final OwnershipTransferRepository ownershipTransferRepository;
    private final TripMemberRepository tripMemberRepository;
    private final MemberRepository memberRepository;
    private final MemberService memberService; // 닉네임 (A)
    private final TripAccessChecker tripAccessChecker;
    private final PublicPostService publicPostService; // D: 공개 게시물 작성자 승계 (A-U04)
    private final SyncService syncService; // B: 열린 여행 화면 갱신
    // ACC-06-03 처리 중 새 이전 차단: 요청·수락 맨 앞에서 그 회원 행을 잠근다(탈퇴 확정과 같은 행으로 줄을 섬)
    private final ParticipantService participantService;
    private final TripStatusReader tripStatusReader; // 탈퇴 화면: 휴지통 여행의 대기 요청은 쓸 수 없는 요청

    /**
     * 지금 대기 중인 이전 요청 (활성 여행의 참여자만, 아니면 RESOURCE_NOT_ACCESSIBLE).
     * 요청자·대상자에게만 내용을 주고 다른 참여자·지난 요청·쓸 수 없게 된 요청은 null.
     */
    @Transactional(readOnly = true)
    public OwnershipTransferResponse findPending(Long tripId, Long memberId) {
        tripAccessChecker.requireParticipant(tripId, memberId);
        return ownershipTransferRepository.findByTripIdAndStatus(tripId, OwnershipTransfer.Status.PENDING)
                .filter(t -> memberId.equals(t.getFromId()) || memberId.equals(t.getToId()))
                .filter(t -> staleResult(t, DateTimeUtil.now()).isEmpty())
                .map(t -> toResponse(t, memberId))
                .orElse(null);
    }

    /**
     * COL-05-01 소유권 이전 요청 (현재 소유자만). 대상은 지금 편집 참여자(자기 자신·조회·종료·탈퇴 처리 중 → TRANSFER_EDITOR_ONLY).
     * 소유자가 아니면(소유권이 넘어간 오래된 화면 등) PARTICIPANT_STATE_CHANGED. 여행에 쓸 수 있는 대기 요청이 있으면 TRANSFER_PENDING_EXISTS.
     * 수락 전까지는 원래 소유자 그대로다.
     */
    @Transactional
    public OwnershipTransferResponse request(Long tripId, Long targetMemberId, Long ownerId) {
        participantService.lockForTripCount(ownerId); // 0) 요청자 회원 행 (탈퇴 처리 중이면 ACCOUNT_UNAVAILABLE)
        tripAccessChecker.requireOwner(tripId, ownerId, ErrorCode.PARTICIPANT_STATE_CHANGED);
        if (ownerId.equals(targetMemberId)) {
            throw new BusinessException(ErrorCode.TRANSFER_EDITOR_ONLY);
        }
        lockOwner(tripId, ownerId, ErrorCode.PARTICIPANT_STATE_CHANGED); // 1) 소유자 행
        TripMember target = tripMemberRepository.findByTripIdAndMemberIdForUpdate(tripId, targetMemberId) // 2) 대상 행
                .filter(member -> member.getRole() == TripMember.Role.EDITOR)
                .filter(member -> isActive(member.getMemberId()))
                .orElseThrow(() -> new BusinessException(ErrorCode.TRANSFER_EDITOR_ONLY));
        LocalDateTime now = DateTimeUtil.now();
        Optional<OwnershipTransfer> pending = ownershipTransferRepository // 3) 요청 행
                .findByTripIdAndStatusForUpdate(tripId, OwnershipTransfer.Status.PENDING);
        if (pending.isPresent()) {
            OwnershipTransfer old = pending.get();
            OwnershipTransfer.Status stale = staleResult(old, now).orElseThrow(
                    () -> new BusinessException(ErrorCode.TRANSFER_PENDING_EXISTS));
            old.resolve(stale, now); // 지난 대기를 정리해야 새 대기를 넣을 수 있다(UQ_OWNERSHIP_TRANSFER_01)
            ownershipTransferRepository.flush();
        }
        OwnershipTransfer created = OwnershipTransfer.create(tripId, ownerId, target.getMemberId(), now);
        try {
            ownershipTransferRepository.saveAndFlush(created);
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(ErrorCode.TRANSFER_PENDING_EXISTS); // 다른 요청이 먼저 들어감
        }
        return toResponse(created, ownerId);
    }

    /**
     * COL-05-02 수락 (요청 대상자만). 요청·현재 소유자·대상 역할·두 계정 상태를 잠근 뒤 다시 확인하고 소유자를 한 번에 바꾼다.
     * - 만료·취소 → TRANSFER_EXPIRED / 역할·참여가 바뀜·무효·탈퇴 처리 중 → TRANSFER_ROLE_CHANGED / 이미 수락·거절 → TRANSFER_ALREADY_RESOLVED
     * - 옛 소유자 → 편집(먼저 저장) → 대상 → 소유자 (OWNER가 0명·2명인 순간이 커밋되지 않음, UQ_TRIP_MEMBER_02)
     * - 같은 트랜잭션에서 공개 게시물 작성자·수정 권한도 새 소유자에게(D, A-U04). 받는 사람은 이미 참여 중이라 3개 상한 검사 없음.
     * - 두 사람 모두의 열린 여행 화면이 내 역할을 다시 읽게 TRIP_INFO를 savedBy 없이 보낸다(수락한 본인 화면 포함, 12/5 결정).
     */
    @Transactional
    public void accept(Long requestId, Long memberId) {
        participantService.lockForTripCount(memberId); // 0) 수락자 회원 행 (탈퇴 처리 중이면 ACCOUNT_UNAVAILABLE)
        OwnershipTransfer found = findMine(requestId, memberId, true);
        Long tripId = found.getTripId();
        tripAccessChecker.requireParticipant(tripId, memberId); // 휴지통·없는 여행·참여 종료 → RESOURCE_NOT_ACCESSIBLE
        TripMember owner = tripMemberRepository.findByTripIdAndRoleForUpdate(tripId, TripMember.Role.OWNER) // 1) 소유자 행
                .orElseThrow(() -> new BusinessException(ErrorCode.TRANSFER_ROLE_CHANGED));
        TripMember target = tripMemberRepository.findByTripIdAndMemberIdForUpdate(tripId, memberId) // 2) 대상 행
                .orElseThrow(() -> new BusinessException(ErrorCode.TRANSFER_ROLE_CHANGED));
        OwnershipTransfer transfer = ownershipTransferRepository.findByIdForUpdate(requestId) // 3) 요청 행
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        LocalDateTime now = DateTimeUtil.now();
        switch (transfer.getStatus()) {
            case ACCEPTED, REJECTED -> throw new BusinessException(ErrorCode.TRANSFER_ALREADY_RESOLVED);
            case CANCELED, EXPIRED -> throw new BusinessException(ErrorCode.TRANSFER_EXPIRED);
            case INVALID -> throw new BusinessException(ErrorCode.TRANSFER_ROLE_CHANGED);
            case PENDING -> {
                // 아래에서 확인
            }
        }
        if (transfer.isExpired(now)) {
            throw new BusinessException(ErrorCode.TRANSFER_EXPIRED);
        }
        if (!Objects.equals(owner.getMemberId(), transfer.getFromId()) || target.getRole() != TripMember.Role.EDITOR
                || !isActive(owner.getMemberId()) || !isActive(memberId)) {
            throw new BusinessException(ErrorCode.TRANSFER_ROLE_CHANGED);
        }
        owner.stepDownToEditor();
        tripMemberRepository.flush(); // 여행당 OWNER 1명: 옛 소유자를 먼저 내려야 새 소유자를 올릴 수 있다
        target.takeOwnership();
        tripMemberRepository.flush();
        publicPostService.changeAuthor(tripId, memberId);
        transfer.resolve(OwnershipTransfer.Status.ACCEPTED, now);
        syncService.publishTripChange(tripId, ChangeType.TRIP_INFO, List.of(tripId), null);
    }

    /** COL-05-03 거절 (요청 대상자만). 대기가 아니거나 지났으면 TRANSFER_ALREADY_RESOLVED. 확인 창 없음 */
    @Transactional
    public void reject(Long requestId, Long memberId) {
        close(requestId, memberId, false, OwnershipTransfer.Status.REJECTED);
    }

    /**
     * COL-05-03 취소 (요청한 소유자만). 대기가 아니거나 지났으면 TRANSFER_ALREADY_RESOLVED.
     * ACC-06-01 탈퇴 화면의 이전 대기 카드 [요청 취소]도 이 동작을 같이 쓴다.
     */
    @Transactional
    public void cancel(Long requestId, Long memberId) {
        close(requestId, memberId, true, OwnershipTransfer.Status.CANCELED);
    }

    /**
     * ACC-06-01·03 탈퇴: 이 회원이 보낸, 지금 쓸 수 있는 대기 요청(여행 ID → 요청). 탈퇴 화면의 '이전 대기 중' 카드와
     * 탈퇴 확정 재검사("소유권 이전이 아직 완료되지 않았어요.")에 쓴다. 지난 요청·휴지통 여행·역할이 바뀐 요청은 뺀다.
     * 권한 검사 없음(A 탈퇴 서비스가 로그인 회원 본인으로 부른다).
     */
    @Transactional(readOnly = true)
    public Map<Long, OwnershipTransferResponse> findUsableSentBy(Long memberId) {
        LocalDateTime now = DateTimeUtil.now();
        Map<Long, OwnershipTransferResponse> result = new LinkedHashMap<>();
        for (OwnershipTransfer transfer : ownershipTransferRepository.findByFromIdAndStatus(memberId, OwnershipTransfer.Status.PENDING)) {
            boolean tripActive = tripStatusReader.findStatus(transfer.getTripId())
                    .filter(status -> status == TripStatusReader.TripStatus.ACTIVE).isPresent();
            if (tripActive && staleResult(transfer, now).isEmpty()) {
                result.put(transfer.getTripId(), toResponse(transfer, memberId));
            }
        }
        return result;
    }

    // ===== 내부 =====

    // 거절·취소: 요청 행만 잠그고, 대기이면서 쓸 수 있을 때만 끝낸다(수락·만료와 겹치면 한 건만 성공)
    private void close(Long requestId, Long memberId, boolean asRequester, OwnershipTransfer.Status result) {
        OwnershipTransfer found = findMine(requestId, memberId, !asRequester);
        tripAccessChecker.requireParticipant(found.getTripId(), memberId);
        OwnershipTransfer transfer = ownershipTransferRepository.findByIdForUpdate(requestId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        LocalDateTime now = DateTimeUtil.now();
        if (!transfer.isPending() || staleResult(transfer, now).isPresent()) {
            throw new BusinessException(ErrorCode.TRANSFER_ALREADY_RESOLVED);
        }
        transfer.resolve(result, now);
    }

    // 내 요청(대상자 또는 요청자)인지. 없거나 남의 요청이면 있는지조차 알리지 않는다(RESOURCE_NOT_ACCESSIBLE)
    private OwnershipTransfer findMine(Long requestId, Long memberId, boolean asTarget) {
        return ownershipTransferRepository.findById(requestId)
                .filter(t -> memberId.equals(asTarget ? t.getToId() : t.getFromId()))
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
    }

    // 소유자 행 잠금 뒤 다시 확인 (잠그는 사이 소유권이 바뀌었으면 거부)
    private void lockOwner(Long tripId, Long ownerId, ErrorCode denied) {
        tripMemberRepository.findByTripIdAndRoleForUpdate(tripId, TripMember.Role.OWNER)
                .filter(owner -> owner.getMemberId().equals(ownerId))
                .orElseThrow(() -> new BusinessException(denied));
    }

    /**
     * 대기 요청을 지금 쓸 수 없으면 끝낼 상태: 지남 → EXPIRED, 요청자가 더 이상 소유자가 아님·대상이 편집 참여자가 아님·
     * 두 계정 중 탈퇴 처리 중(A-P17) → INVALID. 쓸 수 있으면 빈 값. (여행 휴지통은 부르기 전에 참여자 확인에서 걸러진다)
     */
    private Optional<OwnershipTransfer.Status> staleResult(OwnershipTransfer transfer, LocalDateTime now) {
        if (transfer.isExpired(now)) {
            return Optional.of(OwnershipTransfer.Status.EXPIRED);
        }
        boolean fromIsOwner = transfer.getFromId() != null && tripMemberRepository
                .findByTripIdAndMemberId(transfer.getTripId(), transfer.getFromId())
                .filter(member -> member.getRole() == TripMember.Role.OWNER).isPresent();
        boolean toIsEditor = transfer.getToId() != null && tripMemberRepository
                .findByTripIdAndMemberId(transfer.getTripId(), transfer.getToId())
                .filter(member -> member.getRole() == TripMember.Role.EDITOR).isPresent();
        if (!fromIsOwner || !toIsEditor || !isActive(transfer.getFromId()) || !isActive(transfer.getToId())) {
            return Optional.of(OwnershipTransfer.Status.INVALID);
        }
        return Optional.empty();
    }

    private boolean isActive(Long memberId) {
        return memberId != null && memberRepository.findById(memberId).map(Member::isActive).orElse(false);
    }

    private OwnershipTransferResponse toResponse(OwnershipTransfer transfer, Long viewerId) {
        OwnershipTransferResponse.Direction direction = viewerId.equals(transfer.getFromId())
                ? OwnershipTransferResponse.Direction.SENT : OwnershipTransferResponse.Direction.RECEIVED;
        return new OwnershipTransferResponse(transfer.getRequestId(),
                transfer.getFromId(), nickname(transfer.getFromId()),
                transfer.getToId(), nickname(transfer.getToId()),
                transfer.getExpiresAt(), direction);
    }

    private String nickname(Long memberId) {
        return memberId == null ? null : memberService.findNickname(memberId).orElse(null);
    }
}
