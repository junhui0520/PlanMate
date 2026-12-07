package com.planmate.ai.service;

import com.planmate.ai.service.AiPlan.Mode;
import com.planmate.ai.service.AiPlan.Node;
import com.planmate.ai.service.AiPlan.Travel;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.route.dto.RouteSegmentResponse;
import com.planmate.route.dto.RouteSegmentResponse.Status;
import com.planmate.route.entity.RouteSegment;
import com.planmate.route.service.RouteService;
import com.planmate.route.service.RouteService.SegmentRequest;
import com.planmate.trip.entity.Trip;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.planmate.ai.service.AiPlanFixtures.node;
import static org.assertj.core.api.Assertions.assertThat;

/** AIT-02-01 하루 순서용 실제 이동시간 표 (RTE-02 조회는 가짜 RouteService로 대신함) */
class RouteTravelLookupTest {

    private static final Duration BUDGET = Duration.ofSeconds(30);
    private static final String TOKYO = "Asia/Tokyo";

    private final Node a = node("A", 0, 0);
    private final Node b = node("B", 0, 2_000);
    private final Node c = node("C", 0, 4_000);
    private final Node d = node("D", 2_000, 0);
    private final FakeRouteService routes = new FakeRouteService();

    private RouteTravelLookup lookup(Set<String> always, Duration budget) {
        return new RouteTravelLookup(routes, Trip.TravelMode.TRANSIT_WALK, TOKYO, always, budget);
    }

    @Test
    void 열_곳_이하면_모든_쌍을_한_방향씩_한_번에_조회한다() {
        lookup(Set.of(), BUDGET).prepare(List.of(a, b, c, d));

        assertThat(routes.calls).hasSize(1);
        assertThat(routes.calls.getFirst()).containsExactly("A>B", "A>C", "A>D", "B>C", "B>D", "C>D");
    }

    @Test
    void 조회_요청은_장소_쌍_이동수단_시간대만_넘긴다() {
        lookup(Set.of(), BUDGET).prepare(List.of(a, b));

        SegmentRequest request = routes.requests.getFirst();
        assertThat(request.fromVisitId()).isNull();
        assertThat(request.departAt()).isNull(); // 출발 시각 없이 조회('예상' 값)
        assertThat(request.timezone()).isEqualTo(TOKYO);
        assertThat(request.from().provider()).isEqualTo(PlaceResponse.Provider.KAKAO);
        assertThat(request.from().placeId()).isEqualTo("A");
        assertThat(request.to().lat().doubleValue()).isEqualTo(b.lat());
        assertThat(request.to().lng().doubleValue()).isEqualTo(b.lng());
        assertThat(routes.modes).containsExactly(Trip.TravelMode.TRANSIT_WALK);
    }

    @Test
    void 순서_계산은_반대_방향_값도_쓰고_시간표는_그_방향을_따로_조회한다() {
        RouteTravelLookup lookup = lookup(Set.of(), BUDGET);
        lookup.prepare(List.of(a, b));

        assertThat(lookup.known(a, b)).isEqualTo(new Travel(routes.minutes("A>B"), true));
        assertThat(lookup.known(b, a)).isEqualTo(new Travel(routes.minutes("A>B"), false));
        assertThat(routes.calls).hasSize(1); // known은 외부를 부르지 않는다

        assertThat(lookup.actual(b, a)).isEqualTo(new Travel(routes.minutes("B>A"), true));
        assertThat(routes.calls).hasSize(2);
        assertThat(routes.calls.get(1)).containsExactly("B>A");
    }

    @Test
    void 한_번_조회한_쌍은_다시_부르지_않는다() {
        RouteTravelLookup lookup = lookup(Set.of(), BUDGET);
        lookup.prepare(List.of(a, b));
        lookup.prepare(List.of(b, a));
        lookup.prepare(List.of(a, b, c));
        lookup.actual(a, b);

        assertThat(routes.calls).hasSize(2);
        assertThat(routes.calls.get(1)).containsExactly("A>C", "B>C");
    }

    @Test
    void 조회하지_못한_구간은_추정값으로_미확인이고_다시_부르지_않는다() {
        routes.failed.add("A>B");
        RouteTravelLookup lookup = lookup(Set.of(), BUDGET);
        lookup.prepare(List.of(a, b));

        Travel travel = lookup.actual(a, b);

        assertThat(travel.confirmed()).isFalse();
        assertThat(travel.minutes()).isEqualTo(TravelEstimator.minutes(Mode.TRANSIT_WALK, a, b));
        assertThat(routes.calls).hasSize(1);
    }

    @Test
    void 정해진_순서의_모르는_구간만_한꺼번에_조회한다() {
        RouteTravelLookup lookup = lookup(Set.of(), BUDGET);
        lookup.prepare(List.of(a, b, c)); // A>B, A>C, B>C

        lookup.prepareRoute(List.of(a, c, b, a));

        assertThat(routes.calls).hasSize(2);
        assertThat(routes.calls.get(1)).containsExactly("C>B", "B>A");
    }

