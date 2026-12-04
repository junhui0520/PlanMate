package com.planmate.cs.service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.ApiResponse.FieldErrorData;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.cs.dto.InquiryRequest;
import com.planmate.cs.dto.InquiryResponse;
import com.planmate.cs.entity.Inquiry;
import com.planmate.cs.repository.InquiryRepository;

import lombok.RequiredArgsConstructor;

/**
 * 1:1 문의 회원 쪽 (ADM-05-01 등록·수정·삭제, ADM-05-02 내 문의 내역). 약속: contracts/cs.yaml
 * - 회원만(이용 제한 회원 포함). 로그인 회원은 AccountStatusChecker.requireLoginMemberId()
 * - 같은 회원 1분에 1건 등록("잠시 후 다시 등록해 주세요.", 남은 시간은 Retry-After)
 * - 답변 전(접수)에만 수정·삭제. 남의 문의는 "볼 수 없는 문의예요."
 * - 관리자 답변(ADM-06)은 이 파일에 없다
 */
@Service
@RequiredArgsConstructor
public class InquiryService {

    static final int TITLE_MIN = 2;
    static final int TITLE_MAX = 100;
    static final int BODY_MIN = 10;
    static final int BODY_MAX = 3000;
    static final int PAGE_SIZE = 10; // ADM-05-02 10개씩
    static final Duration WRITE_INTERVAL = Duration.ofMinutes(1); // ADM-05-01 같은 회원 1분에 1건

    private final InquiryRepository inquiryRepository;
    private final AccountStatusChecker accountStatusChecker; // A: 로그인 회원

    /** ADM-05-01 등록. 성공하면 화면이 상세로 가며 "등록 완료" */
    @Transactional
    public InquiryResponse create(InquiryRequest req) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        Inquiry.Category category = requireCategory(req.category());
        String title = cleanTitle(req.title());
        String body = cleanBody(req.body());

        LocalDateTime now = DateTimeUtil.now();
        LocalDateTime last = inquiryRepository.findLastCreatedAt(memberId);
        if (last != null && last.plus(WRITE_INTERVAL).isAfter(now)) {
            throw new BusinessException(ErrorCode.INQUIRY_TOO_FAST, Duration.between(now, last.plus(WRITE_INTERVAL)));
        }
        return InquiryResponse.from(inquiryRepository.save(Inquiry.create(memberId, category, title, body)));
    }

    /** ADM-05-02 내 문의 목록: 최신순 10개씩 (page는 0부터) */
    @Transactional(readOnly = true)
    public PageResponse<InquiryResponse.Summary> getMyInquiries(Integer page) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        int p = page == null || page < 0 ? 0 : page;
        Page<Inquiry> result = inquiryRepository.findByRequesterIdOrderByCreatedAtDescInquiryIdDesc(
                memberId, PageRequest.of(p, PAGE_SIZE));
        return new PageResponse<>(result.getContent().stream().map(InquiryResponse.Summary::from).toList(),
                p, PAGE_SIZE, result.getTotalElements(), result.getTotalPages(), result.hasNext());
    }

    /** ADM-05-02 문의 상세·답변 보기 (본인 문의만) */
    @Transactional(readOnly = true)
    public InquiryResponse getMyInquiry(Long inquiryId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return InquiryResponse.from(findMine(inquiryId, memberId));
    }

    /** ADM-05-01 수정 (답변 전에만). 등록 시각·1분 제한은 건드리지 않음 */
    @Transactional
    public InquiryResponse update(Long inquiryId, InquiryRequest req) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        Inquiry inquiry = findMine(inquiryId, memberId);
        requireNotAnswered(inquiry);
        inquiry.update(requireCategory(req.category()), cleanTitle(req.title()), cleanBody(req.body()));
        return InquiryResponse.from(inquiry);
    }

    /** ADM-05-01 삭제 (답변 전에만, 되돌릴 수 없음) */
    @Transactional
    public void delete(Long inquiryId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        Inquiry inquiry = findMine(inquiryId, memberId);
        requireNotAnswered(inquiry);
        inquiryRepository.delete(inquiry);
    }

    // 없으면 공통 "이미 삭제되었거나 볼 수 없는 내용이에요.", 남의 문의(탈퇴로 주인이 비었어도)면 "볼 수 없는 문의예요."
    private Inquiry findMine(Long inquiryId, Long memberId) {
        Inquiry inquiry = inquiryRepository.findById(inquiryId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        if (!memberId.equals(inquiry.getRequesterId())) {
            throw new BusinessException(ErrorCode.INQUIRY_FORBIDDEN);
        }
        return inquiry;
    }

    private static void requireNotAnswered(Inquiry inquiry) {
        if (inquiry.isAnswered()) {
            throw new BusinessException(ErrorCode.INQUIRY_ANSWERED);
        }
    }

    private static Inquiry.Category requireCategory(Inquiry.Category category) {
        if (category == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return category;
    }

    // 제목 2~100자 한 줄: 제어문자(줄바꿈 포함) 묶음은 공백 1칸, 앞뒤 공백 제거 (기준값 '제어문자 붙여넣기 처리')
    static String cleanTitle(String raw) {
        String v = raw == null ? "" : raw.replaceAll("\\p{Cc}+", " ").strip();
        return checkLength(v, TITLE_MIN, TITLE_MAX, "title", InquiryRequest.TITLE_LENGTH);
    }

    // 본문 10~3,000자: 줄바꿈은 남기고 그 밖의 제어문자 묶음은 공백 1칸, 앞뒤 공백 제거
    static String cleanBody(String raw) {
        String v = raw == null ? "" : raw.replace("\r\n", "\n").replace('\r', '\n')
                .replaceAll("[\\p{Cc}&&[^\\n]]+", " ")
                .strip();
        return checkLength(v, BODY_MIN, BODY_MAX, "body", InquiryRequest.BODY_LENGTH);
    }

    // 어긋나면 INVALID_INPUT + 그 칸의 안내 문구 (입력값 검사 @Valid와 같은 모양)
    private static String checkLength(String v, int min, int max, String field, String message) {
        int len = v.codePointCount(0, v.length());
        if (len < min || len > max) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, List.of(new FieldErrorData(field, message)));
        }
        return v;
    }
}
