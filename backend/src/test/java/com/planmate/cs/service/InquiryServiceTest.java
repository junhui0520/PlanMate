package com.planmate.cs.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.AdminAccessChecker;
import com.planmate.cs.dto.InquiryAnswerRequest;
import com.planmate.cs.dto.InquiryRequest;
import com.planmate.cs.dto.InquiryResponse;
import com.planmate.cs.entity.Inquiry;
import com.planmate.cs.entity.Inquiry.Category;
import com.planmate.cs.repository.InquiryRepository;
import com.planmate.cs.service.InquiryService.StatusFilter;
import com.planmate.member.service.MemberService;
import com.planmate.notification.service.NotificationService;

/**
 * ADM-05-01 1:1 문의 등록·수정·삭제, ADM-05-02 내 문의 내역, ADM-06-01·02 관리자 목록·답변 서버 확인.
 * DB·A 로그인·관리자 검사·닉네임은 가짜(Mock).
 */
class InquiryServiceTest {

    private static final Long ME = 7L;
    private static final Long OTHER = 8L;
    private static final String BODY = "로그인이 자꾸 풀려요. 확인 부탁드려요.";

    private InquiryRepository repo;
    private AdminAccessChecker admin;
    private MemberService members;
    private NotificationService notifications;
    private InquiryService service;

    @BeforeEach
    void setUp() {
        repo = mock(InquiryRepository.class);
        AccountStatusChecker account = mock(AccountStatusChecker.class);
        when(account.requireLoginMemberId()).thenReturn(ME);
        when(repo.save(any())).thenAnswer(inv -> {
            Inquiry i = inv.getArgument(0);
            ReflectionTestUtils.setField(i, "inquiryId", 1L);
            return i;
        });
        admin = mock(AdminAccessChecker.class);
        members = mock(MemberService.class);
        notifications = mock(NotificationService.class);
        service = new InquiryService(repo, account, admin, members, notifications);
    }

    private static Inquiry inquiry(long id, Long requester, String answer) {
        Inquiry i = Inquiry.create(requester, Category.ACCOUNT, "로그인 문의", BODY);
        ReflectionTestUtils.setField(i, "inquiryId", id);
        ReflectionTestUtils.setField(i, "answer", answer);
        return i;
    }

    private static BusinessException assertCode(ErrorCode code, Runnable r) {
        BusinessException e = assertThrows(BusinessException.class, r::run);
        assertEquals(code, e.getErrorCode());
        return e;
    }

    private static void assertField(String field, String message, Runnable r) {
        BusinessException e = assertCode(ErrorCode.INVALID_INPUT, r);
        assertEquals(field, e.getFieldErrors().get(0).field());
        assertEquals(message, e.getFieldErrors().get(0).message());
    }

    // ===== ADM-05-01 등록

    @Test
    void 등록하면_접수_상태로_저장되고_앞뒤_공백과_제어문자를_정리한다() {
        InquiryResponse res = service.create(new InquiryRequest(Category.RESTRICTION,
                "  이용 제한\t이의\n신청 ", "  첫 줄\r\n둘째 줄\u0007끝  "));
        assertEquals(Category.RESTRICTION, res.category());
        assertEquals("이용 제한 이의 신청", res.title());
        assertEquals("첫 줄\n둘째 줄 끝", res.body());
        assertEquals(InquiryResponse.RECEIVED, res.status());
        assertNull(res.answer());
    }

    @Test
    void 같은_회원이_1분_안에_다시_등록하면_막고_남은_시간을_알려_준다() {
        when(repo.findLastCreatedAt(ME)).thenReturn(LocalDateTime.now().minusSeconds(20));
        BusinessException e = assertCode(ErrorCode.INQUIRY_TOO_FAST,
                () -> service.create(new InquiryRequest(Category.BUG, "오류 신고", BODY)));
        assertTrue(e.getRetryAfter().getSeconds() > 0 && e.getRetryAfter().getSeconds() <= 40);
        verify(repo, never()).save(any());
    }

    @Test
    void 등록하고_1분이_지나면_다시_등록할_수_있다() {
        when(repo.findLastCreatedAt(ME)).thenReturn(LocalDateTime.now().minusSeconds(61));
        service.create(new InquiryRequest(Category.ETC, "기타 문의", BODY));
        verify(repo).save(any());
    }

    @Test
    void 제목은_공백을_뺀_2자부터_100자까지() {
        assertField("title", "제목은 2~100자로 입력해 주세요.",
                () -> service.create(new InquiryRequest(Category.ETC, "  가  ", BODY)));
        assertField("title", "제목은 2~100자로 입력해 주세요.",
                () -> service.create(new InquiryRequest(Category.ETC, "가".repeat(101), BODY)));
        service.create(new InquiryRequest(Category.ETC, "가".repeat(100), BODY));
    }

