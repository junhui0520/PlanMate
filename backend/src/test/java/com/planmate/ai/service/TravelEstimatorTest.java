package com.planmate.ai.service;

import com.planmate.ai.service.AiPlan.Mode;
import com.planmate.ai.service.AiPlan.Node;
import org.junit.jupiter.api.Test;

import static com.planmate.ai.service.AiPlanFixtures.node;
import static org.assertj.core.api.Assertions.assertThat;

/** 직선거리 이동시간 추정 (AIT-02-01, 보정값은 제안값) */
class TravelEstimatorTest {

    private final Node origin = node("O", 0, 0);

    @Test
    void 같은_장소는_0분() {
        assertThat(TravelEstimator.minutes(Mode.TRANSIT_WALK, origin, node("O", 0, 0))).isEqualTo(0);
    }

    @Test
    void 직선_700m_이하는_걷기로_추정한다() {
        // 500m x 1.3 = 650m, 분당 70m -> 9.3분 -> 10분
        assertThat(TravelEstimator.minutes(Mode.TRANSIT_WALK, origin, node("A", 500, 0))).isEqualTo(10);
        assertThat(TravelEstimator.minutes(Mode.CAR, origin, node("A", 500, 0))).isEqualTo(10);
    }

    @Test
    void 대중교통은_기다림_10분을_더한다() {
        // 5km x 1.3 = 6.5km, 분당 250m -> 26분 + 10분
        assertThat(TravelEstimator.minutes(Mode.TRANSIT_WALK, origin, node("B", 5_000, 0))).isEqualTo(36);
    }

    @Test
    void 자동차는_주차_5분을_더한다() {
        // 5km x 1.3 = 6.5km, 분당 400m -> 16.25분 -> 17분 + 5분
        assertThat(TravelEstimator.minutes(Mode.CAR, origin, node("B", 5_000, 0))).isEqualTo(22);
    }

    @Test
    void 추정값은_실제_조회_값이_아니다() {
        TravelEstimator estimator = new TravelEstimator(Mode.TRANSIT_WALK);
        assertThat(estimator.actual(origin, node("B", 5_000, 0)).confirmed()).isFalse();
        assertThat(estimator.known(origin, node("B", 5_000, 0)).minutes()).isEqualTo(36);
    }
}
