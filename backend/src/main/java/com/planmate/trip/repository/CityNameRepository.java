package com.planmate.trip.repository;

import com.planmate.trip.entity.CityName;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/**
 * CITY_NAME (도시 별칭) 꺼내기 (TRP-01-02 도시 검색).
 */
public interface CityNameRepository extends JpaRepository<CityName, Long> {

    /**
     * 검색어로 시작하는 별칭 (큰 도시 먼저). 한 도시의 별칭이 여러 개 맞을 수 있어서 부르는 쪽이 도시별로 묶는다.
     * prefix는 CityName.toSearchKey로 바꾸고 %·_를 뺀 값 (도시 이름에는 없는 글자).
     */
    @Query("""
            select n from CityName n, City c
            where c.cityId = n.cityId and n.searchKey like concat(:prefix, '%')
            order by c.population desc, c.cityId asc, n.cityNameId asc
            """)
    List<CityName> findByPrefix(@Param("prefix") String prefix, Pageable pageable);
}
