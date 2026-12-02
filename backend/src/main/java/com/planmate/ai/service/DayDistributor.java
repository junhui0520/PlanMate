package com.planmate.ai.service;

import com.planmate.ai.service.AiPlan.Density;
import com.planmate.ai.service.AiPlan.Node;
import com.planmate.ai.service.AiPlan.Pin;
import com.planmate.ai.service.AiPlan.PinnedVisit;
import com.planmate.ai.service.AiPlan.Place;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 날짜 배분 (AIT-02-01 3, 서버). 직선거리로 가까운 장소끼리 묶어 일차별로 나눈다. 외부 호출 없음.
 * - 필수 방문 장소를 먼저 나누고 나머지를 나눈다
 * - 하루에 넣는 수는 일정 밀도 기준(고정 일정 포함), 하루 가용 시간 안에 들어갈 만큼(직선거리 추정 이동시간 + 체류시간)
 * - 날마다 기준점: 그날 고정 일정, 첫날 도착 장소, 마지막 날 출발 장소(숙소는 모든 날에 같아 기준점으로 쓰지 않음).
 *   기준점이 없는 날은 다른 기준점에서 가장 먼 장소로 시작한다
 * - 그 뒤로는 "아직 안 나눈 장소 x 자리가 남은 날" 중 날의 중심(기준점·이미 넣은 장소의 평균 위치)과 가장 가까운 쌍부터 넣는다
 * - 어느 날에도 들어가지 않는 장소는 '일정에 넣지 못한 장소'
 * 결과는 같은 입력이면 항상 같다(같은 거리면 후보 추가 순서·앞 날짜 순).
 */
final class DayDistributor {

    private DayDistributor() {
    }

    /** 일차 번호 -> 그날 나눈 장소(넣은 순서), 어느 날에도 못 넣은 장소 */
    record Assignment(Map<Integer, List<Place>> byDay, List<Place> unassigned) {
    }

    /**
     * @param frames  날짜별 틀(하루 가용 시간·출발·도착 장소)
     * @param arrival 첫날 도착 장소(없으면 null) - 첫날 기준점
     * @param departure 마지막 날 출발 장소(없으면 null) - 마지막 날 기준점
     */
    static Assignment distribute(List<DayScheduler.Frame> frames, Density density, AiPlan.Mode mode,
                                 Node arrival, Node departure, List<Place> places, List<PinnedVisit> pins) {
        Map<Integer, DayBin> bins = new LinkedHashMap<>();
        int lastDay = frames.isEmpty() ? 0 : frames.getLast().dayNo();
        for (DayScheduler.Frame frame : frames) {
            List<Node> extra = new ArrayList<>();
            if (frame.dayNo() == 1 && arrival != null) {
                extra.add(arrival);
            }
            if (frame.dayNo() == lastDay && departure != null) {
                extra.add(departure);
            }
            bins.put(frame.dayNo(), new DayBin(frame, density, pins, mode, extra));
        }
        // 필수 먼저, 같은 그룹 안에서는 후보 추가 순서(후보 ID 오름차순)
        List<Place> remaining = new ArrayList<>(places);
        remaining.sort(Comparator.comparing((Place place) -> !place.required()).thenComparingLong(Place::candidateId));

        seedEmptyDays(bins, remaining);

        List<Place> unassigned = new ArrayList<>();
        for (boolean required : new boolean[]{true, false}) {
            List<Place> group = new ArrayList<>(remaining.stream().filter(place -> place.required() == required).toList());
            assignGroup(bins, group); // 넣은 장소는 group에서 빠진다
            unassigned.addAll(group);
        }

        Map<Integer, List<Place>> byDay = new LinkedHashMap<>();
        bins.forEach((dayNo, bin) -> byDay.put(dayNo, List.copyOf(bin.assigned)));
        return new Assignment(byDay, List.copyOf(unassigned));
    }

    // 기준점이 없는 날: 이미 있는 기준점(다른 날 포함)에서 가장 먼 장소 하나로 시작 (기준점이 하나도 없으면 전체 중심에서 가장 먼 장소)
    private static void seedEmptyDays(Map<Integer, DayBin> bins, List<Place> remaining) {
        for (DayBin bin : bins.values()) {
            if (!bin.points().isEmpty() || remaining.isEmpty()) {
                continue;
            }
            List<Node> existing = new ArrayList<>();
            bins.values().forEach(other -> existing.addAll(other.points()));
            if (existing.isEmpty()) {
                existing.add(center(remaining.stream().map(Place::node).toList()));
            }
            Place farthest = null;
            double farthestDistance = -1d;
            for (Place place : remaining) {
                if (!bin.fits(place)) {
                    continue;
                }
                double nearest = existing.stream().mapToDouble(point -> TravelEstimator.meters(point, place.node())).min()
                        .orElse(0d);
                if (nearest > farthestDistance) {
                    farthest = place;
                    farthestDistance = nearest;
                }
            }
            if (farthest != null) {
                bin.add(farthest);
                remaining.remove(farthest);
            }
        }
    }

