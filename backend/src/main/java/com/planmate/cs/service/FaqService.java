package com.planmate.cs.service;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.ApiResponse.FieldErrorData;
import com.planmate.common.security.AdminAccessChecker;
import com.planmate.cs.dto.FaqRequest;
import com.planmate.cs.dto.FaqResponse;
import com.planmate.cs.entity.Faq;
import com.planmate.cs.repository.FaqRepository;

import lombok.RequiredArgsConstructor;

/**
 * FAQ 조회·관리 (ADM-03-01, ADM-04-01). 약속: contracts/cs.yaml
 * - 보기: 로그인 없이 가능, 공개 FAQ만 FAQ ID 순서로 한 번에 전부
 * - 관리: AdminAccessChecker.requireAdmin()으로 DB의 관리자 역할을 다시 확인(아니면 "관리자만 사용할 수 있어요.").
 *   5분 안 본인 재확인(A-P12)은 이번에 넣지 않음(12/04, 팀 확인 필요)
 * - 삭제 없음. 동시에 고치면 나중에 저장한 값으로 덮어씀. 마지막 수정자에 관리자 ID
 */
@Service
@RequiredArgsConstructor
public class FaqService {

    static final int QUESTION_MIN = 2;
    static final int QUESTION_MAX = 500;
    static final int ANSWER_MIN = 5;
    static final int ANSWER_MAX = 3000;

    private final FaqRepository faqRepository;
    private final AdminAccessChecker adminAccessChecker; // A: 관리자 검사

    /** ADM-03-01 공개 FAQ 목록 (비회원 포함). 비공개는 어떤 경우에도 보이지 않음 */
    @Transactional(readOnly = true)
    public List<FaqResponse> getPublicFaqs() {
        return faqRepository.findByIsPublicTrueOrderByFaqIdAsc().stream().map(FaqResponse::from).toList();
    }

    /** ADM-04-01 관리자 목록 (공개·비공개 모두, FAQ ID 순) */
    @Transactional(readOnly = true)
    public List<FaqResponse> getAllForAdmin() {
        adminAccessChecker.requireAdmin();
        return faqRepository.findAllByOrderByFaqIdAsc().stream().map(FaqResponse::from).toList();
    }

    /** ADM-04-01 수정 화면에 채울 FAQ 하나 */
    @Transactional(readOnly = true)
    public FaqResponse getForAdmin(Long faqId) {
        adminAccessChecker.requireAdmin();
        return FaqResponse.from(find(faqId));
    }

    /** ADM-04-01 등록 */
    @Transactional
    public FaqResponse create(FaqRequest req) {
        Long adminId = adminAccessChecker.requireAdmin();
        Faq faq = Faq.create(cleanQuestion(req.question()), cleanAnswer(req.answer()), req.isPublic(), adminId);
        return FaqResponse.from(faqRepository.save(faq));
    }

    /** ADM-04-01 수정 (나중에 저장한 값으로 덮어씀) */
    @Transactional
    public FaqResponse update(Long faqId, FaqRequest req) {
        Long adminId = adminAccessChecker.requireAdmin();
        Faq faq = find(faqId);
        faq.update(cleanQuestion(req.question()), cleanAnswer(req.answer()), req.isPublic(), adminId);
        return FaqResponse.from(faq);
    }

    /** ADM-04-01 목록에서 공개 여부만 바꾸기. 비공개로 바꾸면 사용자 화면에서 바로 사라짐 */
    @Transactional
    public FaqResponse changePublic(Long faqId, FaqRequest.PublicChange req) {
        Long adminId = adminAccessChecker.requireAdmin();
        if (req == null || req.isPublic() == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        Faq faq = find(faqId);
        faq.changePublic(req.isPublic(), adminId);
        return FaqResponse.from(faq);
    }

    private Faq find(Long faqId) {
        return faqRepository.findById(faqId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
    }

    // 질문 2~500자 (앞뒤 공백 제외, 공백만 불가). 화면을 거치지 않은 요청 대비 서버가 다시 검사
    static String cleanQuestion(String raw) {
        return checkLength(raw, QUESTION_MIN, QUESTION_MAX, "question", FaqRequest.QUESTION_LENGTH);
    }

    // 답변 5~3,000자 (앞뒤 공백 제외, 줄바꿈 허용)
    static String cleanAnswer(String raw) {
        return checkLength(raw, ANSWER_MIN, ANSWER_MAX, "answer", FaqRequest.ANSWER_LENGTH);
    }

    // 어긋나면 INVALID_INPUT + 그 칸의 안내 문구 (입력값 검사 @Valid와 같은 모양)
    private static String checkLength(String raw, int min, int max, String field, String message) {
        String v = raw == null ? "" : raw.strip();
        int len = v.codePointCount(0, v.length());
        if (len < min || len > max) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, List.of(new FieldErrorData(field, message)));
        }
        return v;
    }
}
