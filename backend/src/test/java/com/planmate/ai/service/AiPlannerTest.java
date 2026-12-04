package com.planmate.ai.service;

import com.planmate.ai.service.AiPlan.Condition;
import com.planmate.ai.service.AiPlan.Day;
import com.planmate.ai.service.AiPlan.Density;
import com.planmate.ai.service.AiPlan.EndpointKind;
import com.planmate.ai.service.AiPlan.Mode;
import com.planmate.ai.service.AiPlan.Node;
import com.planmate.ai.service.AiPlan.Pin;
import com.planmate.ai.service.AiPlan.PinnedVisit;
import com.planmate.ai.service.AiPlan.Place;
import com.planmate.ai.service.AiPlan.PlannedDay;
import com.planmate.ai.service.AiPlan.PlannedVisit;
import com.planmate.ai.service.AiPlan.Result;
import com.planmate.ai.service.AiPlan.Status;
import com.planmate.ai.service.AiPlan.WarningType;
import com.planmate.ai.service.AiPlan.WeeklyHours;
import com.planmate.ai.service.AiPlanFixtures.FakeLookup;
import com.planmate.ai.service.DayScheduler.Frame;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.planmate.ai.service.AiPlanFixtures.hm;
import static com.planmate.ai.service.AiPlanFixtures.node;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 공동 후보로 일정 짜기 계산 전체 (AIT-02-01·02-02). AI 순서는 가짜 advisor로 시험 */
class AiPlannerTest {

    private static final WeeklyHours OPEN = WeeklyHours.always();

    private final Node lodging = node("H", 0, 0);
    private final FakeLookup lookup = new FakeLookup(Mode.CAR);

    private Condition condition(Density density) {
        return new Condition(Mode.CAR, density, hm(9, 0), hm(22, 0), null, null, null, null, null, lodging);
    }

