package com.planmate.participant.service;

import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.security.TripStatusReader;
import com.planmate.common.security.TripStatusReader.TripStatus;
import com.planmate.common.util.DateTimeUtil;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 초대 링크 발급·폐기 (COL-01-01·02), 초대 접속·참여 등록 (COL-02-01·02). 약속: contracts/participant.yaml
 * - 여행당 링크 1개(A-P13): DB 유일 조건이 없어서 발급·폐기는 그 여행의 소유자 행(TRIP_MEMBER OWNER)을 먼저 잠근다.
 *   유효한 링크가 있으면 그대로 다시 주고, 만료된 링크만 있으면 지우고 새로 만든다.
 * - 잠금 순서(교착 방지): 발급·폐기 = 소유자 행 → 초대 행 / 참여 = 초대 행 → 참여할 회원 행(lockForTripCount).
 *   참여는 소유자 행을 잠그지 않고, 발급·폐기는 회원 행을 잠그지 않아서 서로 반대 순서로 기다리는 일이 없다.
 * - 휴지통 여행의 링크는 쓸 수 없다(여행 상태로 막음). 복원하면 ParticipantService가 링크를 지운다(되살리지 않음, COL-01-02).
 * - 토큰 원문은 저장·로그·예외 메시지에 넣지 않는다. 화면 주소에만 들어간다(/invite/{토큰}).
 */
@Service
public class InviteService {

    /** COL-02-02 활성 참여자 최대 20명 (소유자 포함, A-P15) */
    static final int MAX_PARTICIPANTS = 20;
    /** COL-02-01 참여 중인 활성 여행 최대 3개 (TRP-01-01 생성 개수 규칙과 같음, 11/06 결정) */
    static final int MAX_ACTIVE_TRIPS = 3;
    private static final String INVITE_PATH = "/invite/";

    private final TripInviteRepository tripInviteRepository;
    private final TripMemberRepository tripMemberRepository;
    private final InviteTokenCodec tokenCodec;
    private final ParticipantService participantService;
    private final TripAccessChecker tripAccessChecker;
    private final TripStatusReader tripStatusReader; // 여행 ACTIVE·TRASHED (B 구현)
    private final TripService tripService; // 여행 제목·도시 (B)
    private final MemberService memberService; // 소유자 닉네임 (A)
    private final NotificationService notificationService; // 소유자에게 참여 알림 (SUP-03)
    private final SyncService syncService; // B: 남은 참여자 화면에 참여 변경 알리기 (COL-02-02)
    private final String frontendUrl;

    public InviteService(TripInviteRepository tripInviteRepository, TripMemberRepository tripMemberRepository,
                         InviteTokenCodec tokenCodec, ParticipantService participantService,
                         TripAccessChecker tripAccessChecker, TripStatusReader tripStatusReader,
                         TripService tripService, MemberService memberService,
                         NotificationService notificationService, SyncService syncService,
                         @Value("${planmate.frontend-url}") String frontendUrl) {
        this.syncService = syncService;
        this.tripInviteRepository = tripInviteRepository;
        this.tripMemberRepository = tripMemberRepository;
        this.tokenCodec = tokenCodec;
        this.participantService = participantService;
        this.tripAccessChecker = tripAccessChecker;
        this.tripStatusReader = tripStatusReader;
        this.tripService = tripService;
        this.memberService = memberService;
        this.notificationService = notificationService;
        this.frontendUrl = frontendUrl.endsWith("/") ? frontendUrl.substring(0, frontendUrl.length() - 1) : frontendUrl;
    }

    // ===== COL-01 소유자 =====

    /**
     * COL-01-01 지금 링크 (소유자만, 활성 여행). 없으면 null. 만료됐어도 주고 expired=true(화면이 [초대 링크 만들기]).
     * 링크를 다시 보여 주려고 암호문을 푼다(소유자 확인 뒤에만).
     * 풀지 못하면(키 없음·다른 키로 만든 링크) inviteId·expiresAt은 그대로 주고 inviteUrl만 null → 화면에서 [링크 폐기]로 빠져나온다.
     */
    @Transactional(readOnly = true)
    public InviteLinkResponse findLink(Long tripId, Long memberId) {
        tripAccessChecker.requireOwner(tripId, memberId, ErrorCode.INVITE_OWNER_ONLY);
        return tripInviteRepository.findByTripIdOrderByInviteIdDesc(tripId).stream()
                .findFirst()
                .map(invite -> toLinkResponse(invite,
                        tokenCodec.tryDecrypt(invite.getTokenCiphertext()).orElse(null), DateTimeUtil.now()))
                .orElse(null);
    }

