package com.planmate.route.repository;

import com.planmate.route.entity.RouteSegment;
import com.planmate.route.entity.RouteSegment.Provider;
import com.planmate.route.entity.RouteSegment.TravelMode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * ROUTE_SEGMENT (구간 경로) 넣기·꺼내기 (RTE-02-01).
 * 캐시 기준 = 제공자 + 출발 장소 + 도착 장소 + 이동수단 + 출발 시간대(UQ_ROUTE_SEGMENT_01).
 * 출발 시간대는 해외 대중교통만 있고 나머지는 비어 있어서, 비었을 때(IS NULL)와 있을 때를 나눠 찾는다.
 */
public interface RouteSegmentRepository extends JpaRepository<RouteSegment, Long> {

    // 해외 대중교통: 출발 시간대(0~23)까지 같아야 같은 구간
    Optional<RouteSegment> findByProviderAndFromPlaceIdAndToPlaceIdAndTravelModeAndDepartHour(
            Provider provider, String fromPlaceId, String toPlaceId, TravelMode travelMode, Integer departHour);

    // 그 밖의 구간: 출발 시간대가 비어 있는 행
    Optional<RouteSegment> findByProviderAndFromPlaceIdAndToPlaceIdAndTravelModeAndDepartHourIsNull(
            Provider provider, String fromPlaceId, String toPlaceId, TravelMode travelMode);

    /**
     * 만료된 구간(EXPIRES_AT이 지금보다 이전)을 지운다 (RTE-02-01 캐시 24시간, 정리 작업). 지운 행 수.
     * 지운 구간은 다음에 화면이 열 때 다시 조회된다.
     */
    @Modifying
    @Query("delete from RouteSegment s where s.expiresAt < :now")
    int deleteExpiredBefore(@Param("now") LocalDateTime now);
}
