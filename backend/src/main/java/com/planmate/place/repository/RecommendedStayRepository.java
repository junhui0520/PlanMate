package com.planmate.place.repository;

import com.planmate.place.entity.RecommendedStay;
import org.springframework.data.jpa.repository.JpaRepository;

/** RECOMMENDED_STAY (권장 체류시간 기준) 꺼내기 (PLC-02-01). 기준 데이터라 읽기만 한다 */
public interface RecommendedStayRepository extends JpaRepository<RecommendedStay, String> {
}
