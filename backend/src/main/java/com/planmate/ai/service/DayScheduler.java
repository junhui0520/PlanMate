package com.planmate.ai.service;

import com.planmate.ai.service.AiPlan.Node;
import com.planmate.ai.service.AiPlan.Pin;
import com.planmate.ai.service.AiPlan.PlannedVisit;
import com.planmate.ai.service.AiPlan.Range;
import com.planmate.ai.service.AiPlan.Travel;
import com.planmate.ai.service.AiPlan.TravelLookup;
import com.planmate.ai.service.AiPlan.Warning;
import com.planmate.ai.service.AiPlan.WarningType;
import com.planmate.ai.service.AiPlan.WeeklyHours;

import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 하루 시간표 만들기 (AIT-02-02). 정해진 순서대로 시작 시각부터 차례로 넣는다.
 * - 방문시간 = 앞 장소 종료 + 이동시간, 5분 단위 올림. 체류시간은 넘겨받은 값 그대로(기존 방문은 기존 값, 새 장소는 권장 체류시간)
 * - 시간 고정 일정은 그 시각 그대로 두고, 그 사이 남은 시간에만 넣는다(다음 고정 일정까지 이동할 시간도 남긴다)
 * - 영업시간이 있으면 방문시간~종료시각이 영업시간 안이어야 한다(문 열기 전이면 여는 시각까지 기다림). 모르면 넣고 경고
 * - 하루 가용 시간·24:00를 넘거나 그날 영업하지 않으면 넣지 않고 넘친 장소로 돌려준다(다른 날로 옮겨 보는 것은 AiPlanner)
 * - 날짜 고정 일정은 다른 날로 옮길 수 없어서, 넘치면 맨 뒤에 넣고 '고정 충돌'로 표시한다
 * - 이동시간은 실제 조회 값(TravelLookup.actual). 확인하지 못한 구간은 추정값으로 시간을 계산하고 '이동시간 미확인'으로 표시한다
 */
final class DayScheduler {

    private DayScheduler() {
    }

    /** 그날 장소 하나 (공동 후보 또는 고정된 기존 방문). fixedStart는 시간 고정일 때만 */
    record Stop(long candidateId, Long visitId, Node node, Pin pin, int stayMinutes, Integer fixedStart,
                boolean required, WeeklyHours hours) {
    }

    /**
     * 그날 틀. start·end = 출발·도착 장소(없으면 null). windowStart·windowEnd = 하루 가용 시간.
     * deadline: 마지막 날 출발 장소까지 이동한 뒤 지켜야 하는 시각(출발 시각 - 출발 여유), 아니면 null
     */
    record Frame(int dayNo, DayOfWeek dayOfWeek, Node start, Node end, int windowStart, int windowEnd, Integer deadline) {
    }

    /** 결과: 넣은 방문(시각 순서), 넣지 못한 장소(날짜 고정은 들어가지 않음), 경고 */
    record Result(List<PlannedVisit> visits, List<Stop> placedStops, List<Stop> overflow, List<Warning> warnings) {
    }