    @Test
    void 같은_장소는_0분으로_확인된_값() {
        RouteTravelLookup lookup = lookup(Set.of(), BUDGET);

        assertThat(lookup.known(a, a)).isEqualTo(new Travel(0, true));
        assertThat(lookup.actual(a, node("A", 0, 0))).isEqualTo(new Travel(0, true));
        assertThat(routes.calls).isEmpty();
    }

    @Test
    void 기다릴_시간이_없으면_조회하지_않고_추정값() {
        RouteTravelLookup lookup = lookup(Set.of(), Duration.ZERO);
        lookup.prepare(List.of(a, b));

        Travel travel = lookup.actual(a, b);

        assertThat(routes.calls).isEmpty();
        assertThat(travel.confirmed()).isFalse();
    }

    @Test
    void 조회_밖에서_흐른_시간은_예산에서_빠지지_않는다() throws InterruptedException {
        // 예산 1초. 표를 준비한 뒤 AI 응답을 기다리는 것처럼 예산보다 오래 쉰 다음 반대 방향을 조회한다
        RouteTravelLookup lookup = lookup(Set.of(), Duration.ofSeconds(1));
        lookup.prepare(List.of(a, b));

        Thread.sleep(1_200);
        Travel travel = lookup.actual(b, a);

        assertThat(routes.calls).hasSize(2);
        assertThat(routes.calls.get(1)).containsExactly("B>A");
        assertThat(travel).isEqualTo(new Travel(routes.minutes("B>A"), true));
    }

    @Test
    void 조회로_기다린_시간이_예산을_다_쓰면_더_조회하지_않는다() {
        routes.delay = Duration.ofMillis(300);
        RouteTravelLookup lookup = lookup(Set.of(), Duration.ofMillis(200));
        lookup.prepare(List.of(a, b));

        Travel travel = lookup.actual(b, a);

        assertThat(routes.calls).hasSize(1);
        assertThat(travel.confirmed()).isFalse();
    }

    @Test
    void 열_곳을_넘으면_가까운_5곳까지와_항상_조회할_장소의_쌍만_조회한다() {
        // 숙소 H(서쪽 끝)와 동쪽으로 늘어선 장소 11곳 = 12곳. 간격을 조금씩 늘려 거리가 같은 경우가 없게 둔다
        Node lodging = node("H", 0, 0);
        List<Node> nodes = new ArrayList<>(List.of(lodging));
        double east = 0;
        for (int i = 1; i <= 11; i++) {
            east += 900 + i * 100;
            nodes.add(node("P" + i, 0, east));
        }

        lookup(Set.of("KAKAO:H"), BUDGET).prepare(nodes);

        Set<String> asked = new HashSet<>(routes.calls.getFirst());
        for (int i = 1; i <= 11; i++) {
            assertThat(asked.contains("H>P" + i)).isTrue(); // 숙소가 들어간 쌍은 모두
        }
        assertThat(asked.contains("P1>P2")).isTrue();
        assertThat(asked.contains("P1>P11")).isFalse(); // 멀리 떨어진 쌍은 조회하지 않음(추정값)
        assertThat(asked.size()).isLessThan(12 * 11 / 2);
        for (Node from : nodes) {
            long partners = asked.stream()
                    .filter(leg -> leg.startsWith(from.placeId() + ">") || leg.endsWith(">" + from.placeId()))
                    .count();
            assertThat(partners).isGreaterThanOrEqualTo(RouteTravelLookup.NEAREST);
        }
    }

    /** 조회를 기록하고, 실패로 정한 방향 말고는 확인된 이동시간을 돌려주는 가짜 RouteService */
    private static final class FakeRouteService extends RouteService {

        final List<List<String>> calls = new ArrayList<>();
        final List<SegmentRequest> requests = new ArrayList<>();
        final List<Trip.TravelMode> modes = new ArrayList<>();
        final Set<String> failed = new HashSet<>();
        // 조회 한 번에 걸리는 시간 (예산 시험용)
        Duration delay = Duration.ZERO;

        FakeRouteService() {
            super(null, null, null, null, null, null);
        }

        // 방향마다 다른 값: 출발·도착 장소 ID 글자로 만든 분
        int minutes(String leg) {
            return 5 + Math.abs(leg.hashCode() % 40);
        }

        @Override
        public List<RouteSegmentResponse> lookupAndWait(Trip.TravelMode tripMode, List<SegmentRequest> segments,
                                                        Duration wait) {
            if (!delay.isZero()) {
                try {
                    Thread.sleep(delay.toMillis());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            modes.add(tripMode);
            List<String> legs = new ArrayList<>();
            List<RouteSegmentResponse> result = new ArrayList<>();
            for (SegmentRequest segment : segments) {
                requests.add(segment);
                String leg = segment.from().placeId() + ">" + segment.to().placeId();
                legs.add(leg);
                boolean ok = !failed.contains(leg);
                result.add(new RouteSegmentResponse(null, null, RouteSegment.Provider.KAKAO,
                        segment.from().placeId(), segment.to().placeId(), RouteSegment.TravelMode.TRANSIT_WALK,
                        ok ? Status.CONFIRMED : Status.UNKNOWN, ok ? minutes(leg) : null, ok ? 1_000L : null,
                        List.of(), null, null, null, null, null, null, false));
            }
            calls.add(legs);
            return result;
        }
    }
}
