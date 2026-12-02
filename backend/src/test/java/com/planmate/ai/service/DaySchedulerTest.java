package com.planmate.ai.service;

import com.planmate.ai.service.AiPlan.Mode;
import com.planmate.ai.service.AiPlan.Node;
import com.planmate.ai.service.AiPlan.Pin;
import com.planmate.ai.service.AiPlan.PlannedVisit;
import com.planmate.ai.service.AiPlan.Range;
import com.planmate.ai.service.AiPlan.WarningType;
import com.planmate.ai.service.AiPlan.WeeklyHours;
import com.planmate.ai.service.AiPlanFixtures.FakeLookup;
import com.planmate.ai.service.DayScheduler.Frame;
import com.planmate.ai.service.DayScheduler.Stop;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.util.List;
import java.util.Map;

import static com.planmate.ai.service.AiPlanFixtures.hm;
import static com.planmate.ai.service.AiPlanFixtures.node;
import static org.assertj.core.api.Assertions.assertThat;

/** 하루 시간표 만들기·제약 검사 (AIT-02-02) */
class DaySchedulerTest {

    private static final WeeklyHours OPEN_ALWAYS = WeeklyHours.always();

    private final FakeLookup lookup = new FakeLookup(Mode.CAR);
    private final Node lodging = node("H", 0, 0);

    private Frame day(int start, int end) {
        return new Frame(2, DayOfWeek.WEDNESDAY, lodging, lodging, start, end, null);
    }

    private static Stop stop(long id, Node node, int stay, WeeklyHours hours) {
        return new Stop(id, null, node, Pin.NONE, stay, null, false, hours);
    }

    private static Stop timePin(long id, Node node, int start, int stay) {
        return new Stop(id, 100 + id, node, Pin.TIME, stay, start, false, OPEN_ALWAYS);
    }

    @Test
    void 앞_장소_종료와_이동시간_뒤로_5분_단위_올림으로_넣는다() {
        Node a = node("A", 0, 3_000); // 숙소에서 자동차 3km x 1.3 / 400 = 9.75 -> 10 + 5 = 15분
        Node b = node("B", 0, 3_500); // A에서 500m 걷기 10분

        DayScheduler.Result result = DayScheduler.schedule(day(hm(9, 0), hm(22, 0)),
                List.of(stop(1, a, 60, OPEN_ALWAYS), stop(2, b, 90, OPEN_ALWAYS)), List.of(), lookup);

        assertThat(result.visits()).hasSize(2);
        assertThat(result.visits().get(0).start()).isEqualTo(hm(9, 15));
        assertThat(result.visits().get(0).travelMinutes()).isEqualTo(15);
        assertThat(result.visits().get(1).start()).isEqualTo(hm(10, 25)); // 10:15 + 10분
        assertThat(result.overflow()).isEmpty();
        assertThat(result.warnings()).isEmpty();
    }

    @Test
    void 시간_고정_일정은_시각을_바꾸지_않고_그_사이에만_넣는다() {
        Node a = node("A", 0, 400);
        Node pinned = node("P", 0, 800);
        // 09:00 시작, A(120분)를 넣으면 고정 일정(10:00)에 늦으므로 고정 일정 뒤로 간다
        DayScheduler.Result result = DayScheduler.schedule(day(hm(9, 0), hm(22, 0)),
                List.of(stop(1, a, 120, OPEN_ALWAYS)), List.of(timePin(9, pinned, hm(10, 0), 60)), lookup);

        assertThat(result.visits()).hasSize(2);
        PlannedVisit first = result.visits().get(0);
        assertThat(first.candidateId()).isEqualTo(9L);
        assertThat(first.start()).isEqualTo(hm(10, 0));
        assertThat(first.pin()).isEqualTo(Pin.TIME);
        assertThat(result.visits().get(1).candidateId()).isEqualTo(1L);
        assertThat(result.visits().get(1).start()).isGreaterThanOrEqualTo(hm(11, 0));
    }

    @Test
    void 문_열기_전이면_여는_시각까지_기다린다() {
        WeeklyHours tenToSix = new WeeklyHours(Map.of(DayOfWeek.WEDNESDAY, List.of(new Range(hm(10, 0), hm(18, 0)))), false);

        DayScheduler.Result result = DayScheduler.schedule(day(hm(9, 0), hm(22, 0)),
                List.of(stop(1, node("A", 0, 300), 60, tenToSix)), List.of(), lookup);

        assertThat(result.visits().getFirst().start()).isEqualTo(hm(10, 0));
    }

