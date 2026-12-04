package com.planmate.cs.repository;

import java.time.LocalDateTime;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.planmate.cs.entity.Inquiry;
import com.planmate.cs.entity.Inquiry.Category;

/** 1:1 문의 넣기·꺼내기 (ADM-05-01·ADM-05-02) */
public interface InquiryRepository extends JpaRepository<Inquiry, Long> {

    // ADM-05-02 내 문의 내역: 최신순 (같은 시각이면 나중에 만든 것 먼저). 인덱스 IX_INQUIRY_REQUESTER
    Page<Inquiry> findByRequesterIdOrderByCreatedAtDescInquiryIdDesc(Long requesterId, Pageable pageable);

    /**
     * ADM-06-01 관리자 문의 목록: 오래된 순(같은 시각이면 먼저 만든 것 먼저).
     * status: "ALL" / "RECEIVED"(답변 비어 있음) / "ANSWERED"(답변 있음), category: null이면 전체
     */
    @Query(value = """
            select i from Inquiry i
            where (:status = 'ALL'
                   or (:status = 'RECEIVED' and i.answer is null)
                   or (:status = 'ANSWERED' and i.answer is not null))
              and (:category is null or i.category = :category)
            order by i.createdAt asc, i.inquiryId asc
            """, countQuery = """
            select count(i) from Inquiry i
            where (:status = 'ALL'
                   or (:status = 'RECEIVED' and i.answer is null)
                   or (:status = 'ANSWERED' and i.answer is not null))
              and (:category is null or i.category = :category)
            """)
    Page<Inquiry> findForAdmin(@Param("status") String status, @Param("category") Category category,
            Pageable pageable);

    // ADM-05-01 같은 회원 1분에 1건: 그 회원의 마지막 등록 시각 (없으면 null)
    @Query("select max(i.createdAt) from Inquiry i where i.requesterId = :requesterId")
    LocalDateTime findLastCreatedAt(@Param("requesterId") Long requesterId);
}
