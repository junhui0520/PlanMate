package com.planmate.ai.service;

import com.planmate.ai.service.AiPlan.Condition;
import com.planmate.ai.service.AiPlan.Day;
import com.planmate.ai.service.AiPlan.DayAdvice;
import com.planmate.ai.service.AiPlan.DayRequest;
import com.planmate.ai.service.AiPlan.Node;
import com.planmate.ai.service.AiPlan.OrderAdvisor;
import com.planmate.ai.service.AiPlan.Pin;
import com.planmate.ai.service.AiPlan.PinnedVisit;
import com.planmate.ai.service.AiPlan.Place;
import com.planmate.ai.service.AiPlan.PlannedDay;
import com.planmate.ai.service.AiPlan.RequestStop;
import com.planmate.ai.service.AiPlan.Result;
import com.planmate.ai.service.AiPlan.Status;
import com.planmate.ai.service.AiPlan.TravelLookup;
import com.planmate.ai.service.AiPlan.Warning;
import com.planmate.ai.service.AiPlan.WarningType;
import com.planmate.ai.service.DayScheduler.Frame;
import com.planmate.ai.service.DayScheduler.Stop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntBiFunction;

/**
 * 공동 후보로 일정 짜기 계산 (AIT-02-01·02-02). AI(OrderAdvisor)가 없으면 서버 기준 순서로, 같은 입력이면 항상 같은 결과.
 * 1) 날짜별 틀: 하루 가용 시간, 출발·도착 장소
 * 2) 날짜 배분(직선거리, DayDistributor)
 * 3) 날마다 이동시간 표 준비(TravelLookup.prepare) -> 하루 순서 -> 시간표(DayScheduler)
 *    - 하루 순서: AI가 정한 순서(OrderAdvisor, 모든 날을 한 번에 묻는다). AI가 없거나 그날 답이 없으면 서버 기준 순서(DayOrderer)
 *    - 서버 기준 순서의 총 이동시간도 계산해 AI 순서와 비교한다(결과의 serverOrderMinutes). 비교 결과로 순서를 바꾸지는 않는다(확정 필요)
 * 4) 하루에 넘친 장소는 다른 날에 넣어 보고(필수 먼저, 그날 원래 장소가 빠지거나 고정 충돌이 생기면 안 됨),
 *    필수 장소가 그래도 안 들어가면 어느 날의 필수가 아닌 장소 하나와 바꿔 본다(빠진 장소는 다시 다른 날을 찾음).
 *    끝까지 안 되면 '일정에 넣지 못한 장소'(공동 후보에 그대로 남음).
 *    넣어 볼 때는 그날 이동시간 표를 새로 조회하지 않고(순서는 아는 값·추정값, 시간표의 연속 구간만 조회) 외부 호출을 줄인다.
 *    넣은 날은 끝에 그날 장소 전체의 이동시간 표로 순서·시간표를 한 번 더 만든다(장소가 빠지거나 고정 충돌이 늘면 넣어 볼 때 결과 유지)
 * 5) 결과 상태: 필수 누락·고정 충돌·이동시간 미확인 = 검토 필요 / 영업시간 미확인만 = 확인 필요 / 그 밖 = 추천 완료
 */
public final class AiPlanner {

    private AiPlanner() {
    }

    /**
     * @param condition 서버 검사를 통과한 조건
     * @param days      여행 날짜(1일차부터)
     * @param places    배치할 공동 후보(고정되지 않은 것, 위치가 확인된 것만)
     * @param pins      고정된 기존 방문(날짜 고정·시간 고정)
     * @param lookup    이동시간 (직선거리 추정 또는 실제 조회)
     */
    public static Result plan(Condition condition, List<Day> days, List<Place> places, List<PinnedVisit> pins,
                              TravelLookup lookup) {
        return plan(condition, days, places, pins, lookup, () -> {
        });
    }

    /**
     * 위와 같고, 날마다 이동시간 표를 준비한 뒤(대부분의 이동시간 조회가 끝난 때) travelChecked를 부른다.
     * 생성 중 단계 표시(AIT-07-01 "이동시간 확인 중 -> 시간표 만드는 중")에 쓴다
     */
    public static Result plan(Condition condition, List<Day> days, List<Place> places, List<PinnedVisit> pins,
                              TravelLookup lookup, Runnable travelChecked) {
        return plan(condition, days, places, pins, lookup, travelChecked, null);
    }

