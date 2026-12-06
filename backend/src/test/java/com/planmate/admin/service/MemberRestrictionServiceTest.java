package com.planmate.admin.service;

import com.planmate.admin.dto.RestrictionRequest;
import com.planmate.admin.dto.RestrictionRevokeRequest;
import com.planmate.admin.entity.MemberRestriction;
import com.planmate.admin.repository.MemberRestrictionRepository;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AdminAccessChecker;
import com.planmate.member.dto.MyRestrictionResponse;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.notification.service.NotificationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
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

/** ADM-01-02 이용 제한 설정, ADM-01-03 해제, ADM-01-04 내 제한 (DB 없이) */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MemberRestrictionServiceTest {

    private static final Long ADMIN = 1L;
    private static final Long MEMBER = 7L;
    private static final Long RESTRICTION = 31L;

    @Mock private AdminAccessChecker adminAccessChecker;
    @Mock private MemberRepository memberRepository;
    @Mock private MemberRestrictionRepository memberRestrictionRepository;
    @Mock private NotificationService notificationService;

    @InjectMocks
    private MemberRestrictionService service;

    // ===== ADM-01-02 설정

    @Test
    void 제한은_지금_시작해_기간만큼이고_메모는_앞뒤_공백을_지워_저장하고_본인에게_알린다() {
        givenAdmin();
        givenLockedMember(member(MEMBER, false, true));
        given(memberRestrictionRepository.save(any())).willAnswer(inv -> withId(inv.getArgument(0), RESTRICTION));

        for (int days : List.of(1, 3, 7, 30)) {
            LocalDateTime before = LocalDateTime.now();
            Long id = service.restrict(MEMBER, new RestrictionRequest(MemberRestriction.Reason.ETC, "  광고 링크 반복 게시  ", days));
            assertThat(id).isEqualTo(RESTRICTION);

            ArgumentCaptor<MemberRestriction> captor = ArgumentCaptor.forClass(MemberRestriction.class);
            verify(memberRestrictionRepository, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
            MemberRestriction saved = captor.getValue();
            assertThat(saved.getMemberId()).isEqualTo(MEMBER);
            assertThat(saved.getReasonCode()).isEqualTo(MemberRestriction.Reason.ETC);
            assertThat(saved.getAdminNote()).isEqualTo("광고 링크 반복 게시");
            assertThat(saved.getCreatedBy()).isEqualTo(ADMIN);
            assertThat(saved.getStartsAt()).isAfterOrEqualTo(before).isBeforeOrEqualTo(LocalDateTime.now());
            assertThat(Duration.between(saved.getStartsAt(), saved.getEndsAt())).isEqualTo(Duration.ofDays(days));
            assertThat(saved.getRevokedBy()).isNull();
            assertThat(saved.getRevokeReason()).isNull();
        }
        verify(notificationService, org.mockito.Mockito.times(4)).notifyRestricted(MEMBER, RESTRICTION);
    }

    @Test
    void 관리자_재확인_회원_행_잠금_활성_제한_재검사_저장_알림_순서() {
        givenAdmin();
        givenLockedMember(member(MEMBER, false, true));
        given(memberRestrictionRepository.save(any())).willAnswer(inv -> withId(inv.getArgument(0), RESTRICTION));

        service.restrict(MEMBER, request());

        InOrder order = inOrder(adminAccessChecker, memberRepository, memberRestrictionRepository, notificationService);
        order.verify(adminAccessChecker).requireAdmin();
        order.verify(adminAccessChecker).requireRecentReauth(ADMIN);
        order.verify(memberRepository).findByIdForUpdate(MEMBER);
        order.verify(memberRestrictionRepository).existsActive(eq(MEMBER), any());
        order.verify(memberRestrictionRepository).save(any());
        order.verify(notificationService).notifyRestricted(MEMBER, RESTRICTION);
    }

    @Test
    void 재확인이_없거나_5분이_지나면_회원을_읽지_않고_거부() {
        givenAdmin();
        willThrow(new BusinessException(ErrorCode.ADMIN_REAUTH_REQUIRED)).given(adminAccessChecker).requireRecentReauth(ADMIN);

        assertCode(() -> service.restrict(MEMBER, request()), ErrorCode.ADMIN_REAUTH_REQUIRED);
        assertCode(() -> service.revoke(MEMBER, RESTRICTION, new RestrictionRevokeRequest("오처리 확인")),
                ErrorCode.ADMIN_REAUTH_REQUIRED);
        verifyNoInteractions(memberRepository, memberRestrictionRepository, notificationService);
    }

    @Test
    void 일반_회원이_부르면_ADMIN_ONLY() {
        given(adminAccessChecker.requireAdmin()).willThrow(new BusinessException(ErrorCode.ADMIN_ONLY));

        assertCode(() -> service.restrict(MEMBER, request()), ErrorCode.ADMIN_ONLY);
        verify(adminAccessChecker, never()).requireRecentReauth(any());
        verifyNoInteractions(memberRepository, memberRestrictionRepository);
    }

    @Test
    void 관리자_계정은_자기_자신도_포함해_제한할_수_없다() {
        givenAdmin();
        givenLockedMember(member(MEMBER, true, true));
        given(memberRepository.findByIdForUpdate(ADMIN)).willReturn(Optional.of(member(ADMIN, true, true)));

        assertCode(() -> service.restrict(MEMBER, request()), ErrorCode.RESTRICTION_ADMIN_TARGET);
        assertCode(() -> service.restrict(ADMIN, request()), ErrorCode.RESTRICTION_ADMIN_TARGET);
        verify(memberRestrictionRepository, never()).save(any());
        verifyNoInteractions(notificationService);
    }

    @Test
    void 없는_회원이나_탈퇴_처리_중_회원은_404() {
        givenAdmin();
        givenLockedMember(member(MEMBER, false, false));
        given(memberRepository.findByIdForUpdate(99L)).willReturn(Optional.empty());

        assertCode(() -> service.restrict(MEMBER, request()), ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        assertCode(() -> service.restrict(99L, request()), ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        verify(memberRestrictionRepository, never()).save(any());
    }

    @Test
    void 지금_제한_중이면_새로_만들지_않는다() {
        givenAdmin();
        givenLockedMember(member(MEMBER, false, true));
        given(memberRestrictionRepository.existsActive(eq(MEMBER), any())).willReturn(true);

        assertCode(() -> service.restrict(MEMBER, request()), ErrorCode.RESTRICTION_ALREADY_ACTIVE);
        verify(memberRestrictionRepository, never()).save(any());
        verifyNoInteractions(notificationService);
    }

    // ===== ADM-01-03 해제

    @Test
    void 해제는_종료_시각을_지금으로_바꾸고_해제한_관리자와_사유를_남기고_본인에게_알린다() {
        givenAdmin();
        givenActiveMember(MEMBER);
        LocalDateTime now = LocalDateTime.now();
        MemberRestriction r = restriction(MEMBER, now.minusDays(1), now.plusDays(6), null);
        given(memberRestrictionRepository.findByIdForUpdate(RESTRICTION)).willReturn(Optional.of(r));

        service.revoke(MEMBER, RESTRICTION, new RestrictionRevokeRequest("  오처리 확인  "));

        assertThat(r.getEndsAt()).isAfterOrEqualTo(now).isBeforeOrEqualTo(LocalDateTime.now());
        assertThat(r.getRevokedBy()).isEqualTo(ADMIN);
        assertThat(r.getRevokeReason()).isEqualTo("오처리 확인");
        assertThat(r.isActiveAt(LocalDateTime.now().plusSeconds(1))).isFalse();
        InOrder order = inOrder(adminAccessChecker, memberRestrictionRepository, notificationService);
        order.verify(adminAccessChecker).requireRecentReauth(ADMIN);
        order.verify(memberRestrictionRepository).findByIdForUpdate(RESTRICTION);
        order.verify(notificationService).notifyRestrictionRevoked(MEMBER, RESTRICTION);
    }

    @Test
    void 다른_관리자가_먼저_해제했으면_이미_종료보다_먼저_동시_처리_오류() {
        givenAdmin();
        givenActiveMember(MEMBER);
        LocalDateTime now = LocalDateTime.now();
        // 해제된 행은 종료 시각도 지났지만 '다른 관리자가 먼저 처리'로 알려야 한다
        MemberRestriction revoked = restriction(MEMBER, now.minusDays(2), now.minusMinutes(1), "먼저 해제");
        given(memberRestrictionRepository.findByIdForUpdate(RESTRICTION)).willReturn(Optional.of(revoked));

        assertCode(() -> service.revoke(MEMBER, RESTRICTION, new RestrictionRevokeRequest("오처리 확인")),
                ErrorCode.RESTRICTION_ALREADY_PROCESSED);
        assertThat(revoked.getRevokeReason()).isEqualTo("먼저 해제");
        verifyNoInteractions(notificationService);
    }

    @Test
    void 기간이_끝난_제한은_이미_종료() {
        givenAdmin();
        givenActiveMember(MEMBER);
        LocalDateTime now = LocalDateTime.now();
        MemberRestriction expired = restriction(MEMBER, now.minusDays(8), now.minusDays(1), null);
        given(memberRestrictionRepository.findByIdForUpdate(RESTRICTION)).willReturn(Optional.of(expired));

        assertCode(() -> service.revoke(MEMBER, RESTRICTION, new RestrictionRevokeRequest("오처리 확인")),
                ErrorCode.RESTRICTION_ALREADY_ENDED);
        assertThat(expired.getRevokedBy()).isNull();
        verifyNoInteractions(notificationService);
    }

    @Test
    void 없는_제한이나_다른_회원의_제한_탈퇴_처리_중_회원은_404() {
        givenAdmin();
        givenActiveMember(MEMBER);
        LocalDateTime now = LocalDateTime.now();
        given(memberRestrictionRepository.findByIdForUpdate(RESTRICTION))
                .willReturn(Optional.of(restriction(8L, now.minusDays(1), now.plusDays(1), null)));
        given(memberRestrictionRepository.findByIdForUpdate(99L)).willReturn(Optional.empty());
        given(memberRepository.findById(9L)).willReturn(Optional.of(member(9L, false, false)));

        RestrictionRevokeRequest request = new RestrictionRevokeRequest("오처리 확인");
        assertCode(() -> service.revoke(MEMBER, RESTRICTION, request), ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        assertCode(() -> service.revoke(MEMBER, 99L, request), ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        assertCode(() -> service.revoke(9L, RESTRICTION, request), ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        verifyNoInteractions(notificationService);
    }

    // ===== ADM-01-04 내 제한

    @Test
    void 내_제한은_지금_제한_중인_첫_행만_관리자_메모_없이() {
        LocalDateTime now = LocalDateTime.now();
        MemberRestriction r = restriction(MEMBER, now.minusDays(1), now.plusDays(6), null);
        given(memberRestrictionRepository.findActive(eq(MEMBER), any())).willReturn(List.of(r));
        given(memberRestrictionRepository.findActive(eq(8L), any())).willReturn(List.of());

        assertThat(service.findMyActive(MEMBER)).contains(
                new MyRestrictionResponse(RESTRICTION, MemberRestriction.Reason.SPAM, r.getStartsAt(), r.getEndsAt()));
        assertThat(service.findMyActive(8L)).isEmpty();
        verifyNoInteractions(adminAccessChecker);
    }

    @Test
    void 쓰기는_트랜잭션_읽기는_읽기_전용() throws Exception {
        assertThat(MemberRestrictionService.class.getMethod("restrict", Long.class, RestrictionRequest.class)
                .getAnnotation(Transactional.class).readOnly()).isFalse();
        assertThat(MemberRestrictionService.class.getMethod("revoke", Long.class, Long.class, RestrictionRevokeRequest.class)
                .getAnnotation(Transactional.class).readOnly()).isFalse();
        assertThat(MemberRestrictionService.class.getMethod("findMyActive", Long.class)
                .getAnnotation(Transactional.class).readOnly()).isTrue();
    }

    // ===== 도우미

    private void givenAdmin() {
        given(adminAccessChecker.requireAdmin()).willReturn(ADMIN);
    }

    private void givenLockedMember(Member member) {
        given(memberRepository.findByIdForUpdate(member.getMemberId())).willReturn(Optional.of(member));
    }

    private void givenActiveMember(Long id) {
        given(memberRepository.findById(id)).willReturn(Optional.of(member(id, false, true)));
    }

    private static RestrictionRequest request() {
        return new RestrictionRequest(MemberRestriction.Reason.SPAM, "광고 링크를 반복해서 올림", 7);
    }

    private static Member member(Long id, boolean admin, boolean active) {
        Member member = Member.createEmailMember("회원" + id, "m" + id + "@example.com", "{bcrypt}hash");
        ReflectionTestUtils.setField(member, "memberId", id);
        ReflectionTestUtils.setField(member, "systemRole", admin ? Member.SystemRole.ADMIN : Member.SystemRole.USER);
        ReflectionTestUtils.setField(member, "status", active ? Member.Status.ACTIVE : Member.Status.WITHDRAWN);
        return member;
    }

    private static MemberRestriction restriction(Long memberId, LocalDateTime startsAt, LocalDateTime endsAt,
                                                 String revokeReason) {
        MemberRestriction r = BeanUtils.instantiateClass(MemberRestriction.class);
        ReflectionTestUtils.setField(r, "restrictionId", RESTRICTION);
        ReflectionTestUtils.setField(r, "memberId", memberId);
        ReflectionTestUtils.setField(r, "reasonCode", MemberRestriction.Reason.SPAM);
        ReflectionTestUtils.setField(r, "adminNote", "관리자만 보는 메모");
        ReflectionTestUtils.setField(r, "startsAt", startsAt);
        ReflectionTestUtils.setField(r, "endsAt", endsAt);
        ReflectionTestUtils.setField(r, "createdBy", ADMIN);
        if (revokeReason != null) {
            ReflectionTestUtils.setField(r, "revokedBy", 2L);
            ReflectionTestUtils.setField(r, "revokeReason", revokeReason);
        }
        return r;
    }

    private static MemberRestriction withId(MemberRestriction r, Long id) {
        ReflectionTestUtils.setField(r, "restrictionId", id);
        return r;
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(code);
    }
}
