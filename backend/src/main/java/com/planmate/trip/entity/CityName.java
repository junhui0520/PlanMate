package com.planmate.trip.entity;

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

import java.util.Locale;

/**
 * CITY_NAME (도시 별칭) — 도시 검색용 이름 (TRP-01-02, 12/01 GeoNames로 결정).
 * 한 도시에 한국어 이름 전부 + 영어 이름. 예) 냐짱: 냐짱 / 나트랑 / Nha Trang
 * 검색은 SEARCH_KEY 앞부분이 같은 이름을 찾는다. 도시를 지우면 함께 지워진다(ON DELETE CASCADE).
 */
@Entity
@Table(name = "CITY_NAME")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CityName {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "SEQ_CITY_NAME_GEN")
    @SequenceGenerator(name = "SEQ_CITY_NAME_GEN", sequenceName = "SEQ_CITY_NAME", allocationSize = 1)
    @Column(name = "CITY_NAME_ID")
    private Long cityNameId;

    @Column(name = "CITY_ID", nullable = false)
    private Long cityId;

    // 이름 그대로 (검색 결과 괄호에 보임: "냐짱(나트랑)")
    @Column(name = "NAME", nullable = false, length = 200)
    private String name;

    // 검색용: 소문자, 공백 없앰 (IX_CITY_NAME_SEARCH)
    @Column(name = "SEARCH_KEY", nullable = false, length = 200)
    private String searchKey;

    private CityName(Long cityId, String name) {
        this.cityId = cityId;
        this.name = name;
        this.searchKey = toSearchKey(name);
    }

    /** 별칭 한 개 (실제 데이터는 CityDataLoader가 한꺼번에 넣고, 이 메서드는 시험 등에서 쓴다) */
    public static CityName of(Long cityId, String name) {
        return new CityName(cityId, name);
    }

    /** 검색용 글자로 바꾸기: 앞뒤·가운데 공백을 모두 없애고 소문자로 ("Nha Trang" -> "nhatrang", "오사카 시" -> "오사카시") */
    public static String toSearchKey(String text) {
        return text == null ? "" : text.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }
}