    /**
     * 위와 같고, 하루 순서를 advisor(AI)에게 묻는다(null이면 서버 기준 순서). 이동시간 표를 모두 준비한 뒤
     * travelChecked를 부르고 advisor를 한 번 부른다. advisor가 던진 예외는 그대로 나간다(추천 실패)
     */
    public static Result plan(Condition condition, List<Day> days, List<Place> places, List<PinnedVisit> pins,
                              TravelLookup lookup, Runnable travelChecked, OrderAdvisor advisor) {
        int dayCount = days.size();
        List<Frame> frames = days.stream().map(day -> frame(condition, day, dayCount)).toList();
        DayDistributor.Assignment assignment = DayDistributor.distribute(frames, condition.density(), condition.mode(),
                condition.arrival(), condition.departure(), places, pins);

        Map<Integer, DayWork> work = new LinkedHashMap<>();
        for (Frame frame : frames) {
            List<Stop> stops = new ArrayList<>();
            assignment.byDay().getOrDefault(frame.dayNo(), List.of()).forEach(place -> stops.add(stop(place)));
            List<Stop> timePins = new ArrayList<>();
            for (PinnedVisit pin : pins) {
                if (pin.dayNo() == frame.dayNo()) {
                    (pin.pin() == Pin.TIME ? timePins : stops).add(stop(pin));
                }
            }
            DayWork day = new DayWork(frame, stops, timePins);
            DayWork.prepareTable(frame, stops, timePins, lookup);
            work.put(frame.dayNo(), day);
        }
        travelChecked.run();

        // 하루 순서: AI에게 한 번에 묻고(장소가 있는 날만), 답한 날은 그 순서로, 아니면 서버 기준 순서로 시간표를 만든다
        Map<Integer, DayAdvice> advice = advise(advisor, work, lookup);
        for (DayWork day : work.values()) {
            DayAdvice dayAdvice = advice.get(day.frame.dayNo());
            if (dayAdvice != null) {
                day.result = DayWork.schedule(day.frame, day.stops, day.timePins, lookup, dayAdvice.order());
                day.reason = dayAdvice.reason();
            } else {
                day.result = DayWork.run(day.frame, day.stops, day.timePins, lookup, false);
            }
        }

        // 넘친 장소: 원래 날에서 빼고(그날 시간표에는 없음), 다른 날에 넣어 본다
        List<Stop> overflow = new ArrayList<>();
        for (DayWork day : work.values()) {
            overflow.addAll(day.result.overflow());
            day.stops.removeAll(day.result.overflow());
        }
        assignment.unassigned().forEach(place -> overflow.add(stop(place)));
        overflow.sort(Comparator.comparing((Stop stop) -> !stop.required()).thenComparingLong(Stop::candidateId));
        List<Stop> unplaced = new ArrayList<>();
        // 필수 방문 장소가 들어갈 날이 없으면, 그날의 필수가 아닌 장소를 빼고 넣어 본다. 빠진 장소는 다시 다른 날을 찾는다
        for (int i = 0; i < overflow.size(); i++) {
            Stop stop = overflow.get(i);
            if (moveToAnotherDay(stop, work, condition.density().maxPerDay(), lookup)) {
                continue;
            }
            Stop evicted = stop.required() ? replaceOptional(stop, work, lookup) : null;
            if (evicted == null) {
                unplaced.add(stop);
            } else {
                overflow.add(evicted);
            }
        }
        // 장소를 옮겨 넣은 날: 그날 장소 전체의 이동시간 표로 다시 만들어 본다
        for (DayWork day : work.values()) {
            if (day.moved) {
                DayScheduler.Result full = DayWork.run(day.frame, day.stops, day.timePins, lookup, true);
                if (full.overflow().isEmpty() && pinConflicts(full) <= pinConflicts(day.result)) {
                    day.result = full;
                }
            }
        }
        return result(work, unplaced, lookup);
    }

