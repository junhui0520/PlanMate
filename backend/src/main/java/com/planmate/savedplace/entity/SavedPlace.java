package com.planmate.savedplace.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.planmate.common.util.DateTimeUtil;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * SAVED_PLACE (찜). 회원별 장소 즐겨찾기, 회원당 최대 500개 (PLC-04-01).
 * 같은 장소(회원 + 제공자 + 장소 ID)는 한 번만 (UQ_SAVED_PLACE_01). 회원이 지워지면 DB가 함께 지운다.
 * V05: 구글 장소는 장소 ID와 위경도만 저장한다(이름·주소·카테고리는 비움, 보여 줄 때 C에서 다시 받음).
 *   위경도는 담은 지 30일이 지나면 매일 작업(SavedPlaceLocationScheduler)이 지운다.
 *   조회 시각 칸이 없어서 담은 시각(SAVED_AT) 기준으로 지우기만 하고 다시 채우지 않는다(12/04 결정).
 */
@Entity
@Table(name = "SAVED_PLACE")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SavedPlace {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_SAVED_PLACE_GENERATOR")
    @SequenceGenerator(name = "SEQ_SAVED_PLACE_GENERATOR", sequenceName = "SEQ_SAVED_PLACE", allocationSize = 1)
    @Column(name = "SAVED_ID")
    private Long savedId;

    @Column(name = "MEMBER_ID", nullable = false, updatable = false)
    private Long memberId;

    // 지도 제공자 KAKAO(국내) / GOOGLE(해외)
    @Column(name = "PROVIDER", nullable = false, updatable = false)
    private String provider;

    @Column(name = "PLACE_ID", nullable = false, updatable = false)
    private String placeId;

    // 카카오 장소만 저장 (구글은 null)
    @Column(name = "PLACE_NAME")
    private String placeName;

    @Column(name = "ADDRESS")
    private String address;

    // C 내부 카테고리 코드 (PlaceResponse.Category 이름)
    @Column(name = "CATEGORY")
    private String category;

    // 구글 장소는 담은 지 30일이 지나면 비워진다
    @Column(name = "LAT")
    private BigDecimal lat;

    @Column(name = "LNG")
    private BigDecimal lng;

    // 담은 시각 (PLC-04-02 최신순)
    @Column(name = "SAVED_AT", nullable = false, updatable = false)
    private LocalDateTime savedAt;

    /** 카카오 장소: 이름·주소·카테고리·좌표를 저장한다 */
    public static SavedPlace kakao(Long memberId, String placeId, String placeName, String address, String category,
            BigDecimal lat, BigDecimal lng) {
        SavedPlace s = base(memberId, "KAKAO", placeId);
        s.placeName = placeName;
        s.address = address;
        s.category = category;
        s.lat = lat;
        s.lng = lng;
        return s;
    }

    /** 구글 장소: 장소 ID와 위경도만 저장한다 (V05) */
    public static SavedPlace google(Long memberId, String placeId, BigDecimal lat, BigDecimal lng) {
        SavedPlace s = base(memberId, "GOOGLE", placeId);
        s.lat = lat;
        s.lng = lng;
        return s;
    }

    private static SavedPlace base(Long memberId, String provider, String placeId) {
        SavedPlace s = new SavedPlace();
        s.memberId = memberId;
        s.provider = provider;
        s.placeId = placeId;
        s.savedAt = DateTimeUtil.now();
        return s;
    }

    public boolean isGoogle() {
        return "GOOGLE".equals(provider);
    }

    /** 같은 장소 판단 키 "provider:placeId" (화면 placeKey와 같은 형식) */
    public String key() {
        return provider + ":" + placeId;
    }
}
