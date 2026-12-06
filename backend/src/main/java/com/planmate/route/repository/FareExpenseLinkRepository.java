package com.planmate.route.repository;

import com.planmate.route.entity.FareExpenseLink;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * FARE_EXPENSE_LINK (교통비 반영 연결) 넣기·꺼내기 (RTE-03-02). 항상 여행 ID로 찾는다.
 * 여행 하나의 반영은 경비 항목 수(공통 경비 200개)를 넘지 않아서 한 번에 읽고 FareService가 고른다.
 * 지우는 메서드는 없다: 경비 항목을 지우면 DB가 함께 지운다(ON DELETE CASCADE).
 */
public interface FareExpenseLinkRepository extends JpaRepository<FareExpenseLink, Long> {

    /** 여행의 모든 반영 (일차별·구간별, 방문이 지워진 연결 포함), 연결 ID 순서 */
    List<FareExpenseLink> findByTripIdOrderByLinkIdAsc(Long tripId);
}