    // AI에게 물을 날: 순서를 정할 장소가 있는 날. advisor가 없거나 물을 날이 없으면 부르지 않는다
    private static Map<Integer, DayAdvice> advise(OrderAdvisor advisor, Map<Integer, DayWork> work, TravelLookup lookup) {
        if (advisor == null) {
            return Map.of();
        }
        List<DayRequest> requests = new ArrayList<>();
        for (DayWork day : work.values()) {
            if (!day.stops.isEmpty()) {
                requests.add(day.request());
            }
        }
        if (requests.isEmpty()) {
            return Map.of();
        }
        Map<Integer, DayAdvice> advice = advisor.advise(List.copyOf(requests), lookup);
        for (DayRequest request : requests) {
            DayAdvice dayAdvice = advice.get(request.dayNo());
            if (dayAdvice != null && !isPermutation(dayAdvice.order(), request.stops().size())) {
                // advisor가 검사해서 넘기는 값이라 여기 오면 코드 실수
                throw new IllegalStateException("AI 순서가 그날 장소와 맞지 않음: dayNo=" + request.dayNo());
            }
        }
        return advice;
    }

    static boolean isPermutation(List<Integer> order, int size) {
        if (order == null || order.size() != size) {
            return false;
        }
        boolean[] seen = new boolean[size];
        for (Integer index : order) {
            if (index == null || index < 0 || index >= size || seen[index]) {
                return false;
            }
            seen[index] = true;
        }
        return true;
    }

    /**
     * 하루 틀 (AIT-02-02 하루 가용 시간, 기준값 확정)
     * - 일반일: 활동 시작 ~ 활동 종료
     * - 첫날: 도착 시각 + 준비 시간(30분)과 활동 시작 중 늦은 시각 ~ 활동 종료
     * - 마지막 날: 활동 시작 ~ (출발 시각 - 출발 장소까지 이동시간 - 출발 여유). 이동시간은 마지막 장소에 따라 달라서
     *   deadline(출발 시각 - 출발 여유)만 두고 장소를 넣을 때 확인한다. 출발 장소 없이 시각만 있으면 여유 0분(확정 필요)
     * - 출발 장소: 첫날은 도착 장소(없으면 숙소), 그 밖은 숙소. 도착 장소: 마지막 날은 출발 장소(없으면 숙소), 그 밖은 숙소
     */
    static Frame frame(Condition condition, Day day, int dayCount) {
        boolean first = day.dayNo() == 1;
        boolean last = day.dayNo() == dayCount;
        int windowStart = condition.activityStart();
        if (first && condition.arrivalTime() != null) {
            windowStart = Math.max(condition.arrivalTime() + AiPlan.ARRIVAL_PREP_MINUTES, condition.activityStart());
        }
        Integer deadline = null;
        if (last && condition.departureTime() != null) {
            int margin = condition.departure() != null && condition.departureKind() != null
                    ? condition.departureKind().marginMinutes() : 0;
            deadline = condition.departureTime() - margin;
        }
        Node start = first && condition.arrival() != null ? condition.arrival() : condition.lodging();
        Node end = last && condition.departure() != null ? condition.departure() : condition.lodging();
        return new Frame(day.dayNo(), day.dayOfWeek(), start, end, windowStart, condition.activityEnd(), deadline);
    }

    // 다른 날(그날 장소들의 중심에서 가까운 날부터)에 넣어 순서·시간표를 다시 만들어 본다.
    // 그날 원래 장소가 하나도 빠지지 않고 고정 충돌이 늘지 않아야 받아들인다
    private static boolean moveToAnotherDay(Stop stop, Map<Integer, DayWork> work, int maxPerDay, TravelLookup lookup) {
        List<DayWork> days = new ArrayList<>(work.values());
        days.sort(Comparator.comparingDouble((DayWork day) -> day.distanceTo(stop.node()))
                .thenComparingInt(day -> day.frame.dayNo()));
        for (DayWork day : days) {
            if (day.result.visits().size() >= maxPerDay) {
                continue;
            }
            List<Stop> trial = new ArrayList<>(day.stops);
            trial.add(stop);
            DayScheduler.Result tried = DayWork.run(day.frame, trial, day.timePins, lookup, false);
            if (tried.overflow().isEmpty() && pinConflicts(tried) <= pinConflicts(day.result)) {
                day.stops.add(stop);
                day.result = tried;
                day.moved = true;
                day.reason = null; // 서버 기준 순서로 다시 만든 날은 AI 추천 이유를 쓰지 않는다
                return true;
            }
        }
        return false;
    }

