package com.planmate.schedule.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.type.YesNoConverter;

import java.math.BigDecimal;

/**
 * TRIP_CANDIDATE (공동 후보) — 여행 참여자가 함께 모은 장소 (PLC-05).
 * 같은 장소(제공자 + 장소 ID)는 여행당 1개(UQ_TRIP_CANDIDATE_01). 지금 있는 칸만 연결했다.
 * TODO(B, PLC-05): 조회 시각(FETCHED_AT) 칸·구글 장소의 이름·주소 저장 여부는 회의에서 정한 뒤 더한다.
 *  만들기·필수 표시 같은 동작도 후보 기능(CandidateService)을 만들 때 더한다.
 */
@Entity
@Table(name = "TRIP_CANDIDATE")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TripCandidate {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_TRIP_CANDIDATE_GEN")
    @SequenceGenerator(name = "SEQ_TRIP_CANDIDATE_GEN", sequenceName = "SEQ_TRIP_CANDIDATE", allocationSize = 1)
    @Column(name = "CANDIDATE_ID")
    private Long candidateId;

    @Column(name = "TRIP_ID", nullable = false, updatable = false)
    private Long tripId;

    // 지도 제공자 KAKAO / GOOGLE (여행 도시와 같은 제공자 장소만)
    @Column(name = "PROVIDER", nullable = false, length = 10, updatable = false)
    private String provider;

    @Column(name = "PLACE_ID", nullable = false, length = 300, updatable = false)
    private String placeId;

    // 표시용. 구글 장소는 오래 저장하지 않아 비어 있을 수 있다(NULL 허용)
    @Column(name = "PLACE_NAME", length = 200)
    private String placeName;

    @Column(name = "ADDRESS", length = 300)
    private String address;

    @Column(name = "LAT", precision = 10, scale = 7)
    private BigDecimal lat;

    @Column(name = "LNG", precision = 10, scale = 7)
    private BigDecimal lng;

    // C의 공통 장소 카테고리 값 (PLC-01-02)
    @Column(name = "CATEGORY", length = 12)
    private String category;

    // 필수 방문 (PLC-05-03)
    @Convert(converter = YesNoConverter.class)
    @Column(name = "IS_REQUIRED", nullable = false, length = 1)
    private Boolean required;

    // 추가한 사람. 회원 삭제 시 DB가 비울 수 있어 null 허용
    @Column(name = "ADDED_BY")
    private Long addedBy;
}