    private static List<Day> days(int count) {
        List<Day> days = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            days.add(new Day(i, DayOfWeek.of(i)));
        }
        return days;
    }

    private static Place place(long id, double north, double east, boolean required) {
        return new Place(id, node("P" + id, north, east), required, 60, null, OPEN);
    }

    private static List<Long> ids(PlannedDay day) {
        return day.visits().stream().map(PlannedVisit::candidateId).toList();
    }

    // ===== AI가 정한 하루 순서 (AIT-02-01 6·7) =====

    @Test
    void AI가_정한_하루_순서를_그대로_쓰고_추천_이유와_서버_기준_순서의_총_이동시간을_남긴다() {
        // 숙소에서 동쪽으로 1·2·3km. 서버 기준 순서는 1 -> 2 -> 3, AI는 반대로 3 -> 2 -> 1
        List<Place> places = List.of(place(1, 0, 1000, false), place(2, 0, 2000, false), place(3, 0, 3000, false));
        AiPlan.OrderAdvisor advisor = (requests, travel) -> {
            // 순서는 그날 장소 목록(stops)의 번호로 답한다
            List<AiPlan.RequestStop> stops = requests.getFirst().stops();
            List<Integer> order = new ArrayList<>();
            for (long id : new long[]{3, 2, 1}) {
                for (int i = 0; i < stops.size(); i++) {
                    if (stops.get(i).candidateId() == id) {
                        order.add(i);
                    }
                }
            }
            return Map.of(1, new AiPlan.DayAdvice(order, "동쪽 끝부터 돌아와요."));
        };

        Result result = AiPlanner.plan(condition(Density.NORMAL), days(1), places, List.of(), lookup, () -> {
        }, advisor);

        assertThat(ids(result.days().getFirst())).containsExactly(3L, 2L, 1L);
        assertThat(result.reasons()).containsEntry(1, "동쪽 끝부터 돌아와요.");
        // 총 이동시간은 서버가 계산: AI 순서(3 -> 2 -> 1)가 서버 기준 순서(1 -> 2 -> 3)보다 길다
        assertThat(result.serverOrderMinutes()).isLessThan(result.recommendedOrderMinutes());
    }

    @Test
    void AI에게는_이동시간_표를_모두_준비한_뒤_장소가_있는_날만_한_번에_묻는다() {
        List<Place> places = List.of(place(1, 0, 1000, true), place(2, 0, 2000, false));
        List<List<AiPlan.DayRequest>> asked = new ArrayList<>();
        List<Integer> preparedWhenAsked = new ArrayList<>();
        AiPlan.OrderAdvisor advisor = (requests, travel) -> {
            asked.add(requests);
            preparedWhenAsked.add(lookup.prepareCalls.size());
            return Map.of();
        };

        Result result = AiPlanner.plan(condition(Density.RELAXED), days(3), places, List.of(), lookup, () -> {
        }, advisor);

        assertThat(asked).hasSize(1);
        assertThat(preparedWhenAsked).containsExactly(3); // 3일 모두 표를 준비한 뒤
        List<AiPlan.DayRequest> requests = asked.getFirst();
        assertThat(requests).isNotEmpty();
        assertThat(requests).allSatisfy(request -> {
            assertThat(request.stops()).isNotEmpty();
            assertThat(request.start()).isEqualTo(lodging);
        });
        assertThat(requests.stream().flatMap(request -> request.stops().stream())
                .map(AiPlan.RequestStop::candidateId).toList()).containsExactlyInAnyOrder(1L, 2L);
        // 답하지 않은 날은 서버 기준 순서, 이유 없음
        assertThat(result.reasons()).isEmpty();
        assertThat(result.serverOrderMinutes()).isEqualTo(result.recommendedOrderMinutes());
    }

    @Test
    void 순서를_정할_장소가_없으면_AI를_부르지_않는다() {
        List<Integer> calls = new ArrayList<>();
        AiPlan.OrderAdvisor advisor = (requests, travel) -> {
            calls.add(1);
            return Map.of();
        };

        Result result = AiPlanner.plan(condition(Density.NORMAL), days(2), List.of(), List.of(), lookup, () -> {
        }, advisor);

        assertThat(calls).isEmpty();
        assertThat(result.reasons()).isEmpty();
    }

    @Test
    void AI_순서가_그날_장소와_맞지_않으면_멈춘다() {
        List<Place> places = List.of(place(1, 0, 1000, false), place(2, 0, 2000, false));
        AiPlan.OrderAdvisor advisor = (requests, travel) -> Map.of(1, new AiPlan.DayAdvice(List.of(0, 0), "이유"));

        assertThatThrownBy(() -> AiPlanner.plan(condition(Density.NORMAL), days(1), places, List.of(), lookup, () -> {
        }, advisor)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 하루_틀_첫날은_도착_후_준비_시간_마지막_날은_출발_여유() {
        Node airport = node("AIR", 0, 30_000);
        Condition condition = new Condition(Mode.TRANSIT_WALK, Density.NORMAL, hm(9, 0), hm(22, 0),
                airport, hm(10, 30), airport, hm(18, 0), EndpointKind.AIRPORT, lodging);

        Frame first = AiPlanner.frame(condition, new Day(1, DayOfWeek.MONDAY), 3);
        Frame middle = AiPlanner.frame(condition, new Day(2, DayOfWeek.TUESDAY), 3);
        Frame last = AiPlanner.frame(condition, new Day(3, DayOfWeek.WEDNESDAY), 3);

        assertThat(first.windowStart()).isEqualTo(hm(11, 0)); // 10:30 + 30분
        assertThat(first.start()).isEqualTo(airport);
        assertThat(first.end()).isEqualTo(lodging);
        assertThat(middle.windowStart()).isEqualTo(hm(9, 0));
        assertThat(middle.deadline()).isNull();
        assertThat(last.deadline()).isEqualTo(hm(16, 0)); // 18:00 - 공항 120분
        assertThat(last.end()).isEqualTo(airport);
    }

    @Test
    void 이른_도착이면_활동_시작_시각부터() {
        Condition condition = new Condition(Mode.CAR, Density.NORMAL, hm(9, 0), hm(22, 0),
                node("AIR", 0, 1_000), hm(7, 0), null, null, null, null);

        assertThat(AiPlanner.frame(condition, new Day(1, DayOfWeek.MONDAY), 2).windowStart()).isEqualTo(hm(9, 0));
    }

    @Test
    void 가까운_장소끼리_같은_날로_나눈다() {
        // 서쪽 묶음(1, 2, 3)과 동쪽 묶음(4, 5, 6), 서로 30km
        List<Place> places = List.of(place(1, 0, -30_000, false), place(4, 0, 30_000, false),
                place(2, 500, -30_000, false), place(5, 500, 30_000, false),
                place(3, 0, -30_500, false), place(6, 0, 30_500, false));

        Result result = AiPlanner.plan(condition(Density.NORMAL), days(2), places, List.of(), lookup);

        List<Long> day1 = ids(result.days().get(0));
        List<Long> day2 = ids(result.days().get(1));
        assertThat(day1).hasSize(3);
        assertThat(day2).hasSize(3);
        boolean westFirst = day1.contains(1L);
        assertThat(westFirst ? day1.containsAll(List.of(1L, 2L, 3L)) : day1.containsAll(List.of(4L, 5L, 6L))).isTrue();
        assertThat(result.unplacedCandidateIds()).isEmpty();
        assertThat(result.status()).isEqualTo(Status.DONE);
    }

    @Test
    void 도착_장소가_도시에서_멀어도_첫날이_비지_않는다() {
        // 장소 4곳은 서로 1km 안, 공항은 50km 밖. 예전에는 첫날 중심이 공항이라 4곳이 모두 2일차로 갔다(12/04 수정)
        Node airport = node("AIR", 0, 50_000);
        Condition condition = new Condition(Mode.CAR, Density.NORMAL, hm(9, 0), hm(22, 0),
                airport, hm(9, 0), null, null, null, lodging);
        List<Place> places = List.of(place(1, 0, 0, false), place(2, 500, 0, false),
                place(3, 0, 500, false), place(4, 500, 500, false));

        Result result = AiPlanner.plan(condition, days(2), places, List.of(), lookup);

        List<Long> day1 = ids(result.days().get(0));
        List<Long> day2 = ids(result.days().get(1));
        assertThat(day1).hasSize(2).contains(3L); // 공항에서 가장 가까운 3으로 시작
        assertThat(day2).hasSize(2);
        assertThat(result.unplacedCandidateIds()).isEmpty();
    }

    @Test
    void 출발_장소가_도시에서_멀어도_마지막_날이_비지_않는다() {
        Node airport = node("AIR", 0, 50_000);
        Condition condition = new Condition(Mode.CAR, Density.NORMAL, hm(9, 0), hm(22, 0),
                airport, hm(9, 0), airport, hm(21, 0), EndpointKind.AIRPORT, lodging);
        List<Place> places = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            places.add(place(i, (i % 2) * 500, (i / 2) * 500, false));
        }

        Result result = AiPlanner.plan(condition, days(3), places, List.of(), lookup);

        assertThat(result.days()).allSatisfy(day -> assertThat(ids(day)).isNotEmpty());
        assertThat(result.unplacedCandidateIds()).isEmpty();
    }

    @Test
    void 밀도를_넘는_장소는_필수_먼저_넣고_나머지는_일정에_넣지_못한_장소() {
        // 여유(하루 3곳), 하루 여행에 5곳. 필수 4·5는 후보 추가가 늦어도 먼저 들어간다
        List<Place> places = List.of(place(1, 0, 1_000, false), place(2, 0, 2_000, false), place(3, 0, 3_000, false),
                place(4, 0, 4_000, true), place(5, 0, 5_000, true));

        Result result = AiPlanner.plan(condition(Density.RELAXED), days(1), places, List.of(), lookup);

        assertThat(ids(result.days().getFirst())).hasSize(3);
        assertThat(ids(result.days().getFirst()).containsAll(List.of(4L, 5L))).isTrue();
        assertThat(result.unplacedCandidateIds()).hasSize(2);
        assertThat(result.requiredMissing()).isEqualTo(0);
        assertThat(result.status()).isEqualTo(Status.DONE);
    }

    @Test
    void 필수_방문을_못_넣으면_검토_필요() {
        // 하루 3시간에 필수 2곳(각 120분) -> 한 곳만 들어감
        Condition shortDay = new Condition(Mode.CAR, Density.NORMAL, hm(9, 0), hm(12, 0), null, null, null, null,
                null, lodging);
        List<Place> places = List.of(new Place(1, node("P1", 0, 300), true, 120, null, OPEN),
                new Place(2, node("P2", 0, 600), true, 120, null, OPEN));

        Result result = AiPlanner.plan(shortDay, days(1), places, List.of(), lookup);

        assertThat(result.requiredMissing()).isEqualTo(1);
        assertThat(result.status()).isEqualTo(Status.NEEDS_REVIEW);
        assertThat(result.warnings().stream().anyMatch(w -> w.type() == WarningType.REQUIRED_UNPLACED)).isTrue();
    }

    @Test
    void 고정_일정의_날짜와_시간은_바뀌지_않는다() {
        PinnedVisit timeFixed = new PinnedVisit(70, 7, 2, Pin.TIME, hm(13, 0), 90, node("P7", 0, 1_000), OPEN);
        PinnedVisit dateFixed = new PinnedVisit(80, 8, 1, Pin.DATE, hm(15, 0), 60, node("P8", 0, -1_000), OPEN);
        List<Place> places = List.of(place(1, 0, 2_000, false), place(2, 0, -2_000, false));

        Result result = AiPlanner.plan(condition(Density.NORMAL), days(2), places, List.of(timeFixed, dateFixed), lookup);

        PlannedVisit pinnedTime = result.days().get(1).visits().stream().filter(v -> v.candidateId() == 7L).findFirst()
                .orElseThrow();
        assertThat(pinnedTime.start()).isEqualTo(hm(13, 0));
        assertThat(pinnedTime.stayMinutes()).isEqualTo(90);
        assertThat(pinnedTime.visitId()).isEqualTo(70L);
        assertThat(ids(result.days().get(0)).contains(8L)).isTrue(); // 날짜 고정은 1일차 그대로
        assertThat(result.status()).isEqualTo(Status.DONE);
    }

    @Test
    void 하루에_넘친_장소는_다른_날로_옮긴다() {
        // 1일차 기준점 근처(고정 일정 옆)에 장소가 몰려 있어도, 시간이 모자라면 다른 날로 간다
        PinnedVisit anchor = new PinnedVisit(90, 9, 1, Pin.DATE, hm(9, 0), 60, node("P9", 0, 0), OPEN);
        Condition shortDays = new Condition(Mode.CAR, Density.PACKED, hm(9, 0), hm(13, 0), null, null, null, null,
                null, lodging);
        List<Place> places = List.of(new Place(1, node("P1", 0, 300), false, 90, null, OPEN),
                new Place(2, node("P2", 0, 600), false, 90, null, OPEN),
                new Place(3, node("P3", 0, 900), false, 90, null, OPEN));

        Result result = AiPlanner.plan(shortDays, days(2), places, List.of(anchor), lookup);

        int total = result.days().get(0).visits().size() + result.days().get(1).visits().size();
        assertThat(total).isEqualTo(4); // 고정 1 + 장소 3 모두 들어감
        assertThat(result.days().get(1).visits()).isNotEmpty();
        assertThat(result.unplacedCandidateIds()).isEmpty();
    }

    @Test
    void 다른_날에_넣어_볼_때는_이동시간_표를_새로_준비하지_않고_넣은_날만_끝에_다시_준비한다() {
        // P1은 숙소 옆이라 1일차(월)로 나뉘지만 화요일에만 열어 2일차로 옮겨진다
        WeeklyHours tuesdayOnly = new WeeklyHours(
                java.util.Map.of(DayOfWeek.TUESDAY, List.of(new AiPlan.Range(hm(9, 0), hm(18, 0)))), false);
        Condition day9to18 = new Condition(Mode.CAR, Density.PACKED, hm(9, 0), hm(18, 0), null, null, null, null,
                null, lodging);
        List<Place> places = List.of(new Place(1, node("P1", 0, 500), false, 60, null, tuesdayOnly),
                new Place(2, node("P2", 0, 1_000), false, 60, null, OPEN),
                new Place(3, node("P3", 0, 20_000), false, 60, null, OPEN),
                new Place(4, node("P4", 0, 20_500), false, 60, null, OPEN));

        Result result = AiPlanner.plan(day9to18, days(2), places, List.of(), lookup);

        assertThat(ids(result.days().get(1)).contains(1L)).isTrue();
        // 처음에 날마다 한 번(2번) + 장소를 옮겨 넣은 2일차를 끝에 한 번. 넣어 볼 때는 준비하지 않는다
        assertThat(lookup.prepareCalls).hasSize(3);
        assertThat(lookup.prepareCalls.get(2))
                .isEqualTo(Set.of("KAKAO:H", "KAKAO:P1", "KAKAO:P3", "KAKAO:P4"));
        // 순서를 정할 때마다(넣어 볼 때 포함) 그 순서의 구간을 알려 준다: 숙소 -> 방문들 -> 숙소
        assertThat(lookup.routeCalls.size()).isGreaterThan(3);
        for (List<String> route : lookup.routeCalls) {
            assertThat(route.getFirst()).isEqualTo("KAKAO:H");
            assertThat(route.getLast()).isEqualTo("KAKAO:H");
        }
    }

    @Test
    void 필수_장소가_들어갈_자리가_없으면_필수가_아닌_장소와_바꾼다() {
        // 하루 4시간, 장소마다 100분이라 하루 2곳까지. 필수 3은 화요일(2일차)만 영업하는데 처음엔 1일차로 나뉜다.
        // 2일차가 필수가 아닌 장소로 차 있으면 그중 하나를 빼고 3을 넣고, 뺀 장소는 1일차로 간다
        Condition noLodging = new Condition(Mode.CAR, Density.PACKED, hm(9, 0), hm(13, 0), null, null, null, null,
                null, null);
        WeeklyHours tuesdayOnly = new WeeklyHours(
                java.util.Map.of(DayOfWeek.TUESDAY, List.of(new AiPlan.Range(hm(9, 0), hm(18, 0)))), false);
        List<Place> places = List.of(new Place(3, node("P3", 0, 0), true, 100, null, tuesdayOnly),
                new Place(1, node("P1", 0, 400), false, 100, null, OPEN),
                new Place(2, node("P2", 0, 450), false, 100, null, OPEN),
                new Place(4, node("P4", 0, 500), false, 100, null, OPEN),
                new Place(5, node("P5", 0, 550), false, 100, null, OPEN));

        Result result = AiPlanner.plan(noLodging, days(2), places, List.of(), lookup);

        assertThat(result.requiredMissing()).isEqualTo(0);
        assertThat(ids(result.days().get(1)).contains(3L)).isTrue();
        assertThat(result.days().get(0).visits()).hasSize(2);
        assertThat(result.days().get(1).visits()).hasSize(2);
        assertThat(result.unplacedCandidateIds()).hasSize(1); // 4곳 자리에 5곳
    }

    @Test
    void 영업시간을_모르는_장소만_있으면_확인_필요() {
        List<Place> places = List.of(new Place(1, node("P1", 0, 300), false, 60, null, null));

        Result result = AiPlanner.plan(condition(Density.NORMAL), days(1), places, List.of(), lookup);

        assertThat(result.status()).isEqualTo(Status.NEEDS_CONFIRM);
    }

    @Test
    void 이동시간을_확인하지_못하면_검토_필요() {
        // 추정값만 있는 이동시간(실제 조회 전)은 확인되지 않은 값
        Result result = AiPlanner.plan(condition(Density.NORMAL), days(1),
                List.of(place(1, 0, 3_000, false), place(2, 0, 6_000, false)), List.of(),
                new TravelEstimator(Mode.CAR));

        assertThat(result.status()).isEqualTo(Status.NEEDS_REVIEW);
        assertThat(result.days().getFirst().visits()).hasSize(2); // 초안은 만든다
    }

    @Test
    void 추천_순서의_총_이동시간은_후보_추가_순서보다_길지_않다() {
        // 후보 추가 순서(1 -> 2 -> 3)는 왔다 갔다 하는 순서
        List<Place> places = List.of(place(1, 0, 3_000, false), place(2, 0, 1_000, false), place(3, 0, 2_000, false));

        Result result = AiPlanner.plan(condition(Density.NORMAL), days(1), places, List.of(), lookup);

        assertThat(ids(result.days().getFirst())).containsExactly(2L, 3L, 1L);
        assertThat(result.recommendedOrderMinutes()).isLessThan(result.defaultOrderMinutes());
    }

    @Test
    void 날마다_이동시간_표를_준비한다() {
        AiPlanner.plan(condition(Density.NORMAL), days(1), List.of(place(1, 0, 3_000, false)), List.of(), lookup);

        assertThat(lookup.prepared.contains("KAKAO:P1")).isTrue();
        assertThat(lookup.prepared.contains("KAKAO:H")).isTrue(); // 숙소(출발·도착)도 포함
    }

    @Test
    void 같은_입력이면_같은_결과() {
        List<Place> places = List.of(place(1, 0, -30_000, false), place(2, 500, 30_000, false),
                place(3, 1_000, -29_000, true), place(4, 0, 31_000, false));

        Result first = AiPlanner.plan(condition(Density.NORMAL), days(2), places, List.of(), lookup);
        Result second = AiPlanner.plan(condition(Density.NORMAL), days(2), places, List.of(), lookup);

        assertThat(first).isEqualTo(second);
    }

    @Test
    void 날마다_첫_시간표를_만든_뒤_이동시간_확인_끝을_한_번_알린다() {
        // AIT-07-01 생성 중 단계 "이동시간 확인 중 -> 시간표 만드는 중"
        List<Place> places = List.of(place(1, 0, -30_000, false), place(4, 0, 30_000, false),
                place(2, 500, -30_000, false), place(5, 500, 30_000, false));
        List<Integer> preparedDaysAtSignal = new ArrayList<>();

        Result withSignal = AiPlanner.plan(condition(Density.NORMAL), days(2), places, List.of(), lookup,
                () -> preparedDaysAtSignal.add(lookup.prepareCalls.size()));
        Result without = AiPlanner.plan(condition(Density.NORMAL), days(2), places, List.of(), new FakeLookup(Mode.CAR));

        assertThat(preparedDaysAtSignal).containsExactly(2); // 이틀 모두 이동시간 표를 준비한 뒤 한 번
        assertThat(withSignal).isEqualTo(without); // 알림은 계산 결과를 바꾸지 않는다
    }
}
