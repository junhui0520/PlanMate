package com.planmate.ai.service;

import com.planmate.ai.service.AiPlan.Mode;
import com.planmate.ai.service.AiPlan.Node;
import com.planmate.ai.service.AiPlan.Travel;
import com.planmate.ai.service.AiPlan.TravelLookup;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** AI 계산 시험용 장소·이동시간 (DB·외부 호출 없음) */
final class AiPlanFixtures {

    /** 위도 1도의 길이(m) - TravelEstimator와 같은 지구 반지름 기준 */
    static final double METERS_PER_DEGREE = Math.PI / 180d * 6_371_000d;
    static final double BASE_LAT = 37.5;
    static final double BASE_LNG = 127.0;

    private AiPlanFixtures() {
    }

    /** 기준점에서 북쪽으로 northMeters, 동쪽으로 eastMeters 떨어진 장소 */
    static Node node(String id, double northMeters, double eastMeters) {
        double lat = BASE_LAT + northMeters / METERS_PER_DEGREE;
        double lng = BASE_LNG + eastMeters / (METERS_PER_DEGREE * Math.cos(Math.toRadians(BASE_LAT)));
        return new Node("KAKAO", id, lat, lng);
    }

    static int hm(int hour, int minute) {
        return hour * 60 + minute;
    }

    /**
     * 직선거리 추정값을 '실제 조회 값'처럼 돌려준다. 실패로 만들 쌍은 failed에 넣는다.
     * prepare·prepareRoute로 받은 장소를 부른 차례대로 남긴다
     */
    static final class FakeLookup implements TravelLookup {
        private final Mode mode;
        final Set<String> failed = new HashSet<>();
        final Set<String> prepared = new HashSet<>();
        final List<Set<String>> prepareCalls = new ArrayList<>();
        final List<List<String>> routeCalls = new ArrayList<>();

        FakeLookup(Mode mode) {
            this.mode = mode;
        }

        @Override
        public void prepare(List<Node> nodes) {
            nodes.forEach(node -> prepared.add(node.key()));
            Set<String> keys = new HashSet<>();
            nodes.forEach(node -> keys.add(node.key()));
            prepareCalls.add(keys);
        }

        @Override
        public void prepareRoute(List<Node> route) {
            routeCalls.add(route.stream().map(Node::key).toList());
        }

        @Override
        public Travel known(Node from, Node to) {
            return new Travel(TravelEstimator.minutes(mode, from, to), true);
        }

        @Override
        public Travel actual(Node from, Node to) {
            boolean fail = failed.contains(from.placeId() + ">" + to.placeId());
            return new Travel(TravelEstimator.minutes(mode, from, to), !fail);
        }
    }
}