    // 필수 장소 하나를 넣으려고 어느 날의 필수가 아닌 장소 하나를 뺀다(뒤에 넣은 장소부터 빼 봄). 뺀 장소를 돌려주고, 못 넣으면 null
    private static Stop replaceOptional(Stop stop, Map<Integer, DayWork> work, TravelLookup lookup) {
        List<DayWork> days = new ArrayList<>(work.values());
        days.sort(Comparator.comparingDouble((DayWork day) -> day.distanceTo(stop.node()))
                .thenComparingInt(day -> day.frame.dayNo()));
        for (DayWork day : days) {
            List<Stop> placed = day.result.placedStops();
            for (int i = placed.size() - 1; i >= 0; i--) {
                Stop victim = placed.get(i);
                if (victim.required() || victim.pin() != Pin.NONE) {
                    continue;
                }
                List<Stop> trial = new ArrayList<>(day.stops);
                trial.remove(victim);
                trial.add(stop);
                DayScheduler.Result tried = DayWork.run(day.frame, trial, day.timePins, lookup, false);
                if (tried.overflow().isEmpty() && pinConflicts(tried) <= pinConflicts(day.result)) {
                    day.stops.remove(victim);
                    day.stops.add(stop);
                    day.result = tried;
                    day.moved = true;
                    day.reason = null;
                    return victim;
                }
            }
        }
        return null;
    }

    private static long pinConflicts(DayScheduler.Result result) {
        return result.warnings().stream().filter(warning -> warning.type() == WarningType.PIN_CONFLICT).count();
    }

    private static Result result(Map<Integer, DayWork> work, List<Stop> unplaced, TravelLookup lookup) {
        List<PlannedDay> days = new ArrayList<>();
        List<Warning> warnings = new ArrayList<>();
        int defaultMinutes = 0;
        int recommendedMinutes = 0;
        int serverMinutes = 0;
        Map<Integer, String> reasons = new LinkedHashMap<>();
        ToIntBiFunction<Node, Node> known = (from, to) -> lookup.known(from, to).minutes();
        for (DayWork day : work.values()) {
            days.add(new PlannedDay(day.frame.dayNo(), day.result.visits()));
            warnings.addAll(day.result.warnings());
            // 총 이동시간 비교(V04): 그날 넣은 장소를 후보 추가 순서로 갔을 때 vs 추천 순서
            List<Stop> placed = day.result.placedStops();
            List<Node> nodes = placed.stream().map(Stop::node).toList();
            List<Integer> recommended = new ArrayList<>();
            for (int i = 0; i < placed.size(); i++) {
                recommended.add(i);
            }
            List<Integer> byAdded = new ArrayList<>(recommended);
            byAdded.sort(Comparator.comparingLong(i -> placed.get(i).candidateId()));
            Node end = day.frame.deadline() == null ? null : day.frame.end();
            defaultMinutes += DayOrderer.pathCost(day.frame.start(), end, nodes, byAdded, known);
            recommendedMinutes += DayOrderer.pathCost(day.frame.start(), end, nodes, recommended, known);
            // 같은 장소를 서버 기준 순서로 갔을 때 (AI 순서와 비교, AIT-02-01 7)
            List<Integer> serverOrder = DayOrderer.order(day.frame.start(), day.frame.end(), nodes, known);
            serverMinutes += DayOrderer.pathCost(day.frame.start(), end, nodes, serverOrder, known);
            if (day.reason != null) {
                reasons.put(day.frame.dayNo(), day.reason);
            }
        }
        List<Long> unplacedIds = new ArrayList<>();
        int requiredMissing = 0;
        for (Stop stop : unplaced) {
            unplacedIds.add(stop.candidateId());
            if (stop.required()) {
                requiredMissing++;
                warnings.add(new Warning(WarningType.REQUIRED_UNPLACED, null, stop.candidateId(), null));
            }
        }
        return new Result(status(warnings), List.copyOf(days), List.copyOf(unplacedIds), List.copyOf(warnings),
                requiredMissing, defaultMinutes, recommendedMinutes, serverMinutes, Map.copyOf(reasons));
    }

    // 결과 상태 (AIT-02-02)
    static Status status(List<Warning> warnings) {
        boolean review = warnings.stream().anyMatch(warning -> warning.type() != WarningType.OPENING_HOURS_UNKNOWN);
        if (review) {
            return Status.NEEDS_REVIEW;
        }
        return warnings.isEmpty() ? Status.DONE : Status.NEEDS_CONFIRM;
    }

