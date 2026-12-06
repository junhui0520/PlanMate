package com.planmate.admin.service;

import com.planmate.admin.dto.ActionLogResponse;
import com.planmate.admin.dto.AdminMemberDetailResponse;
import com.planmate.admin.dto.AdminMemberResponse;
import com.planmate.admin.dto.AdminTripScheduleResponse;
import com.planmate.admin.entity.MemberRestriction;
import com.planmate.admin.entity.MemberViewLog;
import com.planmate.admin.repository.MemberRestrictionRepository;
import com.planmate.admin.repository.MemberViewLogRepository;
import com.planmate.auth.dto.SignupRequest;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.ApiResponse.FieldErrorData;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AdminAccessChecker;
import com.planmate.common.security.TripStatusReader;
import com.planmate.common.security.TripStatusReader.TripStatus;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.community.service.PublicPostService;
import com.planmate.community.service.PublicScheduleReader;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.member.service.MemberService;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.service.ParticipantService;
import com.planmate.trip.dto.TripBasicInfo;
import com.planmate.trip.service.TripService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 관리자 회원 조회 (ADM-01-01 목록·상세·여행·일정, ADM-01-04 관리자 쪽 조치 이력). 약속: contracts/admin.yaml
 * - 모든 메서드는 AdminAccessChecker.requireAdmin()으로 DB의 관리자 역할을 다시 확인한다(주소 단계 검사와 별개).
 * - 탈퇴 처리 중(WITHDRAWN) 회원은 목록·상세에서 뺀다(직접 열면 RESOURCE_NOT_ACCESSIBLE).
 * - 비밀번호 해시·외부 토큰·집 주소·개인 출발 정보는 응답에 넣지 않는다. 이메일은 상세 머리에 마스킹해서만 준다.
 * - 회원 상세를 열 때마다 MEMBER_VIEW_LOG에 1행(일정 펼치기는 기록하지 않음). 로그에는 이메일·검색어를 남기지 않는다.
 * 관리자 목록을 일반 사용자 검색에 재사용하지 않는다(정의서).
 */
@Service
@RequiredArgsConstructor
public class AdminMemberService {

    /** 목록 한 페이지 20명 (A-P19) */
    static final int PAGE_SIZE = 20;
    /** 검색어 1~100자 (A-P19, 앞뒤 공백을 지운 뒤) */
    static final int KEYWORD_MAX = 100;
    private static final Pattern DIGITS = Pattern.compile("\\d+");
    private static final String MSG_INVALID = "입력값을 확인해 주세요.";

    /** 제한 상태 필터: 전체 / 지금 제한 중 / 정상 */
    public enum RestrictionFilter { ALL, RESTRICTED, NORMAL }

    private final AdminAccessChecker adminAccessChecker;
    private final MemberRepository memberRepository;
    private final MemberRestrictionRepository memberRestrictionRepository;
    private final MemberViewLogRepository memberViewLogRepository;
    private final MemberService memberService; // 조치한 관리자 닉네임 (A)
    private final ParticipantService participantService; // 회원의 참여 여행·역할 (A)
    private final TripStatusReader tripStatusReader; // 여행 활성·휴지통 (B 구현)
    private final TripService tripService; // 여행 제목·날짜·지도 제공자 (B)
    private final PublicPostService publicPostService; // 공개·비공개·관리자 비공개 (D)
    private final PublicScheduleReader publicScheduleReader; // 일정 조회 전용 (D)