    /**
     * COL-01-01 링크 만들기 (소유자만, 활성 여행, 커뮤니티 제한 회원 포함).
     * 유효한 링크가 있으면 새로 만들지 않고 그 링크를 돌려준다(A-P13 재사용). 만료된 링크만 있으면 지우고 새로 만든다.
     */
    @Transactional
    public InviteLinkResponse issue(Long tripId, Long memberId) {
        tripAccessChecker.requireOwner(tripId, memberId, ErrorCode.INVITE_OWNER_ONLY);
        lockOwnerRow(tripId, memberId, ErrorCode.INVITE_OWNER_ONLY); // 1) 소유자 행
        LocalDateTime now = DateTimeUtil.now();
        List<TripInvite> invites = tripInviteRepository.findByTripIdForUpdate(tripId); // 2) 초대 행
        Optional<TripInvite> valid = invites.stream().filter(invite -> !invite.isExpired(now)).findFirst();
        if (valid.isPresent()) {
            TripInvite invite = valid.get();
            return toLinkResponse(invite, tokenCodec.decrypt(invite.getTokenCiphertext()), now);
        }
        tokenCodec.requireKey(); // 키가 없으면 만료 링크를 지우기 전에 멈춘다
        tripInviteRepository.deleteAll(invites);
        String token = tokenCodec.newToken();
        TripInvite created = TripInvite.create(tripId, tokenCodec.hash(token), tokenCodec.encrypt(token), now);
        try {
            tripInviteRepository.saveAndFlush(created);
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(ErrorCode.INVITE_CREATE_FAILED); // 해시 충돌(사실상 없음)
        }
        return toLinkResponse(created, token, now);
    }