    @Test
    void 본문은_공백을_뺀_10자부터_3000자까지() {
        assertField("body", "본문은 10자 이상 입력해 주세요.",
                () -> service.create(new InquiryRequest(Category.ETC, "제목", "  아홉 글자입니다  ")));
        assertField("body", "본문은 10자 이상 입력해 주세요.",
                () -> service.create(new InquiryRequest(Category.ETC, "제목", "가".repeat(3001))));
        service.create(new InquiryRequest(Category.ETC, "제목", "가".repeat(3000)));
    }

    @Test
    void 유형이_없으면_입력값_오류() {
        assertCode(ErrorCode.INVALID_INPUT, () -> service.create(new InquiryRequest(null, "제목", BODY)));
    }

    // ===== ADM-05-02 목록·상세

    @Test
    void 내_문의_목록은_10개씩_최신순으로_내_것만_읽는다() {
        Inquiry answered = inquiry(2, ME, "확인했어요. 다시 로그인해 주세요.");
        Inquiry received = inquiry(1, ME, null);
        when(repo.findByRequesterIdOrderByCreatedAtDescInquiryIdDesc(eq(ME), eq(PageRequest.of(1, 10))))
                .thenReturn(new PageImpl<>(List.of(answered, received), PageRequest.of(1, 10), 12));

        PageResponse<InquiryResponse.Summary> page = service.getMyInquiries(1);
        assertEquals(2, page.content().size());
        assertEquals(InquiryResponse.ANSWERED, page.content().get(0).status());
        assertEquals(InquiryResponse.RECEIVED, page.content().get(1).status());
        assertEquals(12, page.totalElements());
        assertEquals(2, page.totalPages());
    }

    @Test
    void 남의_문의는_볼_수_없다() {
        when(repo.findById(5L)).thenReturn(Optional.of(inquiry(5, OTHER, null)));
        assertCode(ErrorCode.INQUIRY_FORBIDDEN, () -> service.getMyInquiry(5L));
        assertCode(ErrorCode.INQUIRY_FORBIDDEN,
                () -> service.update(5L, new InquiryRequest(Category.ETC, "제목", BODY)));
        assertCode(ErrorCode.INQUIRY_FORBIDDEN, () -> service.delete(5L));
    }

    @Test
    void 탈퇴로_주인이_비워진_문의도_볼_수_없다() {
        when(repo.findById(5L)).thenReturn(Optional.of(inquiry(5, null, null)));
        assertCode(ErrorCode.INQUIRY_FORBIDDEN, () -> service.getMyInquiry(5L));
    }

    @Test
    void 없는_문의는_공통_안내() {
        when(repo.findById(5L)).thenReturn(Optional.empty());
        assertCode(ErrorCode.RESOURCE_NOT_ACCESSIBLE, () -> service.getMyInquiry(5L));
    }

    @Test
    void 상세에는_답변이_들어간다() {
        when(repo.findById(5L)).thenReturn(Optional.of(inquiry(5, ME, "답변\n<b>입니다</b>")));
        InquiryResponse res = service.getMyInquiry(5L);
        assertEquals(InquiryResponse.ANSWERED, res.status());
        assertEquals("답변\n<b>입니다</b>", res.answer());
    }

    // ===== ADM-05-01 수정·삭제

    @Test
    void 접수_상태면_수정된다() {
        Inquiry i = inquiry(5, ME, null);
        when(repo.findById(5L)).thenReturn(Optional.of(i));
        InquiryResponse res = service.update(5L, new InquiryRequest(Category.BUG, " 고친 제목 ", BODY));
        assertEquals(Category.BUG, res.category());
        assertEquals("고친 제목", res.title());
    }

    @Test
    void 답변이_달리면_수정도_삭제도_안_된다() {
        when(repo.findById(5L)).thenReturn(Optional.of(inquiry(5, ME, "답변입니다.")));
        assertCode(ErrorCode.INQUIRY_ANSWERED,
                () -> service.update(5L, new InquiryRequest(Category.ETC, "제목", BODY)));
        assertCode(ErrorCode.INQUIRY_ANSWERED, () -> service.delete(5L));
        verify(repo, never()).delete(any());
    }

    @Test
    void 접수_상태면_삭제된다() {
        Inquiry i = inquiry(5, ME, null);
        when(repo.findById(5L)).thenReturn(Optional.of(i));
        service.delete(5L);
        verify(repo).delete(i);
    }

    // ===== ADM-06 관리자

    @Test
    void 관리자_목록은_기본_접수_오래된_순이고_닉네임과_탈퇴한_회원을_보인다() {
        Inquiry mine = inquiry(1, ME, null);
        Inquiry withdrawn = inquiry(2, null, null);
        Inquiry inactive = inquiry(3, OTHER, null);
        when(repo.findForAdmin(eq("RECEIVED"), eq(null), eq(PageRequest.of(0, 10))))
                .thenReturn(new PageImpl<>(List.of(mine, withdrawn, inactive), PageRequest.of(0, 10), 3));
        when(members.findNicknames(any())).thenReturn(Map.of(ME, "지은")); // OTHER는 정상 회원이 아님

        PageResponse<InquiryResponse.AdminSummary> page = service.getForAdmin(null, null, null);
        verify(admin).requireAdmin();
        assertEquals(List.of("지은", "탈퇴한 회원", "탈퇴한 회원"),
                page.content().stream().map(InquiryResponse.AdminSummary::requesterName).toList());
        assertEquals(InquiryResponse.RECEIVED, page.content().get(0).status());
    }

