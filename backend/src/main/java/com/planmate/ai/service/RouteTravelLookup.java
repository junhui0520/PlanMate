package com.planmate.ai.service;

import com.planmate.ai.service.AiPlan.Mode;
import com.planmate.ai.service.AiPlan.Node;
import com.planmate.ai.service.AiPlan.Travel;
import com.planmate.ai.service.AiPlan.TravelLookup;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.route.dto.RouteSegmentResponse;
import com.planmate.route.dto.RouteSegmentResponse.Status;
import com.planmate.route.service.RouteService;
import com.planmate.route.service.RouteService.SegmentPlace;
import com.planmate.route.service.RouteService.SegmentRequest;
import com.planmate.trip.entity.Trip;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * AI 추천의 실제 이동시간 (AIT-02-01 하루 순서용 이동시간 표). 추천 요청 하나에서만 만들어 쓴다.
 * 조회는 RouteService.lookupAndWait (RTE-02 경로 캐시 재사용, 동시 호출 5개, 해외는 저장하지 않음).
 *
 * - prepare(그날 장소, 출발·도착 장소 포함): 10곳 이하면 모든 쌍, 넘으면 각 장소에서 직선으로 가까운 5곳까지 실제 조회.
 *   10곳을 넘어도 필수 방문 장소와 출발·도착 장소(도착·출발·숙소)가 들어간 쌍은 항상 조회한다(기준값 확정 11/03).
 *   한 쌍은 앞 장소 -> 뒤 장소 한 방향만 조회하고, 순서 계산(known)에는 반대 방향 값도 쓴다.
 * - prepareRoute(정해진 순서): 이어지는 구간 중 아직 모르는 방향을 한꺼번에 조회한다.
 * - known: 조회한 값(반대 방향 포함), 없으면 직선거리 추정값. 외부를 부르지 않는다.
 * - actual: 그 방향의 조회 값. 아직 조회하지 않은 방향이면 이때 조회하고, 조회하지 못하면 추정값(confirmed = false)
 *   -> 시간표에서 '이동시간 미확인'(AIT-02-02).
 * - 같은 요청 안에서 한 번 조회한 방향은 실패했어도 다시 부르지 않는다.
 * - 이 요청의 조회는 모두 합쳐 budget 안에서만 기다린다. 시간이 다 되면 더 조회하지 않고 추정값(미확인)으로 둔다.
 *   budget은 경로 조회를 실제로 기다린 시간만 센다. AI 응답을 기다리는 시간은 넣지 않는다
 *   (AI 순서가 정해진 뒤에 조회할 방향이 시간 부족으로 '이동시간 미확인'이 되지 않게, 12/07 테스트에서 발견).
 */
final class RouteTravelLookup implements TravelLookup {

    /** 그날 장소가 이 수 이하면 모든 쌍을 실제 조회 (기준값 확정 11/03) */
    static final int ALL_PAIRS_MAX = 10;
    /** 넘으면 각 장소에서 직선으로 가까운 이 수의 장소까지 실제 조회 (기준값 확정 11/03) */
    static final int NEAREST = 5;

    private final RouteService routeService;
    private final Trip.TravelMode travelMode;
    private final TravelEstimator estimator;
    private final String timezone;
    private final Set<String> alwaysKeys;
    // 경로 조회에 더 기다릴 수 있는 시간 (조회로 기다린 만큼만 줄어든다)
    private long remainingNanos;

    // 조회한 방향 -> 확인된 이동시간 (확인되지 않은 방향은 넣지 않음)
    private final Map<Leg, Travel> found = new HashMap<>();
    // 조회를 시도한 방향 (실패·시간 초과 포함)
    private final Set<Leg> tried = new HashSet<>();

    /**
     * @param travelMode 이번 추천의 이동수단 (조건 창에서 고른 값)
     * @param timezone   여행 도시의 IANA 시간대 (해외 대중교통 조회에 넘김, 모르면 null)
     * @param alwaysKeys 항상 실제 조회할 장소(Node.key): 필수 방문 장소, 도착·출발·숙소 장소
     * @param budget     이 요청의 경로 조회를 기다리는 시간 합계 (AI 응답 대기 시간은 넣지 않음)
     */
    RouteTravelLookup(RouteService routeService, Trip.TravelMode travelMode, String timezone, Set<String> alwaysKeys,
                      Duration budget) {
        this.routeService = routeService;
        this.travelMode = travelMode;
        this.estimator = new TravelEstimator(Mode.valueOf(travelMode.name()));
        this.timezone = timezone;
        this.alwaysKeys = Set.copyOf(alwaysKeys);
        this.remainingNanos = budget.toNanos();
    }