    // 그룹 안에서 (장소, 날) 쌍 중 날의 중심에 가장 가까운 것부터 넣는다. 넣은 장소는 group에서 지운다
    private static void assignGroup(Map<Integer, DayBin> bins, List<Place> group) {
        Set<String> infeasible = new HashSet<>(); // 이미 넣어 봤는데 안 들어간 쌍 (그날이 더 차기만 하므로 다시 볼 필요 없음)
        while (!group.isEmpty()) {
            Place bestPlace = null;
            DayBin bestBin = null;
            double bestDistance = Double.MAX_VALUE;
            for (Place place : group) {
                for (DayBin bin : bins.values()) {
                    if (bin.full() || infeasible.contains(place.candidateId() + "@" + bin.frame.dayNo())) {
                        continue;
                    }
                    double distance = bin.distanceTo(place.node());
                    if (distance < bestDistance) {
                        bestPlace = place;
                        bestBin = bin;
                        bestDistance = distance;
                    }
                }
            }
            if (bestPlace == null) {
                return; // 남은 장소는 어느 날에도 들어가지 않는다
            }
            if (bestBin.fits(bestPlace)) {
                bestBin.add(bestPlace);
                group.remove(bestPlace);
            } else {
                infeasible.add(bestPlace.candidateId() + "@" + bestBin.frame.dayNo());
            }
        }
    }

    private static Node center(List<Node> nodes) {
        double lat = nodes.stream().mapToDouble(Node::lat).average().orElse(0d);
        double lng = nodes.stream().mapToDouble(Node::lng).average().orElse(0d);
        return new Node("CENTER", "center", lat, lng);
    }

    // 하루 칸: 기준점, 넣은 장소, 자리·시간 확인
    private static final class DayBin {
        private final DayScheduler.Frame frame;
        private final AiPlan.Mode mode;
        private final List<Node> anchors = new ArrayList<>();
        private final List<Place> assigned = new ArrayList<>();
        private final List<Node> dateStops = new ArrayList<>(); // 날짜 고정 일정 위치
        private final int dateStays; // 날짜 고정 일정 체류시간 합
        private final int maxPlaces; // 고정 일정을 빼고 더 넣을 수 있는 수
        private final int available; // 하루 가용 시간 - 시간 고정 일정 체류시간

        private DayBin(DayScheduler.Frame frame, Density density, List<PinnedVisit> pins, AiPlan.Mode mode,
                       List<Node> extraAnchors) {
            this.frame = frame;
            this.mode = mode;
            int pinCount = 0;
            int timeStays = 0;
            int dates = 0;
            for (PinnedVisit pin : pins) {
                if (pin.dayNo() != frame.dayNo()) {
                    continue;
                }
                pinCount++;
                anchors.add(pin.node());
                if (pin.pin() == Pin.TIME) {
                    timeStays += pin.stayMinutes();
                } else {
                    dateStops.add(pin.node());
                    dates += pin.stayMinutes();
                }
            }
            this.dateStays = dates;
            anchors.addAll(extraAnchors); // 첫날 도착 장소·마지막 날 출발 장소
            this.maxPlaces = Math.max(0, density.maxPerDay() - pinCount);
            int end = frame.deadline() == null ? frame.windowEnd() : Math.min(frame.windowEnd(), frame.deadline());
            this.available = Math.max(0, end - frame.windowStart() - timeStays);
        }

        private List<Node> points() {
            List<Node> points = new ArrayList<>(anchors);
            assigned.forEach(place -> points.add(place.node()));
            return points;
        }

        private boolean full() {
            return assigned.size() >= maxPlaces;
        }

        private double distanceTo(Node node) {
            List<Node> points = points();
            if (points.isEmpty()) {
                return Double.MAX_VALUE / 2; // 아직 아무것도 없는 날은 맨 나중에
            }
            return TravelEstimator.meters(center(points), node);
        }

        // 이 장소를 더 넣어도 자리와 시간(직선거리 추정)이 남는지
        private boolean fits(Place place) {
            if (full()) {
                return false;
            }
            List<Node> stops = new ArrayList<>(dateStops);
            assigned.forEach(existing -> stops.add(existing.node()));
            stops.add(place.node());
            int stays = dateStays + place.stayMinutes();
            for (Place existing : assigned) {
                stays += existing.stayMinutes();
            }
            List<Integer> order = DayOrderer.order(frame.start(), frame.end(), stops,
                    (from, to) -> TravelEstimator.minutes(mode, from, to));
            int travel = DayOrderer.pathCost(frame.start(), frame.deadline() == null ? null : frame.end(), stops, order,
                    (from, to) -> TravelEstimator.minutes(mode, from, to));
            return stays + travel <= available;
        }

        private void add(Place place) {
            assigned.add(place);
        }
    }
}
