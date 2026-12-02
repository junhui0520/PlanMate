package com.planmate.ai.service;

import com.planmate.ai.service.AiPlan.Mode;
import com.planmate.ai.service.AiPlan.Node;
import com.planmate.ai.service.AiPlan.Travel;
import com.planmate.ai.service.AiPlan.TravelLookup;

/**
 * 직선거리로 이동시간 추정 (AIT-02-01 '장소 간 직선거리 x 이동수단별 보정값', 외부 호출 없음).
 * 날짜 배분, 실제 조회를 하지 않는 먼 쌍, 조회에 실패한 구간의 순서 계산에 쓴다. 추정값은 항상 confirmed = false.
 *
 * 보정값은 정의서에 숫자가 없어 제안값으로 둔다(확정 필요).
 * - 직선 700m 이하는 걷기(RTE-02-01과 같은 기준)
 * - 실제 길은 직선보다 1.3배 길다고 본다
 * - 걷기 분당 70m(약 시속 4km), 대중교통 분당 250m(약 시속 15km) + 기다림 10분, 자동차 분당 400m(약 시속 24km) + 주차 5분
 */
public final class TravelEstimator implements TravelLookup {

    static final long WALK_MAX_METERS = 700L;
    static final double DETOUR = 1.3;
    static final double WALK_METERS_PER_MINUTE = 70d;
    static final double TRANSIT_METERS_PER_MINUTE = 250d;
    static final int TRANSIT_WAIT_MINUTES = 10;
    static final double CAR_METERS_PER_MINUTE = 400d;
    static final int CAR_EXTRA_MINUTES = 5;

    private static final double EARTH_RADIUS_METERS = 6_371_000d;

    private final Mode mode;

    public TravelEstimator(Mode mode) {
        this.mode = mode;
    }

    @Override
    public Travel known(Node from, Node to) {
        return new Travel(minutes(mode, from, to), false);
    }

    @Override
    public Travel actual(Node from, Node to) {
        return known(from, to);
    }

    /** 추정 이동시간(분, 올림). 같은 장소면 0 */
    public static int minutes(Mode mode, Node from, Node to) {
        if (from.key().equals(to.key())) {
            return 0;
        }
        double meters = meters(from, to);
        if (meters <= 0d) {
            return 0;
        }
        double road = meters * DETOUR;
        if (meters <= WALK_MAX_METERS) {
            return (int) Math.ceil(road / WALK_METERS_PER_MINUTE);
        }
        return switch (mode) {
            case TRANSIT_WALK -> (int) Math.ceil(road / TRANSIT_METERS_PER_MINUTE) + TRANSIT_WAIT_MINUTES;
            case CAR -> (int) Math.ceil(road / CAR_METERS_PER_MINUTE) + CAR_EXTRA_MINUTES;
        };
    }

    /** 두 좌표 사이 직선거리(m, 하버사인) */
    public static double meters(Node from, Node to) {
        double lat1 = Math.toRadians(from.lat());
        double lat2 = Math.toRadians(to.lat());
        double dLat = lat2 - lat1;
        double dLng = Math.toRadians(to.lng() - from.lng());
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.min(1d, Math.sqrt(h)));
    }
}