    @Override
    public void prepare(List<Node> nodes) {
        List<Node> places = distinct(nodes);
        int count = places.size();
        Set<Integer> near = count <= ALL_PAIRS_MAX ? Set.of() : nearestPairs(places);
        List<Leg> legs = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            for (int j = i + 1; j < count; j++) {
                Node from = places.get(i);
                Node to = places.get(j);
                boolean wanted = count <= ALL_PAIRS_MAX
                        || near.contains(i * count + j)
                        || alwaysKeys.contains(from.key()) || alwaysKeys.contains(to.key());
                Leg leg = new Leg(from, to);
                // 어느 방향이든 이미 조회했으면 다시 부르지 않는다
                if (wanted && !tried.contains(leg) && !tried.contains(leg.reverse())) {
                    legs.add(leg);
                }
            }
        }
        fetch(legs);
    }

    @Override
    public void prepareRoute(List<Node> route) {
        List<Leg> legs = new ArrayList<>();
        for (int i = 0; i + 1 < route.size(); i++) {
            Node from = route.get(i);
            Node to = route.get(i + 1);
            Leg leg = new Leg(from, to);
            if (!from.key().equals(to.key()) && !tried.contains(leg) && !legs.contains(leg)) {
                legs.add(leg);
            }
        }
        fetch(legs);
    }

    @Override
    public Travel known(Node from, Node to) {
        if (from.key().equals(to.key())) {
            return new Travel(0, true);
        }
        Leg leg = new Leg(from, to);
        Travel value = found.get(leg);
        if (value != null) {
            return value;
        }
        Travel reverse = found.get(leg.reverse());
        if (reverse != null) {
            return new Travel(reverse.minutes(), false); // 반대 방향 값은 순서 계산에만 쓴다
        }
        return estimator.known(from, to);
    }

    @Override
    public Travel actual(Node from, Node to) {
        if (from.key().equals(to.key())) {
            return new Travel(0, true);
        }
        Leg leg = new Leg(from, to);
        if (!tried.contains(leg)) {
            fetch(List.of(leg));
        }
        Travel value = found.get(leg);
        return value != null ? value : estimator.known(from, to);
    }

    // 여러 방향을 한 번에 조회한다(동시 5개). 남은 기다림 시간이 없으면 부르지 않고 시도한 것으로만 둔다
    private void fetch(List<Leg> legs) {
        if (legs.isEmpty()) {
            return;
        }
        tried.addAll(legs);
        if (remainingNanos <= 0L) {
            return;
        }
        List<SegmentRequest> requests = legs.stream().map(this::request).toList();
        long started = System.nanoTime();
        List<RouteSegmentResponse> results = routeService.lookupAndWait(travelMode, requests,
                Duration.ofNanos(remainingNanos));
        remainingNanos -= System.nanoTime() - started;
        for (int i = 0; i < legs.size() && i < results.size(); i++) {
            RouteSegmentResponse result = results.get(i);
            if (result != null && result.status() == Status.CONFIRMED
                    && result.durationMin() != null && result.durationMin() > 0) {
                found.put(legs.get(i), new Travel(result.durationMin(), true));
            }
        }
    }

    // 방문 항목 ID·출발 시각 없이 장소 쌍만 넘긴다 (해외 대중교통은 출발 시각 없이 조회 = '예상' 값)
    private SegmentRequest request(Leg leg) {
        return new SegmentRequest(null, null, place(leg.from()), place(leg.to()), null, timezone);
    }

    private static SegmentPlace place(Node node) {
        return new SegmentPlace(PlaceResponse.Provider.valueOf(node.provider()), node.placeId(),
                BigDecimal.valueOf(node.lat()), BigDecimal.valueOf(node.lng()));
    }

    // 같은 장소(제공자 + 장소 ID)는 한 번만, 넘긴 순서 유지
    private static List<Node> distinct(List<Node> nodes) {
        Map<String, Node> byKey = new LinkedHashMap<>();
        nodes.forEach(node -> byKey.putIfAbsent(node.key(), node));
        return List.copyOf(byKey.values());
    }

    // 각 장소에서 직선으로 가까운 5곳까지의 쌍 (i < j, i * count + j로 표시)
    private static Set<Integer> nearestPairs(List<Node> places) {
        int count = places.size();
        Set<Integer> pairs = new HashSet<>();
        for (int i = 0; i < count; i++) {
            Node from = places.get(i);
            List<Integer> others = new ArrayList<>();
            for (int j = 0; j < count; j++) {
                if (j != i) {
                    others.add(j);
                }
            }
            others.sort(Comparator.comparingDouble((Integer j) -> TravelEstimator.meters(from, places.get(j)))
                    .thenComparingInt(j -> j));
            for (int k = 0; k < NEAREST && k < others.size(); k++) {
                int j = others.get(k);
                pairs.add(Math.min(i, j) * count + Math.max(i, j));
            }
        }
        return pairs;
    }

    /** 조회 방향 하나 (출발 장소 -> 도착 장소) */
    private record Leg(String fromKey, String toKey, Node from, Node to) {

        Leg(Node from, Node to) {
            this(from.key(), to.key(), from, to);
        }

        Leg reverse() {
            return new Leg(to, from);
        }

        // 같은 방향인지는 장소 key로만 본다(좌표 소수점 차이는 무시)
        @Override
        public boolean equals(Object other) {
            return other instanceof Leg leg && fromKey.equals(leg.fromKey) && toKey.equals(leg.toKey);
        }

        @Override
        public int hashCode() {
            return 31 * fromKey.hashCode() + toKey.hashCode();
        }
    }
}