    /**
     * ADM-01-01 회원 목록. 검색어·가입 유형·제한 상태 중 아무것도 정하지 않으면 전체. 가입일 최신순 20명씩, page는 0부터.
     * 검색어(앞뒤 공백 제거, 1~100자): 숫자만이면 회원 ID 일치 또는 닉네임 포함(Long 범위를 넘으면 닉네임만),
     * '@'가 있으면 가입·로그인과 같은 정규화를 한 이메일과 정확히 일치, 그 밖은 닉네임 포함(영문 대소문자 무시).
     * 제한 상태는 지금 시각으로 판정한다(종료 시각이 지나면 정상).
     */
    @Transactional(readOnly = true)
    public PageResponse<AdminMemberResponse> search(String keyword, Member.Provider provider, RestrictionFilter restriction,
                                                    int page) {
        adminAccessChecker.requireAdmin();
        String trimmed = keyword == null ? "" : keyword.strip();
        if (trimmed.length() > KEYWORD_MAX) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, List.of(new FieldErrorData("keyword", MSG_INVALID)));
        }
        Long memberId = null;
        String nicknameLike = "%";
        String email = null;
        if (!trimmed.isEmpty()) {
            if (trimmed.indexOf('@') >= 0) {
                nicknameLike = null;
                email = SignupRequest.normalizeEmail(trimmed);
            } else {
                nicknameLike = "%" + escapeLike(trimmed.toLowerCase(Locale.ROOT)) + "%";
                memberId = DIGITS.matcher(trimmed).matches() ? parseLongOrNull(trimmed) : null;
            }
        }
        LocalDateTime now = DateTimeUtil.now();
        Page<Member> members = memberRepository.searchForAdmin(Member.Status.ACTIVE, provider, memberId, nicknameLike,
                email, (restriction == null ? RestrictionFilter.ALL : restriction).name(), now,
                PageRequest.of(Math.max(page, 0), PAGE_SIZE));
        List<Long> ids = members.getContent().stream().map(Member::getMemberId).toList();
        Set<Long> restricted = ids.isEmpty() ? Set.of()
                : new HashSet<>(memberRestrictionRepository.findActiveMemberIds(ids, now)); // 한 번에 (N+1 없음)
        return PageResponse.from(members.map(m -> new AdminMemberResponse(m.getMemberId(), m.getNickname(),
                m.getProvider(), m.getCreatedAt(), restricted.contains(m.getMemberId()))));
    }

    /**
     * ADM-01-01·04 회원 상세: 머리(닉네임·회원 ID·가입 유형·마스킹 이메일·가입일), 지금 제한 상태, 조치 이력, 참여 여행.
     * 열 때마다 MEMBER_VIEW_LOG에 1행(관리자 ID·회원 ID·시각)을 남긴다.
     */
    @Transactional
    public AdminMemberDetailResponse findDetail(Long memberId) {
        Long adminId = adminAccessChecker.requireAdmin();
        Member member = requireActiveMember(memberId);
        LocalDateTime now = DateTimeUtil.now();

        List<MemberRestriction> restrictions =
                memberRestrictionRepository.findByMemberIdOrderByStartsAtDescRestrictionIdDesc(memberId);
        AdminMemberDetailResponse.Restriction restriction = restrictions.stream()
                .filter(r -> r.isActiveAt(now))
                .findFirst()
                .map(r -> new AdminMemberDetailResponse.Restriction(true,
                        new AdminMemberDetailResponse.Current(r.getRestrictionId(), r.getReasonCode(),
                                r.getStartsAt(), r.getEndsAt())))
                .orElse(new AdminMemberDetailResponse.Restriction(false, null));

        AdminMemberDetailResponse response = new AdminMemberDetailResponse(member.getMemberId(), member.getNickname(),
                member.getProvider(), maskEmail(member.getEmailNormalized()), member.getCreatedAt(), restriction,
                actionLogs(restrictions), trips(memberId));
        memberViewLogRepository.save(MemberViewLog.of(adminId, memberId, now));
        return response;
    }

    /**
     * ADM-01-01 여행을 눌렀을 때 일정 (조회만, 편집 불가). 그 회원이 지금 그 여행의 참여자인지 다시 확인한다
     * (아니면·없는 여행이면 RESOURCE_NOT_ACCESSIBLE). 휴지통 여행도 목록에 있으므로 볼 수 있다. 열람 기록은 남기지 않는다.
     * 구글 장소 이름을 외부에서 다시 받으므로 트랜잭션 없이 처리한다(외부 호출 동안 DB 연결을 잡지 않음).
     */
    public AdminTripScheduleResponse findSchedule(Long memberId, Long tripId) {
        adminAccessChecker.requireAdmin();
        requireActiveMember(memberId);
        if (participantService.findRole(tripId, memberId).isEmpty()) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        }
        TripBasicInfo basic = tripService.findBasicInfo(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        String title = tripService.findTitles(List.of(tripId)).get(tripId);
        return new AdminTripScheduleResponse(tripId, title, basic.mapProvider(), publicScheduleReader.read(tripId));
    }

    // ===== 내부 =====

    private Member requireActiveMember(Long memberId) {
        return memberRepository.findById(memberId)
                .filter(Member::isActive)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
    }

    // 이용 제한 행 → '이용 제한' 줄 + (해제 사유가 있으면) '관리자 해제' 줄. 기간 만료는 줄을 만들지 않는다. 최신순
    private List<ActionLogResponse> actionLogs(List<MemberRestriction> restrictions) {
        Set<Long> adminIds = new HashSet<>();
        restrictions.forEach(r -> {
            adminIds.add(r.getCreatedBy());
            if (r.isRevoked()) {
                adminIds.add(r.getRevokedBy());
            }
        });
        adminIds.remove(null);
        Map<Long, String> admins = memberService.findNicknames(adminIds); // 한 번에, 지워진·탈퇴 처리 중 관리자는 키 없음
        List<ActionLogResponse> logs = new ArrayList<>();
        for (MemberRestriction r : restrictions) {
            logs.add(new ActionLogResponse(r.getStartsAt(), ActionLogResponse.Action.RESTRICT, r.getReasonCode(),
                    r.getAdminNote(), null, r.getStartsAt(), r.getEndsAt(), nicknameOf(admins, r.getCreatedBy())));
            if (r.isRevoked()) {
                logs.add(new ActionLogResponse(r.getEndsAt(), ActionLogResponse.Action.REVOKE, null, null,
                        r.getRevokeReason(), null, null, nicknameOf(admins, r.getRevokedBy())));
            }
        }
        logs.sort(Comparator.comparing(ActionLogResponse::at, Comparator.nullsLast(Comparator.reverseOrder())));
        return logs;
    }

    // 지금 참여 관계가 있는 여행(활성 먼저, 같은 상태에서는 시작일 최신순). 여행 수가 적어 여행마다 상태·날짜·공개 여부를 읽는다
    private List<AdminMemberDetailResponse.Trip> trips(Long memberId) {
        Map<Long, TripMember.Role> roles = participantService.findMyTripRoles(memberId);
        if (roles.isEmpty()) {
            return List.of();
        }
        Map<Long, String> titles = tripService.findTitles(roles.keySet());
        List<AdminMemberDetailResponse.Trip> trips = new ArrayList<>();
        roles.forEach((tripId, role) -> {
            Optional<TripStatus> status = tripStatusReader.findStatus(tripId);
            Optional<TripBasicInfo> basic = tripService.findBasicInfo(tripId);
            if (status.isEmpty() || basic.isEmpty()) {
                return; // 그사이 영구 삭제된 여행
            }
            trips.add(new AdminMemberDetailResponse.Trip(tripId, titles.get(tripId), role, status.get().name(),
                    publicPostService.findShareStatus(tripId).status(), basic.get().startDate(), basic.get().endDate()));
        });
        trips.sort(Comparator.comparing((AdminMemberDetailResponse.Trip t) -> !TripStatus.ACTIVE.name().equals(t.status()))
                .thenComparing(AdminMemberDetailResponse.Trip::startDate, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(AdminMemberDetailResponse.Trip::tripId, Comparator.reverseOrder()));
        return trips;
    }

    private static String nicknameOf(Map<Long, String> admins, Long adminId) {
        return adminId == null ? null : admins.get(adminId);
    }

    /**
     * 이메일 마스킹 (ADM-01-01 "이메일은 마스킹"): 아이디 부분 앞 2자 + "***"(아이디가 2자 이하면 앞 1자), 도메인은 그대로.
     * 예) jieun@gmail.com → ji***@gmail.com, ab@x.com → a***@x.com. 이메일이 없으면 null(화면 "-").
     */
    static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        String local = email.substring(0, at);
        int keep = local.length() <= 2 ? 1 : 2;
        return local.substring(0, keep) + "***" + email.substring(at);
    }

    // LIKE 특수문자(\ % _)를 글자 그대로 찾게 (쿼리의 escape '\')
    static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static Long parseLongOrNull(String digits) {
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException e) {
            return null; // Long 범위를 넘는 숫자는 닉네임 검색만
        }
    }
}
