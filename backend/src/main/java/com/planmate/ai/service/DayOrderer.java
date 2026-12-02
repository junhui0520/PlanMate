package com.planmate.ai.service;

import com.planmate.ai.service.AiPlan.Node;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.ToIntBiFunction;

/**
 * 서버 기준 하루 방문 순서 (AIT-02-01 5): 이동시간 표로 가까운 곳부터 잇고(가장 가까운 이웃),
 * 교차하는 두 구간을 풀어(2-opt) 이동시간 합이 작은 순서를 만든다. 출발(숙소·도착 장소)·도착(숙소·출발 장소)은 고정.
 * AI 순서와 비교하는 기준이고, AI를 연결하기 전에는 이 순서로 시간표를 만든다.
 * 장소는 하루 최대 25곳이라 모든 경우를 다 따져도 빠르다.
 */
final class DayOrderer {

    /** 순서를 더 줄여 보는 최대 반복 횟수 (끝없이 돌지 않게) */
    private static final int MAX_PASSES = 50;

    private DayOrderer() {
    }

    /**
     * @param start 그날 출발 장소(없으면 null): 첫날 도착 장소 또는 숙소
     * @param end   그날 도착 장소(없으면 null): 마지막 날 출발 장소 또는 숙소
     * @param stops 순서를 정할 장소
     * @param cost  두 장소 사이 이동시간(분)
     * @return stops의 번호(0부터)를 방문 순서대로
     */
    static List<Integer> order(Node start, Node end, List<Node> stops, ToIntBiFunction<Node, Node> cost) {
        int n = stops.size();
        if (n <= 1) {
            return n == 0 ? List.of() : List.of(0);
        }
        List<Integer> best;
        if (start != null) {
            best = nearestFrom(start, -1, stops, cost);
        } else {
            // 출발 장소가 없으면 어느 장소에서 시작하든 해 보고 가장 짧은 것 (같으면 앞 번호)
            best = null;
            int bestCost = Integer.MAX_VALUE;
            for (int first = 0; first < n; first++) {
                List<Integer> tried = nearestFrom(stops.get(first), first, stops, cost);
                int triedCost = pathCost(start, end, stops, tried, cost);
                if (triedCost < bestCost) {
                    best = tried;
                    bestCost = triedCost;
                }
            }
        }
        return twoOpt(start, end, stops, best, cost);
    }

    /** 출발 장소 -> 순서대로 -> 도착 장소의 총 이동시간 (없는 끝은 빼고 셈) */
    static int pathCost(Node start, Node end, List<Node> stops, List<Integer> order, ToIntBiFunction<Node, Node> cost) {
        int total = 0;
        Node prev = start;
        for (int index : order) {
            Node current = stops.get(index);
            if (prev != null) {
                total += cost.applyAsInt(prev, current);
            }
            prev = current;
        }
        if (prev != null && end != null && !order.isEmpty()) {
            total += cost.applyAsInt(prev, end);
        }
        return total;
    }

    // 가장 가까운 이웃: from에서 시작해 아직 안 간 장소 중 가장 가까운 곳으로 (같으면 앞 번호). firstIndex >= 0이면 그 장소를 맨 앞에
    private static List<Integer> nearestFrom(Node from, int firstIndex, List<Node> stops, ToIntBiFunction<Node, Node> cost) {
        int n = stops.size();
        boolean[] used = new boolean[n];
        List<Integer> order = new ArrayList<>(n);
        Node current = from;
        if (firstIndex >= 0) {
            used[firstIndex] = true;
            order.add(firstIndex);
        }
        while (order.size() < n) {
            int next = -1;
            int nextCost = Integer.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                if (!used[i]) {
                    int c = cost.applyAsInt(current, stops.get(i));
                    if (c < nextCost) {
                        next = i;
                        nextCost = c;
                    }
                }
            }
            used[next] = true;
            order.add(next);
            current = stops.get(next);
        }
        return order;
    }

    // 2-opt: 구간 하나를 뒤집어 총 이동시간이 줄면 바꾸고, 더 줄지 않을 때까지 반복 (방향이 다른 이동시간도 전체를 다시 셈)
    private static List<Integer> twoOpt(Node start, Node end, List<Node> stops, List<Integer> order,
                                        ToIntBiFunction<Node, Node> cost) {
        List<Integer> best = new ArrayList<>(order);
        int bestCost = pathCost(start, end, stops, best, cost);
        for (int pass = 0; pass < MAX_PASSES; pass++) {
            boolean improved = false;
            for (int i = 0; i < best.size() - 1; i++) {
                for (int j = i + 1; j < best.size(); j++) {
                    List<Integer> tried = new ArrayList<>(best);
                    Collections.reverse(tried.subList(i, j + 1));
                    int triedCost = pathCost(start, end, stops, tried, cost);
                    if (triedCost < bestCost) {
                        best = tried;
                        bestCost = triedCost;
                        improved = true;
                    }
                }
            }
            if (!improved) {
                break;
            }
        }
        return List.copyOf(best);
    }
}