    /**
     * COL-01-02 링크 폐기 (소유자만). 행을 지운다. 기존 참여자는 그대로.
     * 이미 폐기·만료됐거나 지금 링크가 아니면(다른 화면에서 새로 만듦) INVITE_ALREADY_REVOKED.
     */
    @Transactional
    public void revoke(Long tripId, Long inviteId, Long memberId) {
        tripAccessChecker.requireOwner(tripId, memberId, ErrorCode.INVITE_REVOKE_OWNER_ONLY);
        lockOwnerRow(tripId, memberId, ErrorCode.INVITE_REVOKE_OWNER_ONLY); // 1) 소유자 행
        LocalDateTime now = DateTimeUtil.now();
        TripInvite invite = tripInviteRepository.findByTripIdForUpdate(tripId).stream() // 2) 초대 행
                .filter(i -> i.getInviteId().equals(inviteId) && !i.isExpired(now))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_ALREADY_REVOKED));
        tripInviteRepository.delete(invite);
    }

    // ===== COL-02 초대받은 사람 =====

    /**
     * COL-02-01 초대 정보 (비회원도). 쓸 수 없는 링크(모양이 틀림·없음·만료·폐기·휴지통·없는 여행) → INVITE_UNAVAILABLE.
     * - 로그인 전(memberId 없음): 여행 제목만
     * - 로그인 후: 제목·도시·소유자 닉네임·역할(VIEWER). 이미 참여 중이면 joined=true + 여행 ID
     */
    @Transactional(readOnly = true)
    public InviteInfoResponse preview(String token, Optional<Long> memberId) {
        TripInvite invite = Optional.of(token)
                .filter(InviteTokenCodec::isWellFormed)
                .flatMap(t -> tripInviteRepository.findByTokenHash(tokenCodec.hash(t)))
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_UNAVAILABLE));
        Long tripId = requireUsable(invite, DateTimeUtil.now());
        String title = tripService.findTitles(List.of(tripId)).get(tripId);
        if (title == null) {
            throw new BusinessException(ErrorCode.INVITE_UNAVAILABLE);
        }
        if (memberId.isEmpty()) {
            return InviteInfoResponse.guest(title);
        }
        boolean joined = participantService.findRole(tripId, memberId.get()).isPresent();
        String cityName = tripService.findBasicInfo(tripId).map(TripBasicInfo::cityName).orElse(null);
        String ownerNickname = tripMemberRepository.findByTripIdAndRole(tripId, TripMember.Role.OWNER)
                .flatMap(owner -> memberService.findNickname(owner.getMemberId()))
                .orElse(null);
        return new InviteInfoResponse(title, cityName, ownerNickname, TripMember.Role.VIEWER.name(), joined,
                joined ? tripId : null);
    }

    /**
     * COL-02-02 참여 등록 (로그인 회원, 커뮤니티 제한 회원 포함).
     * 순서: 초대 행 잠금 → 만료·여행 활성 → 이미 참여면 그대로(새 행 없음) → 회원 행 잠금(탈퇴 처리 중 차단)
     * → 활성 여행 3개 상한 → 정원 20명 → VIEWER 등록 → 소유자에게 참여 알림(커밋 뒤).
     * 같은 링크로 동시에 오면 초대 행 잠금 때문에 한 건씩 처리되어 마지막 자리는 한 명만 들어간다(A-P15).
     */
    @Transactional
    public InviteJoinResponse join(String token, Long memberId) {
        if (!InviteTokenCodec.isWellFormed(token)) {
            throw new BusinessException(ErrorCode.INVITE_UNAVAILABLE);
        }
        TripInvite invite = tripInviteRepository.findByTokenHashForUpdate(tokenCodec.hash(token)) // 1) 초대 행
                .orElseThrow(() -> new BusinessException(ErrorCode.INVITE_UNAVAILABLE));
        Long tripId = requireUsable(invite, DateTimeUtil.now());
        if (participantService.findRole(tripId, memberId).isPresent()) {
            return new InviteJoinResponse(tripId, false); // 기존 참여자는 역할 유지·중복 생성 금지
        }
        participantService.lockForTripCount(memberId); // 2) 회원 행 (탈퇴 처리 중이면 ACCOUNT_UNAVAILABLE)
        if (countActiveTrips(memberId) >= MAX_ACTIVE_TRIPS) {
            throw new BusinessException(ErrorCode.INVITE_TRIP_LIMIT_EXCEEDED);
        }
        if (tripMemberRepository.countParticipants(tripId, Member.Status.ACTIVE) >= MAX_PARTICIPANTS) {
            throw new BusinessException(ErrorCode.PARTICIPANT_FULL);
        }
        tripMemberRepository.saveAndFlush(TripMember.createViewer(tripId, memberId));
        tripMemberRepository.findByTripIdAndRole(tripId, TripMember.Role.OWNER)
                .ifPresent(owner -> notificationService.notifyTripJoined(tripId, owner.getMemberId(), memberId));
        // 이미 들어와 있는 참여자 화면(참여자 목록·경비·체크리스트)이 다시 읽게 TRIP_INFO (커밋 뒤, 12/7 D 제보)
        syncService.publishTripChange(tripId, ChangeType.TRIP_INFO, List.of(tripId), memberId);
        return new InviteJoinResponse(tripId, true);
    }

    // ===== 내부 =====

    // 소유자 행 잠금 뒤 다시 확인 (잠그는 사이 소유권이 바뀌었으면 거부)
    private void lockOwnerRow(Long tripId, Long memberId, ErrorCode denied) {
        tripMemberRepository.findByTripIdAndRoleForUpdate(tripId, TripMember.Role.OWNER)
                .filter(owner -> owner.getMemberId().equals(memberId))
                .orElseThrow(() -> new BusinessException(denied));
    }

    // 만료되지 않았고 여행이 활성이면 여행 ID, 아니면 INVITE_UNAVAILABLE
    private Long requireUsable(TripInvite invite, LocalDateTime now) {
        if (invite.isExpired(now)
                || tripStatusReader.findStatus(invite.getTripId()).filter(s -> s == TripStatus.ACTIVE).isEmpty()) {
            throw new BusinessException(ErrorCode.INVITE_UNAVAILABLE);
        }
        return invite.getTripId();
    }

    // 참여 중인 활성 여행 수 (소유·편집·조회, 휴지통 제외). 최대 3개라 여행마다 상태를 읽는다
    private long countActiveTrips(Long memberId) {
        return participantService.findMyTripRoles(memberId).keySet().stream()
                .filter(tripId -> tripStatusReader.findStatus(tripId).filter(s -> s == TripStatus.ACTIVE).isPresent())
                .count();
    }

    // token이 null이면(풀지 못함) inviteUrl도 null
    private InviteLinkResponse toLinkResponse(TripInvite invite, String token, LocalDateTime now) {
        String inviteUrl = token == null ? null : frontendUrl + INVITE_PATH + token;
        return new InviteLinkResponse(invite.getInviteId(), inviteUrl, invite.getExpiresAt(), invite.isExpired(now));
    }
}
