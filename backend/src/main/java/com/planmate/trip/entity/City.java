package com.planmate.trip.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;

/**
 * CITY (도시) — 여행 도시 (TRP-01-02). GeoNames 도시 목록(cities15000, 인구 1.5만 이상)을 미리 넣어 둔다(12/01 결정).
 * 서버가 켜질 때 CITY가 비어 있으면 CityDataLoader가 저장소의 geonames/cities.tsv로 채운다. 검색용 이름은 CITY_NAME.
 * 데이터 출처: GeoNames (CC BY 4.0) -> 도시 검색 목록 맨 아래 "도시 정보: GeoNames"
 * B 파트가 주인이고, C 파트는 CityService로, D 파트는 국가 코드(경비 통화)로 사용한다.
 */
@Entity
@Table(name = "CITY")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class City {

    /** 지도 제공자 (DB설계서 허용값: KAKAO, GOOGLE). 대한민국 = KAKAO, 그 밖 = GOOGLE */
    public enum MapProvider {
        KAKAO, GOOGLE
    }

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_CITY_GEN")
    @SequenceGenerator(name = "SEQ_CITY_GEN", sequenceName = "SEQ_CITY", allocationSize = 1)
    @Column(name = "CITY_ID")
    private Long cityId;

    // GeoNames 도시 번호 (UQ_CITY_01)
    @Column(name = "GEONAME_ID", nullable = false)
    private Long geonameId;

    // 보여 줄 이름: 한국어 짧은 이름 -> 대표 이름 -> 가장 짧은 이름, 한국어가 없으면 영어 이름 (예: 서울특별시·서울 -> 서울)
    @Column(name = "NAME_KO", nullable = false, length = 100)
    private String nameKo;

    @Column(name = "NAME_EN", nullable = false, length = 100)
    private String nameEn;

    // 국가 코드 2자리 (예: KR, JP). DB가 CHAR(2)라 Hibernate에도 CHAR로 알려 준다(ddl-auto=validate 통과용)
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "COUNTRY_CODE", nullable = false, length = 2)
    private String countryCode;

    // IANA 시간대 이름 (예: Asia/Tokyo)
    // 국가 이름 한국어 (없으면 영어). 검색 결과 "도쿄 · 일본"
    @Column(name = "COUNTRY_NAME_KO", nullable = false, length = 100)
    private String countryNameKo;

    @Column(name = "TIMEZONE", nullable = false, length = 50)
    private String timezone;

    @Enumerated(EnumType.STRING)
    @Column(name = "MAP_PROVIDER", nullable = false, length = 10)
    private MapProvider mapProvider;

    @Column(name = "CENTER_LAT", nullable = false, precision = 10, scale = 7)
    private BigDecimal centerLat;

    @Column(name = "CENTER_LNG", nullable = false, precision = 10, scale = 7)
    private BigDecimal centerLng;

    // 인구 (검색 결과 순서: 같은 이름이면 큰 도시가 먼저)
    @Column(name = "POPULATION", nullable = false)
    private Long population;

    private City(Long geonameId, String nameKo, String nameEn, String countryCode, String countryNameKo,
                 String timezone, MapProvider mapProvider, BigDecimal centerLat, BigDecimal centerLng, Long population) {
        this.geonameId = geonameId;
        this.nameKo = nameKo;
        this.nameEn = nameEn;
        this.countryCode = countryCode;
        this.countryNameKo = countryNameKo;
        this.timezone = timezone;
        this.mapProvider = mapProvider;
        this.centerLat = centerLat;
        this.centerLng = centerLng;
        this.population = population;
    }

    /**
     * 도시 한 개 (GeoNames 값). 지도 제공자는 국가로 정한다: KR = KAKAO, 그 밖 = GOOGLE.
     * 실제 데이터는 CityDataLoader가 한꺼번에 넣고, 이 메서드는 시험 등에서 쓴다.
     */
    public static City of(Long geonameId, String nameKo, String nameEn, String countryCode, String countryNameKo,
                          String timezone, BigDecimal centerLat, BigDecimal centerLng, Long population) {
        return new City(geonameId, nameKo, nameEn, countryCode, countryNameKo, timezone,
                mapProviderOf(countryCode), centerLat, centerLng, population);
    }

    /** 지도 제공자: 대한민국 = 카카오, 그 밖의 나라 = 구글 (TRP-01-02) */
    public static MapProvider mapProviderOf(String countryCode) {
        return "KR".equals(countryCode) ? MapProvider.KAKAO : MapProvider.GOOGLE;
    }
}
