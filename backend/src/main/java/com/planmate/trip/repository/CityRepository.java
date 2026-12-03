package com.planmate.trip.repository;

import com.planmate.trip.entity.City;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/**
 * CITY (도시) 넣기·꺼내기 (TRP-01-02). 도시 목록은 CityDataLoader가 처음 한 번 채운다.
 */
public interface CityRepository extends JpaRepository<City, Long> {

    /**
     * TRP-01-02 나라 이름으로 찾기: 나라 이름(한국어)이 검색어로 시작하는 도시 (큰 도시 먼저). 예) "일본" -> 도쿄·요코하마·오사카
     * prefix는 CityName.toSearchKey로 바꾸고 %·_를 뺀 값. 나라 이름도 공백을 빼고 비교한다("도미니카 공화국")
     */
    @Query("""
            select c from City c
            where lower(replace(c.countryNameKo, ' ', '')) like concat(:prefix, '%')
            order by c.population desc, c.cityId asc
            """)
    List<City> findByCountryPrefix(@Param("prefix") String prefix, Pageable pageable);
}
