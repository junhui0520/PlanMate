package com.planmate.cs.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.planmate.cs.entity.Faq;

/** FAQ 넣기·꺼내기 (ADM-03-01·ADM-04-01). 정렬은 모두 FAQ ID 순서 */
public interface FaqRepository extends JpaRepository<Faq, Long> {

    // ADM-03-01 공개 FAQ만
    List<Faq> findByIsPublicTrueOrderByFaqIdAsc();

    // ADM-04-01 관리자 목록 (공개·비공개 모두)
    List<Faq> findAllByOrderByFaqIdAsc();
}