    private static Stop stop(Place place) {
        return new Stop(place.candidateId(), place.visitId(), place.node(), Pin.NONE, place.stayMinutes(), null,
                place.required(), place.hours());
    }

    private static Stop stop(PinnedVisit pin) {
        return new Stop(pin.candidateId(), pin.visitId(), pin.node(), pin.pin(), pin.stayMinutes(),
                pin.pin() == Pin.TIME ? pin.start() : null, false, pin.hours());
    }

    // 하루 계산 상태
    private static final class DayWork {
        private final Frame frame;
        private final List<Stop> stops; // 시간을 새로 정할 장소(공동 후보 + 날짜 고정)
        private final List<Stop> timePins;
        private DayScheduler.Result result;
        private boolean moved; // 다른 날에서 장소를 옮겨 넣었는지
        private String reason; // AI 추천 이유 (AI 순서를 그대로 쓴 날만)

        private DayWork(Frame frame, List<Stop> stops, List<Stop> timePins) {
            this.frame = frame;
            this.stops = stops;
            this.timePins = timePins;
        }

        // 그날 이동시간 표 준비: 출발·도착 장소, 순서를 정할 장소, 시간 고정 일정
        private static void prepareTable(Frame frame, List<Stop> stops, List<Stop> timePins, TravelLookup lookup) {
            List<Node> nodes = new ArrayList<>();
            if (frame.start() != null) {
                nodes.add(frame.start());
            }
            stops.forEach(stop -> nodes.add(stop.node()));
            timePins.forEach(pin -> nodes.add(pin.node()));
            if (frame.end() != null) {
                nodes.add(frame.end());
            }
            lookup.prepare(List.copyOf(nodes));
        }

        // (그날 이동시간 표 준비) -> 서버 기준 순서 -> 그 순서의 구간 준비 -> 시간표
        // fullTable = false(다른 날 장소를 넣어 볼 때, 표를 이미 준비했을 때)면 이동시간 표를 새로 조회하지 않는다
        private static DayScheduler.Result run(Frame frame, List<Stop> stops, List<Stop> timePins, TravelLookup lookup,
                                               boolean fullTable) {
            if (fullTable) {
                prepareTable(frame, stops, timePins, lookup);
            }
            List<Node> stopNodes = stops.stream().map(Stop::node).toList();
            List<Integer> order = DayOrderer.order(frame.start(), frame.end(), stopNodes,
                    (from, to) -> lookup.known(from, to).minutes());
            return schedule(frame, stops, timePins, lookup, order);
        }

        // 정해진 순서(stops의 번호)로 그 순서의 구간 준비 -> 시간표
        private static DayScheduler.Result schedule(Frame frame, List<Stop> stops, List<Stop> timePins,
                                                    TravelLookup lookup, List<Integer> order) {
            List<Stop> ordered = order.stream().map(stops::get).toList();
            List<Node> route = new ArrayList<>();
            if (frame.start() != null) {
                route.add(frame.start());
            }
            ordered.forEach(stop -> route.add(stop.node()));
            if (frame.end() != null) {
                route.add(frame.end());
            }
            lookup.prepareRoute(List.copyOf(route));
            return DayScheduler.schedule(frame, ordered, timePins, lookup);
        }

        // AI에게 보낼 그날 정보 (AIT-01-02 허용 목록의 재료)
        private DayRequest request() {
            return new DayRequest(frame.dayNo(), frame.dayOfWeek(), frame.start(), frame.end(), frame.windowStart(),
                    frame.windowEnd(), frame.deadline(), stops.stream().map(DayWork::requestStop).toList(),
                    timePins.stream().map(DayWork::requestStop).toList());
        }

        private static RequestStop requestStop(Stop stop) {
            return new RequestStop(stop.candidateId(), stop.node(), stop.stayMinutes(), stop.required(),
                    stop.fixedStart(), stop.hours());
        }

        // 그날 장소들의 중심까지 직선거리 (장소가 없으면 맨 나중)
        private double distanceTo(Node node) {
            List<Stop> placed = result.placedStops();
            if (placed.isEmpty()) {
                return Double.MAX_VALUE;
            }
            double lat = placed.stream().mapToDouble(stop -> stop.node().lat()).average().orElse(0d);
            double lng = placed.stream().mapToDouble(stop -> stop.node().lng()).average().orElse(0d);
            return TravelEstimator.meters(new Node("CENTER", "center", lat, lng), node);
        }
    }
}
