package com.planmate.cs.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AdminAccessChecker;
import com.planmate.cs.dto.FaqRequest;
import com.planmate.cs.dto.FaqResponse;
import com.planmate.cs.entity.Faq;
import com.planmate.cs.repository.FaqRepository;

/**
 * ADM-03-01 FAQ 보기, ADM-04-01 FAQ 등록·수정·공개·비공개 서버 확인. DB·A 관리자 검사는 가짜(Mock).
 */
class FaqServiceTest {

    private static final Long ADMIN = 9L;

    private FaqRepository repo;
    private AdminAccessChecker admin;
    private FaqService service;

    @BeforeEach
    void setUp() {
        repo = mock(FaqRepository.class);
        admin = mock(AdminAccessChecker.class);
        when(admin.requireAdmin()).thenReturn(ADMIN);
        when(repo.save(any())).thenAnswer(inv -> {
            Faq f = inv.getArgument(0);
            ReflectionTestUtils.setField(f, "faqId", 1L);
            return f;
        });
        service = new FaqService(repo, admin);
    }

    private static Faq faq(long id, boolean isPublic) {
        Faq f = Faq.create("질문 " + id, "답변입니다 " + id, isPublic, 1L);
        ReflectionTestUtils.setField(f, "faqId", id);
        return f;
    }

    private static BusinessException assertCode(ErrorCode code, Runnable r) {
        BusinessException e = assertThrows(BusinessException.class, r::run);
        assertEquals(code, e.getErrorCode());
        return e;
    }

    // ===== ADM-03-01 보기 =====

    @Test
    void 사용자_목록은_공개_FAQ만_읽고_관리자_검사를_하지_않는다() {
        when(repo.findByIsPublicTrueOrderByFaqIdAsc()).thenReturn(List.of(faq(1, true), faq(3, true)));
        List<FaqResponse> list = service.getPublicFaqs();
        assertEquals(List.of(1L, 3L), list.stream().map(FaqResponse::faqId).toList());
        verify(admin, never()).requireAdmin();
        verify(repo, never()).findAllByOrderByFaqIdAsc();
    }

    // ===== ADM-04-01 관리 =====

    @Test
    void 관리자_목록은_비공개도_보인다() {
        when(repo.findAllByOrderByFaqIdAsc()).thenReturn(List.of(faq(1, true), faq(2, false)));
        List<FaqResponse> list = service.getAllForAdmin();
        assertEquals(2, list.size());
        assertFalse(list.get(1).isPublic());
    }

    @Test
    void 관리자가_아니면_모든_관리_동작이_거부된다() {
        when(admin.requireAdmin()).thenThrow(new BusinessException(ErrorCode.ADMIN_ONLY));
        FaqRequest req = new FaqRequest("여행은 몇 개?", "최대 3개까지예요.", true);
        assertCode(ErrorCode.ADMIN_ONLY, service::getAllForAdmin);
        assertCode(ErrorCode.ADMIN_ONLY, () -> service.getForAdmin(1L));
        assertCode(ErrorCode.ADMIN_ONLY, () -> service.create(req));
        assertCode(ErrorCode.ADMIN_ONLY, () -> service.update(1L, req));
        assertCode(ErrorCode.ADMIN_ONLY, () -> service.changePublic(1L, new FaqRequest.PublicChange(false)));
        verify(repo, never()).save(any());
        assertEquals("관리자만 사용할 수 있어요.", ErrorCode.ADMIN_ONLY.getMessage());
    }

    @Test
    void 등록하면_앞뒤_공백을_빼고_마지막_수정자에_관리자를_적는다() {
        FaqResponse res = service.create(new FaqRequest("  여행은 몇 개?  ", "\n최대 3개까지예요.\n", false));
        assertEquals("여행은 몇 개?", res.question());
        assertEquals("최대 3개까지예요.", res.answer());
        assertFalse(res.isPublic());
        verify(repo).save(org.mockito.ArgumentMatchers.argThat(f -> ADMIN.equals(f.getUpdatedBy())));
    }

    @Test
    void 질문_답변_길이가_어긋나면_칸별_문구와_입력_오류() {
        BusinessException e = assertCode(ErrorCode.INVALID_INPUT,
                () -> service.create(new FaqRequest("  가 ", "다섯글자답변", true)));
        assertEquals("질문은 2~500자로 입력해 주세요.", e.getFieldErrors().get(0).message());
        e = assertCode(ErrorCode.INVALID_INPUT, () -> service.create(new FaqRequest("질문", "  네글자 ", true)));
        assertEquals("answer", e.getFieldErrors().get(0).field());
        assertEquals("답변은 5~3,000자로 입력해 주세요.", e.getFieldErrors().get(0).message());
        assertCode(ErrorCode.INVALID_INPUT, () -> service.create(new FaqRequest("가".repeat(501), "답변입니다요", true)));
        assertCode(ErrorCode.INVALID_INPUT, () -> service.create(new FaqRequest("질문", "가".repeat(3001), true)));
        // 경계값은 통과
        service.create(new FaqRequest("가".repeat(500), "가".repeat(3000), true));
        service.create(new FaqRequest("가나", "가나다라마", true));
    }

    @Test
    void 수정은_나중에_저장한_값으로_덮어쓴다() {
        Faq f = faq(4, false);
        when(repo.findById(4L)).thenReturn(Optional.of(f));
        service.update(4L, new FaqRequest("새 질문", "새 답변입니다", true));
        assertEquals("새 질문", f.getQuestion());
        assertTrue(f.getIsPublic());
        assertEquals(ADMIN, f.getUpdatedBy());
    }

    @Test
    void 공개_여부만_바꾸면_질문_답변은_그대로() {
        Faq f = faq(5, true);
        when(repo.findById(5L)).thenReturn(Optional.of(f));
        FaqResponse res = service.changePublic(5L, new FaqRequest.PublicChange(false));
        assertFalse(res.isPublic());
        assertEquals("질문 5", f.getQuestion());
        assertEquals(ADMIN, f.getUpdatedBy());
    }

    @Test
    void 없는_FAQ는_찾을_수_없음() {
        when(repo.findById(77L)).thenReturn(Optional.empty());
        assertCode(ErrorCode.RESOURCE_NOT_ACCESSIBLE, () -> service.getForAdmin(77L));
        assertCode(ErrorCode.RESOURCE_NOT_ACCESSIBLE,
                () -> service.update(77L, new FaqRequest("질문", "답변입니다", true)));
        assertCode(ErrorCode.RESOURCE_NOT_ACCESSIBLE,
                () -> service.changePublic(77L, new FaqRequest.PublicChange(true)));
    }
}
