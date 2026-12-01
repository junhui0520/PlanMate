package com.planmate.place.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * RECOMMENDED_STAY (권장 체류시간 기준) — 카테고리별 권장 체류시간(분). 미리 등록하는 기준 데이터 (PLC-02-01).
 * 관광명소 180 / 식당 90 / 카페 60 / 쇼핑 90 / 기타 60. 숙소·교통은 비움(표시 안 함).
 * 읽기만 한다(값은 schema.sql에서 넣는다).
 */
@Entity
@Table(name = "RECOMMENDED_STAY")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RecommendedStay {

    // 공통 장소 형식의 카테고리 코드 (ATTRACTION·FOOD·CAFE·SHOPPING·LODGING·TRANSPORT·ETC)
    @Id
    @Column(name = "CATEGORY", length = 12)
    private String category;

    // 권장 체류시간(분). 숙소·교통은 비움
    @Column(name = "STAY_MINUTES")
    private Integer stayMinutes;
}
