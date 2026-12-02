package com.planmate.ai.service;

import com.planmate.ai.service.AiPlan.Mode;
import com.planmate.ai.service.AiPlan.Node;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.ToIntBiFunction;

import static com.planmate.ai.service.AiPlanFixtures.node;
import static org.assertj.core.api.Assertions.assertThat;

/** 서버 기준 하루 순서 (AIT-02-01 5: 가까운 곳부터 + 교차 풀기, 출발·도착 고정) */
class DayOrdererTest {

    private final ToIntBiFunction<Node, Node> cost = (from, to) -> TravelEstimator.minutes(Mode.CAR, from, to);

    @Test
    void 출발_장소에서_가까운_곳부터_잇는다() {
        Node start = node("S", 0, 0);
        List<Node> stops = List.of(node("C", 3_000, 0), node("A", 1_000, 0), node("B", 2_000, 0));

        assertThat(DayOrderer.order(start, null, stops, cost)).containsExactly(1, 2, 0);
    }

    @Test
    void 도착_장소가_있으면_도착_쪽을_마지막에_둔다() {
        Node start = node("S", 0, 0);
        Node end = node("E", 0, 0); // 숙소로 돌아옴
        // 동쪽 1km, 북쪽 1km, 북동 1km: 어느 순서든 숙소로 돌아오는 고리
        List<Node> stops = List.of(node("A", 0, 1_000), node("B", 1_000, 1_000), node("C", 1_000, 0));

        List<Integer> order = DayOrderer.order(start, end, stops, cost);

        int total = DayOrderer.pathCost(start, end, stops, order, cost);
        int crossing = DayOrderer.pathCost(start, end, stops, List.of(0, 2, 1), cost); // 대각선 두 번 = 교차
        assertThat(total).isLessThan(crossing);
    }

    @Test
    void 교차하는_두_구간을_풀어_총_이동시간을_줄인다() {
        // 가장 가까운 이웃만 쓰면 엇갈리는 배치: 출발 S, 도착 E가 고정
        Node start = node("S", 0, 0);
        Node end = node("E", 0, 6_000);
        List<Node> stops = List.of(node("A", 0, 1_000), node("B", 2_500, 2_000), node("C", 0, 3_000),
                node("D", 2_500, 4_000), node("F", 0, 5_000));

        List<Integer> order = DayOrderer.order(start, end, stops, cost);

        int total = DayOrderer.pathCost(start, end, stops, order, cost);
        int added = DayOrderer.pathCost(start, end, stops, List.of(0, 1, 2, 3, 4), cost);
        assertThat(total).isLessThanOrEqualTo(added);
        assertThat(order).hasSize(5);
    }

    @Test
    void 출발_장소가_없으면_가장_짧은_시작점을_고른다() {
        List<Node> stops = List.of(node("B", 2_000, 0), node("A", 0, 0), node("C", 4_000, 0));

        List<Integer> order = DayOrderer.order(null, null, stops, cost);

        // 한쪽 끝에서 시작해 반대쪽 끝까지 (A -> B -> C 또는 C -> B -> A)
        assertThat(order.get(1)).isEqualTo(0);
    }

    @Test
    void 장소가_없거나_하나면_그대로() {
        assertThat(DayOrderer.order(null, null, List.of(), cost)).isEmpty();
        assertThat(DayOrderer.order(node("S", 0, 0), null, List.of(node("A", 1_000, 0)), cost)).containsExactly(0);
    }
}