    static Result schedule(Frame frame, List<Stop> ordered, List<Stop> timePins, TravelLookup lookup) {
        List<Stop> pins = new ArrayList<>(timePins);
        pins.sort(Comparator.comparingInt(Stop::fixedStart));
        List<PlannedVisit> visits = new ArrayList<>();
        List<Stop> placed = new ArrayList<>();
        List<Stop> overflow = new ArrayList<>();
        List<Stop> forced = new ArrayList<>(); // 들어가지 않은 날짜 고정 일정
        List<Warning> warnings = new ArrayList<>();
        Cursor cursor = new Cursor(frame.start(), frame.windowStart());
        int nextPin = 0;

        checkPins(frame, pins, warnings);

        for (Stop stop : ordered) {
            while (true) {
                Stop pin = nextPin < pins.size() ? pins.get(nextPin) : null;
                Travel travel = travel(cursor.prev, stop.node(), lookup);
                int start = openingStart(stop, frame.dayOfWeek(), AiPlan.ceil5(cursor.time + travel.minutes()));
                int end = start < 0 ? -1 : start + stop.stayMinutes();
                if (pin != null) {
                    // 이 장소를 넣고 다음 고정 일정까지 갈 수 없으면 고정 일정을 먼저 넣고 다시 본다
                    boolean fitsBeforePin = start >= 0
                            && end + travel(stop.node(), pin.node(), lookup).minutes() <= pin.fixedStart();
                    if (!fitsBeforePin) {
                        placePin(pin, cursor, lookup, visits, placed, warnings, frame);
                        nextPin++;
                        continue;
                    }
                }
                if (start < 0 || !fitsDay(frame, stop, end, lookup)) {
                    if (stop.pin() == Pin.DATE) {
                        forced.add(stop);
                    } else {
                        overflow.add(stop);
                    }
                } else {
                    visits.add(visit(stop, start, travel, cursor.prev));
                    placed.add(stop);
                    warnHours(frame, stop, warnings);
                    cursor.move(stop.node(), end);
                }
                break;
            }
        }
        for (; nextPin < pins.size(); nextPin++) {
            placePin(pins.get(nextPin), cursor, lookup, visits, placed, warnings, frame);
        }
        // 날짜 고정 일정은 빼지 않는다: 맨 뒤에 넣고 '고정 충돌'
        for (Stop stop : forced) {
            Travel travel = travel(cursor.prev, stop.node(), lookup);
            int start = AiPlan.ceil5(cursor.time + travel.minutes());
            visits.add(visit(stop, start, travel, cursor.prev));
            placed.add(stop);
            warnings.add(new Warning(WarningType.PIN_CONFLICT, frame.dayNo(), stop.candidateId(), stop.visitId()));
            cursor.move(stop.node(), start + stop.stayMinutes());
        }
        // 마지막 날: 마지막 장소에서 출발 장소까지 가서 출발 여유를 남길 수 있어야 한다.
        // 일반 장소는 넣을 때 이미 확인했으므로, 여기서 늦는 것은 고정 일정 때문이다 -> '고정 충돌'
        if (frame.deadline() != null && !placed.isEmpty()) {
            Stop last = placed.getLast();
            int arrive = cursor.time + (frame.end() == null ? 0 : travel(cursor.prev, frame.end(), lookup).minutes());
            if (arrive > frame.deadline() && last.pin() != Pin.NONE) {
                addOnce(warnings, new Warning(WarningType.PIN_CONFLICT, frame.dayNo(), last.candidateId(), last.visitId()));
            }
        }
        // 확인하지 못한 이동시간: 방문 사이 + 그날 출발 장소에서 첫 방문까지 + (마지막 날) 출발 장소까지
        for (PlannedVisit visit : visits) {
            if (visit.travelMinutes() != null && !visit.travelConfirmed()) {
                warnings.add(new Warning(WarningType.TRAVEL_UNCONFIRMED, frame.dayNo(), visit.candidateId(), visit.visitId()));
            }
        }
        if (frame.deadline() != null && frame.end() != null && !placed.isEmpty()
                && !travel(cursor.prev, frame.end(), lookup).confirmed()) {
            Stop last = placed.getLast();
            warnings.add(new Warning(WarningType.TRAVEL_UNCONFIRMED, frame.dayNo(), last.candidateId(), last.visitId()));
        }
        return new Result(List.copyOf(visits), List.copyOf(placed), List.copyOf(overflow), List.copyOf(warnings));
    }

    // 시간 고정 일정 넣기. 앞 장소에서 제시간에 갈 수 없거나 가용 시간 밖이면 '고정 충돌'(시각은 바꾸지 않음)
    private static void placePin(Stop pin, Cursor cursor, TravelLookup lookup, List<PlannedVisit> visits, List<Stop> placed,
                                 List<Warning> warnings, Frame frame) {
        Travel travel = travel(cursor.prev, pin.node(), lookup);
        if (cursor.time + travel.minutes() > pin.fixedStart()) {
            addOnce(warnings, new Warning(WarningType.PIN_CONFLICT, frame.dayNo(), pin.candidateId(), pin.visitId()));
        }
        visits.add(visit(pin, pin.fixedStart(), travel, cursor.prev));
        placed.add(pin);
        warnHours(frame, pin, warnings);
        cursor.move(pin.node(), Math.max(cursor.time, pin.fixedStart() + pin.stayMinutes()));
    }

