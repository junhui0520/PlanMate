package com.planmate.admin.service;

import com.planmate.admin.dto.ActionLogResponse;
import com.planmate.admin.dto.AdminMemberDetailResponse;
import com.planmate.admin.dto.AdminMemberResponse;
import com.planmate.admin.dto.AdminTripScheduleResponse;
import com.planmate.admin.entity.MemberRestriction;
import com.planmate.admin.entity.MemberViewLog;
import com.planmate.admin.repository.MemberRestrictionRepository;
import com.planmate.admin.repository.MemberViewLogRepository;
import com.planmate.admin.service.AdminMemberService.RestrictionFilter;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AdminAccessChecker;
import com.planmate.common.security.TripStatusReader;
import com.planmate.common.security.TripStatusReader.TripStatus;
import com.planmate.community.dto.PostDetailResponse;
import com.planmate.community.dto.PostShareStatusResponse;
import com.planmate.community.service.PublicPostService;
import com.planmate.community.service.PublicScheduleReader;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.member.service.MemberService;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.service.ParticipantService;
import com.planmate.trip.dto.TripBasicInfo;
import com.planmate.trip.service.TripService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** ADM-01-01 관리자 회원 목록·상세·일정, ADM-01-04 조치 이력 (DB 없이) */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AdminMemberServiceTest {

    private static final Long ADMIN = 1L;
    private static final Long MEMBER = 10023L;

    @Mock private AdminAccessChecker adminAccessChecker;
    @Mock private MemberRepository memberRepository;
    @Mock private MemberRestrictionRepository memberRestrictionRepository;
    @Mock private MemberViewLogRepository memberViewLogRepository;
    @Mock private MemberService memberService;
    @Mock private ParticipantService participantService;
    @Mock private TripStatusReader tripStatusReader;
    @Mock private TripService tripService;
    @Mock private PublicPostService publicPostService;
    @Mock private PublicScheduleReader publicScheduleReader;

    @InjectMocks
    private AdminMemberService adminMemberService;

    // ===== ADM-01-01 목록

    @Test
    void 검색어가_없으면_전체이고_한_페이지의_제한_상태를_한_번에_읽는다() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        Member a = member(MEMBER, "지은", "jieun@gmail.com");
        Member b = member(10022L, "민수", null);
        givenSearchResult(List.of(a, b));
        given(memberRestrictionRepository.findActiveMemberIds(eq(List.of(MEMBER, 10022L)), any())).willReturn(List.of(MEMBER));

        PageResponse<AdminMemberResponse> page = adminMemberService.search(null, null, RestrictionFilter.ALL, 0);

        verify(memberRepository).searchForAdmin(eq(Member.Status.ACTIVE), isNull(), isNull(), eq("%"), isNull(), eq("ALL"),
                any(), eq(PageRequest.of(0, 20)));
        assertThat(page.content()).extracting(AdminMemberResponse::restricted).containsExactly(true, false);
        assertThat(page.size()).isEqualTo(20);
    }

    @Test
    void 숫자만이면_회원ID_또는_닉네임이고_Long을_넘으면_닉네임만() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        givenSearchResult(List.of());

        adminMemberService.search(" 10023 ", null, RestrictionFilter.ALL, 0);
        verify(memberRepository).searchForAdmin(any(), isNull(), eq(10023L), eq("%10023%"), isNull(), anyString(), any(), any());

        adminMemberService.search("99999999999999999999", null, RestrictionFilter.ALL, 0);
        verify(memberRepository).searchForAdmin(any(), isNull(), isNull(), eq("%99999999999999999999%"), isNull(), anyString(),
                any(), any());
    }

    @Test
    void 골뱅이가_있으면_가입과_같은_정규화로_이메일만_정확히() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        givenSearchResult(List.of());

        adminMemberService.search("  JiEun+Trip@Gmail.COM ", Member.Provider.EMAIL, RestrictionFilter.NORMAL, 2);

        verify(memberRepository).searchForAdmin(eq(Member.Status.ACTIVE), eq(Member.Provider.EMAIL), isNull(), isNull(),
                eq("jieun+trip@gmail.com"), eq("NORMAL"), any(), eq(PageRequest.of(2, 20)));
    }

    @Test
    void 닉네임_검색은_소문자로_LIKE_특수문자를_글자_그대로() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        givenSearchResult(List.of());

        adminMemberService.search("Kim_100%", null, RestrictionFilter.RESTRICTED, 0);

        verify(memberRepository).searchForAdmin(any(), isNull(), isNull(), eq("%kim\\_100\\%%"), isNull(), eq("RESTRICTED"),
                any(), any());
    }

    @Test
    void 검색어가_100자를_넘으면_INVALID_INPUT이고_조회하지_않는다() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        givenSearchResult(List.of());

        assertThatThrownBy(() -> adminMemberService.search("가".repeat(101), null, RestrictionFilter.ALL, 0))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT);
        adminMemberService.search(" " + "가".repeat(100) + " ", null, RestrictionFilter.ALL, 0); // 앞뒤 공백 빼고 100자는 통과
        verify(memberRepository).searchForAdmin(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 관리자가_아니면_목록을_읽지_않는다() {
        willThrow(new BusinessException(ErrorCode.ADMIN_ONLY)).given(adminAccessChecker).requireAdmin();

        assertThatThrownBy(() -> adminMemberService.search(null, null, RestrictionFilter.ALL, 0))
                .extracting("errorCode").isEqualTo(ErrorCode.ADMIN_ONLY);
        verifyNoInteractions(memberRepository);
    }

    // ===== ADM-01-01·04 상세

    @Test
    void 상세는_마스킹_이메일_제한_상태_이력_여행을_주고_열람_기록을_1행_남긴다() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        given(memberRepository.findById(MEMBER)).willReturn(Optional.of(member(MEMBER, "지은", "jieun@gmail.com")));
        LocalDateTime now = LocalDateTime.now();
        MemberRestriction active = restriction(2L, MemberRestriction.Reason.SPAM, now.minusDays(1), now.plusDays(6),
                "광고 링크 반복", 7L, null, null);
        MemberRestriction revoked = restriction(1L, MemberRestriction.Reason.ABUSE, now.minusDays(30), now.minusDays(28),
                "욕설", 7L, 8L, "오처리 확인");
        MemberRestriction expired = restriction(0L, MemberRestriction.Reason.ETC, now.minusDays(60), now.minusDays(59),
                null, 9L, null, null);
        given(memberRestrictionRepository.findByMemberIdOrderByStartsAtDescRestrictionIdDesc(MEMBER))
                .willReturn(List.of(active, revoked, expired));
        given(memberService.findNicknames(any())).willReturn(Map.of(7L, "운영자1", 8L, "운영자2")); // 9는 지워진 관리자
        givenTrips();

        AdminMemberDetailResponse detail = adminMemberService.findDetail(MEMBER);

        assertThat(detail.maskedEmail()).isEqualTo("ji***@gmail.com");
        assertThat(detail.restriction().restricted()).isTrue();
        assertThat(detail.restriction().current().reasonCode()).isEqualTo(MemberRestriction.Reason.SPAM);
        assertThat(detail.restriction().current().restrictionId()).isEqualTo(2L); // [제한 해제]용 (ADM-01-03)
        // 이력: 이용 제한 3줄 + 관리자 해제 1줄(기간 만료는 줄 없음), 최신순
        assertThat(detail.actions()).extracting(ActionLogResponse::action).containsExactly(
                ActionLogResponse.Action.RESTRICT, ActionLogResponse.Action.REVOKE,
                ActionLogResponse.Action.RESTRICT, ActionLogResponse.Action.RESTRICT);
        ActionLogResponse revokeLine = detail.actions().get(1);
        assertThat(revokeLine.at()).isEqualTo(revoked.getEndsAt()); // 해제 사유가 있는 행의 종료 시각
        assertThat(revokeLine.revokeReason()).isEqualTo("오처리 확인");
        assertThat(revokeLine.startsAt()).isNull(); // 화면 "-"
        assertThat(revokeLine.adminNickname()).isEqualTo("운영자2");
        ActionLogResponse firstRestrict = detail.actions().get(0);
        assertThat(firstRestrict.at()).isEqualTo(active.getStartsAt());
        assertThat(firstRestrict.adminNote()).isEqualTo("광고 링크 반복");
        assertThat(detail.actions().get(3).adminNickname()).isNull(); // 지워진 관리자 → 화면 "-"
        // 여행: 활성 먼저, 공개 상태
        assertThat(detail.trips()).extracting(AdminMemberDetailResponse.Trip::tripId).containsExactly(21L, 22L);
        assertThat(detail.trips()).extracting(AdminMemberDetailResponse.Trip::shareStatus)
                .containsExactly(PostShareStatusResponse.Status.ADMIN_HIDDEN, PostShareStatusResponse.Status.NONE);
        // 열람 기록 1행
        ArgumentCaptor<MemberViewLog> log = ArgumentCaptor.forClass(MemberViewLog.class);
        verify(memberViewLogRepository).save(log.capture());
        assertThat(log.getValue().getAdminId()).isEqualTo(ADMIN);
        assertThat(log.getValue().getMemberId()).isEqualTo(MEMBER);
        assertThat(log.getValue().getViewedAt()).isNotNull();
    }

    @Test
    void 제한이_없으면_정상이고_소셜_회원은_이메일_null() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        given(memberRepository.findById(MEMBER)).willReturn(Optional.of(member(MEMBER, "지은", null)));
        given(memberRestrictionRepository.findByMemberIdOrderByStartsAtDescRestrictionIdDesc(MEMBER)).willReturn(List.of());
        given(participantService.findMyTripRoles(MEMBER)).willReturn(Map.of());

        AdminMemberDetailResponse detail = adminMemberService.findDetail(MEMBER);

        assertThat(detail.maskedEmail()).isNull();
        assertThat(detail.restriction().restricted()).isFalse();
        assertThat(detail.restriction().current()).isNull();
        assertThat(detail.actions()).isEmpty();
        assertThat(detail.trips()).isEmpty();
    }

    @Test
    void 탈퇴_처리_중이거나_없는_회원은_RESOURCE_NOT_ACCESSIBLE이고_열람_기록_없음() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        Member withdrawn = member(MEMBER, "지은", "jieun@gmail.com");
        withdrawn.withdraw(LocalDateTime.now());
        given(memberRepository.findById(MEMBER)).willReturn(Optional.of(withdrawn));
        given(memberRepository.findById(99L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> adminMemberService.findDetail(MEMBER))
                .extracting("errorCode").isEqualTo(ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        assertThatThrownBy(() -> adminMemberService.findDetail(99L))
                .extracting("errorCode").isEqualTo(ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        verify(memberViewLogRepository, never()).save(any());
    }

    @Test
    void 이메일_마스킹_경계() {
        assertThat(AdminMemberService.maskEmail("jieun@gmail.com")).isEqualTo("ji***@gmail.com");
        assertThat(AdminMemberService.maskEmail("abc@x.com")).isEqualTo("ab***@x.com");
        assertThat(AdminMemberService.maskEmail("ab@x.com")).isEqualTo("a***@x.com");
        assertThat(AdminMemberService.maskEmail("a@x.com")).isEqualTo("a***@x.com");
        assertThat(AdminMemberService.maskEmail(null)).isNull();
    }

    // ===== ADM-01-01 일정

    @Test
    void 일정은_그_회원이_참여자일_때만_조회_전용으로_주고_열람_기록은_없다() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
        given(memberRepository.findById(MEMBER)).willReturn(Optional.of(member(MEMBER, "지은", null)));
        given(participantService.findRole(21L, MEMBER)).willReturn(Optional.of(TripMember.Role.EDITOR));
        given(tripService.findBasicInfo(21L)).willReturn(Optional.of(basic(LocalDate.of(2026, 11, 20))));
        given(tripService.findTitles(List.of(21L))).willReturn(Map.of(21L, "도쿄"));
        List<PostDetailResponse.PublicDay> days = List.of(new PostDetailResponse.PublicDay(1, List.of()));
        given(publicScheduleReader.read(21L)).willReturn(days);

        AdminTripScheduleResponse schedule = adminMemberService.findSchedule(MEMBER, 21L);

        assertThat(schedule.title()).isEqualTo("도쿄");
        assertThat(schedule.mapProvider()).isEqualTo("GOOGLE");
        assertThat(schedule.days()).isEqualTo(days);
        verifyNoInteractions(memberViewLogRepository);

        given(participantService.findRole(30L, MEMBER)).willReturn(Optional.empty());
        assertThatThrownBy(() -> adminMemberService.findSchedule(MEMBER, 30L))
                .extracting("errorCode").isEqualTo(ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        verify(publicScheduleReader, never()).read(30L);
    }

    @Test
    void 트랜잭션_조건() throws NoSuchMethodException {
        assertThat(AdminMemberService.class.getMethod("search", String.class, Member.Provider.class, RestrictionFilter.class,
                int.class).getAnnotation(Transactional.class).readOnly()).isTrue();
        Transactional detail = AdminMemberService.class.getMethod("findDetail", Long.class).getAnnotation(Transactional.class);
        assertThat(detail).isNotNull();
        assertThat(detail.readOnly()).isFalse(); // 열람 기록을 쓴다
        assertThat(AdminMemberService.class.getMethod("findSchedule", Long.class, Long.class)
                .getAnnotation(Transactional.class)).isNull(); // 외부 호출 동안 DB 연결을 잡지 않음
    }

    // ===== 준비

    private void givenSearchResult(List<Member> members) {
        given(memberRepository.searchForAdmin(any(), any(), any(), any(), any(), any(), any(), any(Pageable.class)))
                .willAnswer(invocation -> new PageImpl<>(members, invocation.getArgument(7), members.size()));
    }

    // 회원이 참여한 여행: 21 활성(편집, 관리자 비공개) / 22 휴지통(소유, 게시 없음)
    private void givenTrips() {
        given(participantService.findMyTripRoles(MEMBER)).willReturn(Map.of(22L, TripMember.Role.OWNER, 21L, TripMember.Role.EDITOR));
        given(tripService.findTitles(any())).willReturn(Map.of(21L, "도쿄", 22L, "오사카"));
        given(tripStatusReader.findStatus(21L)).willReturn(Optional.of(TripStatus.ACTIVE));
        given(tripStatusReader.findStatus(22L)).willReturn(Optional.of(TripStatus.TRASHED));
        given(tripService.findBasicInfo(21L)).willReturn(Optional.of(basic(LocalDate.of(2026, 11, 20))));
        given(tripService.findBasicInfo(22L)).willReturn(Optional.of(basic(LocalDate.of(2026, 12, 5))));
        given(publicPostService.findShareStatus(21L)).willReturn(
                new PostShareStatusResponse(PostShareStatusResponse.Status.ADMIN_HIDDEN, 5L, null, null));
        given(publicPostService.findShareStatus(22L)).willReturn(PostShareStatusResponse.NONE);
    }

    private static TripBasicInfo basic(LocalDate start) {
        return new TripBasicInfo(2, start, start.plusDays(3), "JP", 1L, "도쿄", "GOOGLE", "TRANSIT_WALK");
    }

    private static Member member(Long id, String nickname, String email) {
        Member member = email == null
                ? Member.createSocialMember(Member.Provider.KAKAO, "kakao-" + id, nickname)
                : Member.createEmailMember(nickname, email, "{bcrypt}hash");
        ReflectionTestUtils.setField(member, "memberId", id);
        ReflectionTestUtils.setField(member, "createdAt", LocalDateTime.of(2026, 3, 2, 10, 0));
        return member;
    }

    private static MemberRestriction restriction(Long id, MemberRestriction.Reason reason, LocalDateTime startsAt,
                                                 LocalDateTime endsAt, String note, Long createdBy, Long revokedBy,
                                                 String revokeReason) {
        MemberRestriction r = org.springframework.beans.BeanUtils.instantiateClass(MemberRestriction.class);
        ReflectionTestUtils.setField(r, "restrictionId", id);
        ReflectionTestUtils.setField(r, "memberId", MEMBER);
        ReflectionTestUtils.setField(r, "reasonCode", reason);
        ReflectionTestUtils.setField(r, "adminNote", note);
        ReflectionTestUtils.setField(r, "startsAt", startsAt);
        ReflectionTestUtils.setField(r, "endsAt", endsAt);
        ReflectionTestUtils.setField(r, "createdBy", createdBy);
        ReflectionTestUtils.setField(r, "revokedBy", revokedBy);
        ReflectionTestUtils.setField(r, "revokeReason", revokeReason);
        return r;
    }
}
