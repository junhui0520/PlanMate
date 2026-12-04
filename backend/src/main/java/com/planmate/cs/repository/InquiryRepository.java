package com.planmate.cs.repository;

import java.time.LocalDateTime;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.planmate.cs.entity.Inquiry;

/** 1:1 문의 넣기·꺼내기 (ADM-05-01·ADM-05-02) */
public interface InquiryRepository extends JpaRepository<Inquiry, Long> {

    // ADM-05-02 내 문의 내역: 최신순 (같은 시각이면 나중에 만든 것 먼저). 인덱스 IX_INQUIRY_REQUESTER
    Page<Inquiry> findByRequesterIdOrderByCreatedAtDescInquiryIdDesc(Long requesterId, Pageable pageable);

    // ADM-05-01 같은 회원 1분에 1건: 그 회원의 마지막 등록 시각 (없으면 null)
    @Query("select max(i.createdAt) from Inquiry i where i.requesterId = :requesterId")
    LocalDateTime findLastCreatedAt(@Param("requesterId") Long requesterId);
}