    // 시간 고정 일정끼리 겹치거나, 가용 시간·24:00 밖이거나, 마지막 날 출발에 늦으면 '고정 충돌'
    private static void checkPins(Frame frame, List<Stop> pins, List<Warning> warnings) {
        int previousEnd = -1;
        for (Stop pin : pins) {
            int start = pin.fixedStart();
            int end = start + pin.stayMinutes();
            boolean conflict = start < previousEnd || start < frame.windowStart() || end > frame.windowEnd()
                    || end > AiPlan.END_OF_DAY;
            if (conflict) {
                addOnce(warnings, new Warning(WarningType.PIN_CONFLICT, frame.dayNo(), pin.candidateId(), pin.visitId()));
            }
            previousEnd = Math.max(previousEnd, end);
        }
    }

    // 하루 가용 시간·24:00 안인지. 마지막 날이면 이 장소에서 출발 장소까지 가서 출발 여유를 남길 수 있는지도 본다
    private static boolean fitsDay(Frame frame, Stop stop, int end, TravelLookup lookup) {
        if (end > frame.windowEnd() || end > AiPlan.END_OF_DAY) {
            return false;
        }
        if (frame.deadline() != null && frame.end() != null) {
            return end + travel(stop.node(), frame.end(), lookup).minutes() <= frame.deadline();
        }
        return frame.deadline() == null || end <= frame.deadline();
    }

    /**
     * 영업시간에 맞춘 방문 시작 시각. 문 열기 전이면 여는 시각까지 기다린다(5분 단위 올림).
     * 영업시간을 모르면 그대로, 그날 안에 머물 수 있는 영업 구간이 없으면 -1
     */
    static int openingStart(Stop stop, DayOfWeek day, int earliest) {
        WeeklyHours hours = stop.hours();
        if (hours == null || hours.allDay()) {
            return earliest;
        }
        List<Range> ranges = new ArrayList<>(hours.on(day));
        ranges.sort(Comparator.comparingInt(Range::open));
        for (Range range : ranges) {
            int start = AiPlan.ceil5(Math.max(earliest, range.open()));
            int close = Math.min(range.close(), AiPlan.END_OF_DAY);
            if (start + stop.stayMinutes() <= close) {
                return start;
            }
        }
        return -1;
    }

    private static void warnHours(Frame frame, Stop stop, List<Warning> warnings) {
        if (stop.hours() == null) {
            warnings.add(new Warning(WarningType.OPENING_HOURS_UNKNOWN, frame.dayNo(), stop.candidateId(), stop.visitId()));
        }
    }

    // 앞 장소가 없으면(그날 첫 방문, 출발 장소 없음) 이동시간 없음
    private static Travel travel(Node from, Node to, TravelLookup lookup) {
        if (from == null || from.key().equals(to.key())) {
            return new Travel(0, true);
        }
        return lookup.actual(from, to);
    }

    private static PlannedVisit visit(Stop stop, int start, Travel travel, Node prev) {
        return new PlannedVisit(stop.visitId(), stop.candidateId(), start, stop.stayMinutes(), stop.pin(),
                prev == null ? null : travel.minutes(), prev == null || travel.confirmed());
    }

    private static void addOnce(List<Warning> warnings, Warning warning) {
        if (!warnings.contains(warning)) {
            warnings.add(warning);
        }
    }

    // 지금 위치와 시각
    private static final class Cursor {
        private Node prev;
        private int time;

        private Cursor(Node prev, int time) {
            this.prev = prev;
            this.time = time;
        }

        private void move(Node node, int time) {
            this.prev = node;
            this.time = time;
        }
    }
}