    @Test
    void 관리자_목록은_상태와_유형으로_거른다() {
        when(repo.findForAdmin(eq("ANSWERED"), eq(Category.BUG), eq(PageRequest.of(2, 10))))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(2, 10), 0));
        when(members.findNicknames(any())).thenReturn(Map.of());
        service.getForAdmin(StatusFilter.ANSWERED, Category.BUG, 2);
        verify(repo).findForAdmin(eq("ANSWERED"), eq(Category.BUG), eq(PageRequest.of(2, 10)));
    }

    @Test
    void 관리자가_아니면_목록_상세_답변_모두_막는다() {
        when(admin.requireAdmin()).thenThrow(new BusinessException(ErrorCode.ADMIN_ONLY));
        assertCode(ErrorCode.ADMIN_ONLY, () -> service.getForAdmin(null, null, null));
        assertCode(ErrorCode.ADMIN_ONLY, () -> service.getOneForAdmin(5L));
        assertCode(ErrorCode.ADMIN_ONLY, () -> service.answer(5L, new InquiryAnswerRequest("확인했어요. 감사합니다.")));
        verify(repo, never()).findById(any());
    }

    @Test
    void 관리자는_남의_문의도_상세를_본다() {
        when(repo.findById(5L)).thenReturn(Optional.of(inquiry(5, OTHER, null)));
        when(members.findNickname(OTHER)).thenReturn(Optional.of("민수"));
        InquiryResponse.AdminDetail d = service.getOneForAdmin(5L);
        assertEquals("민수", d.requesterName());
        assertEquals(BODY, d.body());
        assertNull(d.answer());
    }

    @Test
    void 답변을_등록하면_답변_완료가_되고_줄바꿈은_남기고_제어문자는_공백으로() {
        Inquiry i = inquiry(5, OTHER, null);
        when(repo.findById(5L)).thenReturn(Optional.of(i));
        when(members.findNickname(OTHER)).thenReturn(Optional.empty());
        InquiryResponse.AdminDetail d = service.answer(5L, new InquiryAnswerRequest("  확인했어요.\r\n다시\t로그인해 주세요.  "));
        assertEquals("확인했어요.\n다시 로그인해 주세요.", d.answer());
        assertEquals(InquiryResponse.ANSWERED, d.status());
        assertEquals("탈퇴한 회원", d.requesterName());
        verify(notifications).notifyInquiryAnswered(OTHER, 5L); // 처음 등록: 문의한 회원에게 알림 (ADM-06-02)
    }

    @Test
    void 이미_답변이_있으면_덮어쓴다() {
        Inquiry i = inquiry(5, OTHER, "처음 답변입니다.");
        when(repo.findById(5L)).thenReturn(Optional.of(i));
        when(members.findNickname(OTHER)).thenReturn(Optional.of("민수"));
        assertEquals("고친 답변입니다.", service.answer(5L, new InquiryAnswerRequest("고친 답변입니다.")).answer());
        assertEquals("고친 답변입니다.", i.getAnswer());
        verify(notifications, never()).notifyInquiryAnswered(any(), any()); // 수정할 때는 다시 보내지 않음
    }

    @Test
    void 처음_등록인지_엔티티가_알려_준다() {
        Inquiry i = inquiry(5, OTHER, null);
        assertTrue(i.answer("첫 답변입니다."));
        assertFalse(i.answer("고친 답변입니다."));
    }

    @Test
    void 답변은_공백을_뺀_5자부터_3000자까지() {
        when(repo.findById(5L)).thenReturn(Optional.of(inquiry(5, OTHER, null)));
        assertField("answer", "답변은 5~3,000자로 입력해 주세요.", () -> service.answer(5L, new InquiryAnswerRequest("  네네  ")));
        assertField("answer", "답변은 5~3,000자로 입력해 주세요.",
                () -> service.answer(5L, new InquiryAnswerRequest("가".repeat(3001))));
        assertField("answer", "답변은 5~3,000자로 입력해 주세요.", () -> service.answer(5L, null));
        service.answer(5L, new InquiryAnswerRequest("가".repeat(3000)));
    }

    @Test
    void 없는_문의에_답변하면_공통_안내() {
        when(repo.findById(5L)).thenReturn(Optional.empty());
        assertCode(ErrorCode.RESOURCE_NOT_ACCESSIBLE,
                () -> service.answer(5L, new InquiryAnswerRequest("확인했어요. 감사합니다.")));
    }
}
