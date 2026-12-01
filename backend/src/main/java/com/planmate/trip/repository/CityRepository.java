package com.planmate.trip.repository;

import com.planmate.trip.entity.City;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * CITY (도시) 넣기·꺼내기 (TRP-01-02). 도시 목록은 CityDataLoader가 처음 한 번 채운다.
 */
public interface CityRepository extends JpaRepository<City, Long> {
}