    @Test
    void 그날_영업하지_않으면_넣지_않고_넘친_장소로_돌려준다() {
        WeeklyHours closedWednesday = new WeeklyHours(Map.of(DayOfWeek.THURSDAY, List.of(new Range(hm(9, 0), hm(18, 0)))), false);

        DayScheduler.Result result = DayScheduler.schedule(day(hm(9, 0), hm(22, 0)),
                List.of(stop(1, node("A", 0, 300), 60, closedWednesday)), List.of(), lookup);

        assertThat(result.visits()).isEmpty();
        assertThat(result.overflow()).hasSize(1);
    }

    @Test
    void 하루_가용_시간을_넘는_뒤_장소는_넘친다() {
        DayScheduler.Result result = DayScheduler.schedule(day(hm(9, 0), hm(13, 0)),
                List.of(stop(1, node("A", 0, 300), 180, OPEN_ALWAYS), stop(2, node("B", 0, 600), 120, OPEN_ALWAYS)),
                List.of(), lookup);

        assertThat(result.visits()).hasSize(1);
        assertThat(result.overflow().getFirst().candidateId()).isEqualTo(2L);
    }

    @Test
    void 영업시간을_모르면_넣고_경고한다() {
        DayScheduler.Result result = DayScheduler.schedule(day(hm(9, 0), hm(22, 0)),
                List.of(stop(1, node("A", 0, 300), 60, null)), List.of(), lookup);

        assertThat(result.visits()).hasSize(1);
        assertThat(result.warnings().getFirst().type()).isEqualTo(WarningType.OPENING_HOURS_UNKNOWN);
    }

    @Test
    void 실제_이동시간을_확인하지_못한_구간은_경고한다() {
        lookup.failed.add("A>B");

        DayScheduler.Result result = DayScheduler.schedule(day(hm(9, 0), hm(22, 0)),
                List.of(stop(1, node("A", 0, 300), 60, OPEN_ALWAYS), stop(2, node("B", 0, 3_000), 60, OPEN_ALWAYS)),
                List.of(), lookup);

        PlannedVisit second = result.visits().get(1);
        assertThat(second.travelConfirmed()).isFalse();
        assertThat(second.travelMinutes()).isNotNull(); // 추정값으로 시간은 계산한다
        assertThat(result.warnings().getFirst().type()).isEqualTo(WarningType.TRAVEL_UNCONFIRMED);
    }

    @Test
    void 날짜_고정_일정은_넘쳐도_빼지_않고_고정_충돌로_표시한다() {
        Stop dated = new Stop(5, 55L, node("D", 0, 300), Pin.DATE, 240, null, false, OPEN_ALWAYS);

        DayScheduler.Result result = DayScheduler.schedule(day(hm(9, 0), hm(11, 0)), List.of(dated), List.of(), lookup);

        assertThat(result.visits()).hasSize(1);
        assertThat(result.overflow()).isEmpty();
        assertThat(result.warnings().getFirst().type()).isEqualTo(WarningType.PIN_CONFLICT);
    }

    @Test
    void 시간_고정_일정이_가용_시간_밖이면_고정_충돌() {
        DayScheduler.Result result = DayScheduler.schedule(day(hm(11, 0), hm(22, 0)), List.of(),
                List.of(timePin(9, node("P", 0, 300), hm(10, 0), 60)), lookup);

        assertThat(result.visits().getFirst().start()).isEqualTo(hm(10, 0)); // 시각은 그대로
        assertThat(result.warnings().getFirst().type()).isEqualTo(WarningType.PIN_CONFLICT);
    }

    @Test
    void 마지막_날은_출발_장소까지_가서_출발_여유를_남겨야_한다() {
        Node airport = node("AIR", 0, 20_000); // 자동차 20km x 1.3 / 400 = 65 + 5 = 70분
        // 출발 18:00 - 공항 여유 120분 = 16:00까지 공항 도착
        Frame last = new Frame(3, DayOfWeek.FRIDAY, lodging, airport, hm(9, 0), hm(22, 0), hm(16, 0));

        DayScheduler.Result result = DayScheduler.schedule(last,
                List.of(stop(1, node("A", 0, 300), 180, OPEN_ALWAYS), stop(2, node("B", 0, 600), 180, OPEN_ALWAYS)),
                List.of(), lookup);

        // A 09:10~12:10(공항 도착 13:20, 괜찮음), B 12:20~15:20 -> 공항 도착 16:29 > 16:00 이므로 B는 넘친다
        assertThat(result.visits()).hasSize(1);
        assertThat(result.overflow().getFirst().candidateId()).isEqualTo(2L);
    }

    @Test
    void 열두시간제_변환과_무관하게_5분_단위_올림() {
        assertThat(AiPlan.ceil5(hm(9, 11))).isEqualTo(hm(9, 15));
        assertThat(AiPlan.ceil5(hm(9, 15))).isEqualTo(hm(9, 15));
        assertThat(AiPlan.ceil5(0)).isEqualTo(0);
    }
}
