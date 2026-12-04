package com.planmate.ai.service;

import com.planmate.ai.dto.AiConditionRequest;
import com.planmate.ai.dto.AiPlanResponse;
import com.planmate.ai.dto.AiProgressResponse.Step;
import com.planmate.ai.service.AiPlan.Condition;
import com.planmate.ai.service.AiPlan.Day;
import com.planmate.ai.service.AiPlan.Node;
import com.planmate.ai.service.AiPlan.Pin;
import com.planmate.ai.service.AiPlan.PinnedVisit;
import com.planmate.ai.service.AiPlan.Place;
import com.planmate.ai.service.AiPlan.PlannedDay;
import com.planmate.ai.service.AiPlan.PlannedVisit;
import com.planmate.ai.service.AiPlan.Result;
import com.planmate.ai.service.AiPlan.Warning;
import com.planmate.ai.service.AiPlan.WarningType;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.place.service.PlaceDetailService;
import com.planmate.route.service.RouteService;
import com.planmate.schedule.dto.CandidateResponse;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.dto.TimetableResponse.VisitItem;
import com.planmate.schedule.entity.Visit;
import com.planmate.schedule.service.CandidateService;
import com.planmate.schedule.service.ScheduleService;
import com.planmate.trip.dto.TripDetailResponse;
import com.planmate.trip.service.TripService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * 공동 후보로 일정 짜기 (AIT-02-01·02-02). 하루 순서·추천 이유는 AI(AiOrderService, AIT-01-02 허용 목록)에 묻고,
 * 총 이동시간은 서버가 다시 계산해 서버 기준 순서와 비교한다.
 * AI 키(AI_API_KEY)가 설정되지 않은 컴퓨터에서는 AI를 부르지 않고 서버 기준 순서로 만든다(추천 이유 없음, 확정 필요).
 * 1분 간격·중복 요청 방지·실패 원인 구분은 AiRequestService(AIT-07-01)가 이 서비스를 감싸서 한다.
 *
 * 흐름
 * 1) 권한: 활성 여행의 소유자·편집 참여자 (조회 참여자 -> "편집 권한이 없어요.")
 * 2) 조건 검사 (AiConditionService)
 * 3) 최신 여행 상태 읽기 (B): 여행 날짜·도시, 공동 후보 전체(필수 표시 포함), 지금 일정(고정 포함)
 *    - 공동 후보가 없으면 "추천할 후보 장소를 먼저 추가해 주세요."
 *    - 읽기·데이터 구성 중 예상하지 못한 오류 -> "추천 준비 중 문제가 생겼어요. 다시 시도해 주세요." (AIT-01-02)
 * 4) 계산 (AiPlanner): 날짜 배분(직선거리) -> 그날 실제 이동시간 표(RouteTravelLookup, RTE-02) -> 순서(AI) -> 시간표·제약 검사
 *    - AI 실패는 추천 실패: 시간 초과·호출 한도 초과·그 밖(AiOrderService). 기존 일정은 그대로
 * 5) 추천안 + 생성 기준 상태(지금 일정의 방문 항목 ID·버전)를 돌려준다. 저장하지 않는다
 * 생성 중 단계(AIT-07-01): 1)~3) 후보 장소 확인 -> 4) 시작 이동시간 확인 -> 날마다 이동시간 표를 준비한 뒤(AI에게 묻기 전) 시간표 만들기
 *
 * 계산 재료 만들기
 * - 날짜 고정·시간 고정 방문은 그 날짜·시간 그대로(고정 일정). 그 후보는 다시 배치하지 않는다
 * - 고정되지 않은 방문이 있는 후보는 그 방문 항목을 다시 쓴다(체류시간 유지). 같은 후보의 방문이 여럿이면 앞의 하나만 쓰고
 *   나머지는 추천안에 넣지 않는다(확정 필요). 고정 방문이 있는 후보의 고정되지 않은 방문도 넣지 않는다.
 *   이렇게 빠지는 방문 수를 추천안에 담아 미리보기에서 알린다(적용하면 일정에서 삭제됨)
 * - 일정에 없는 후보는 새로 넣는다. 체류시간 = 권장 체류시간(PLC-02-01). 해외(구글) 후보는 카테고리를 저장하지 않아
 *   기본값 60분(확정 필요)
 * - 좌표가 없는 후보(위치 미확인)는 배분에서 빼고 '일정에 넣지 못한 장소'
 * - 영업시간은 아직 읽지 않는다: 모든 장소가 '영업시간 미확인' 경고(확인 필요) 대상이다(확정 필요, 장소 상세 영업시간 연결 후속)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiRecommendService {

    /** 추천 요청 하나에서 실제 이동시간 조회를 기다리는 시간 합계. 넘으면 남은 구간은 '이동시간 미확인'(확정 필요) */
    static final Duration ROUTE_LOOKUP_BUDGET = Duration.ofSeconds(30);

    private static final Pattern HH_MM = Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");

    private final TripAccessChecker tripAccessChecker;
    private final TripService tripService;
    private final CandidateService candidateService;
    private final ScheduleService scheduleService;
    private final PlaceDetailService placeDetailService;
    private final RouteService routeService;
    private final AiConditionService aiConditionService;
    private final AiOrderService aiOrderService;

    /**
     * 공동 후보로 일정 짜기. 외부 경로 응답을 기다리는 동안 DB 연결을 잡지 않도록 트랜잭션 없이 돈다
     * (B 조회는 각 서비스의 읽기 트랜잭션으로 한다).
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AiPlanResponse recommend(Long tripId, Long memberId, AiConditionRequest request) {
        return recommend(tripId, memberId, request, step -> {
        });
    }

    /** 위와 같고, 단계가 바뀔 때마다 progress에 알린다(TRAVEL -> SCHEDULE). 처음 단계(CANDIDATES)는 부르는 쪽이 정한다 */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AiPlanResponse recommend(Long tripId, Long memberId, AiConditionRequest request, Consumer<Step> progress) {
        tripAccessChecker.requireEditor(tripId, memberId);
        TripDetailResponse trip = tripService.getDetail(tripId, memberId);
        Condition condition = aiConditionService.toCondition(request, trip.city().mapProvider(), trip.days().size());
        Input input = readInput(tripId, memberId, trip);

        progress.accept(Step.TRAVEL);
        RouteTravelLookup lookup = new RouteTravelLookup(routeService, request.travelMode(), trip.city().timezone(),
                input.alwaysKeys(condition), ROUTE_LOOKUP_BUDGET);
        AiPlan.OrderAdvisor advisor = aiOrderService.isEnabled()
                ? aiOrderService.advisor(context(trip, condition, request, input)) : null;
        Result result = AiPlanner.plan(condition, input.days(), input.places(), input.pins(), lookup,
                () -> progress.accept(Step.SCHEDULE), advisor);
        return toResponse(result, request, input);
    }

    // AI에게 보낼 이번 추천의 재료 (AIT-01-02 허용 목록: 도시 이름, 도착·출발·숙소 장소 이름, 후보 이름·카테고리)
    private static AiOrderService.Context context(TripDetailResponse trip, Condition condition,
                                                  AiConditionRequest request, Input input) {
        Map<String, String> endpointNames = new HashMap<>();
        for (AiConditionRequest.PlaceInput place : new AiConditionRequest.PlaceInput[]{
                request.arrivalPlace(), request.departurePlace(), request.lodgingPlace()}) {
            if (place != null && place.provider() != null && place.placeId() != null && place.placeName() != null) {
                endpointNames.put(place.provider().name() + ":" + place.placeId().strip(), place.placeName());
            }
        }
        return new AiOrderService.Context(trip.city().nameKo(), condition.mode(), condition.density(),
                condition.activityStart(), condition.activityEnd(), condition.arrival(), condition.departure(),
                Map.copyOf(endpointNames), candidateId -> {
                    CandidateResponse candidate = input.candidates().get(candidateId);
                    if (candidate == null) {
                        return new AiOrderService.Label(null, null);
                    }
                    return new AiOrderService.Label(candidate.placeName(),
                            candidate.category() == null ? null : candidate.category().name());
                });
    }

    // 3) 최신 여행 상태 읽기 + 계산 재료 만들기
    private Input readInput(Long tripId, Long memberId, TripDetailResponse trip) {
        try {
            List<CandidateResponse> candidates = candidateService.getCandidates(tripId, memberId);
            if (candidates.isEmpty()) {
                throw new BusinessException(ErrorCode.AI_NO_CANDIDATES);
            }
            TimetableResponse timetable = scheduleService.readStored(tripId);
            return buildInput(trip, candidates, timetable);
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("AI 추천 데이터 구성 실패: tripId={}", tripId, e);
            throw new BusinessException(ErrorCode.AI_PREPARE_FAILED);
        }
    }

    private Input buildInput(TripDetailResponse trip, List<CandidateResponse> candidates, TimetableResponse timetable) {
        List<Day> days = new ArrayList<>();
        Map<Integer, LocalDate> dates = new HashMap<>();
        trip.days().stream()
                .sorted(Comparator.comparing(TripDetailResponse.Day::dayNo))
                .forEach(day -> {
                    days.add(new Day(day.dayNo(), day.dayDate().getDayOfWeek()));
                    dates.put(day.dayNo(), day.dayDate());
                });

        // 후보 추가 순서(후보 ID 오름차순)로 본다. 같은 입력이면 같은 결과
        List<CandidateResponse> sorted = candidates.stream()
                .sorted(Comparator.comparing(CandidateResponse::candidateId))
                .toList();
        Map<Long, CandidateResponse> byId = new HashMap<>();
        sorted.forEach(candidate -> byId.put(candidate.candidateId(), candidate));

        // 지금 일정: 고정 방문과, 후보별 다시 쓸 방문(고정되지 않은 첫 방문)
        List<PinnedVisit> pins = new ArrayList<>();
        Set<Long> pinnedCandidates = new HashSet<>();
        Map<Long, VisitItem> reusable = new HashMap<>();
        List<AiPlanResponse.BaseVisit> baseline = new ArrayList<>();
        List<Long> unlocated = new ArrayList<>();
        int repeatRemoved = 0; // 같은 장소를 여러 번 넣은 방문 중 추천안에서 빠지는 수
        for (TimetableResponse.Day day : timetable.days()) {
            for (VisitItem visit : day.visits()) {
                baseline.add(new AiPlanResponse.BaseVisit(visit.visitId(), visit.version()));
                CandidateResponse candidate = byId.get(visit.candidateId());
                Pin pin = pinOf(visit.pinType());
                if (pin == Pin.NONE) {
                    if (candidate != null && reusable.putIfAbsent(candidate.candidateId(), visit) != null) {
                        repeatRemoved++; // 같은 후보의 앞 방문을 이미 다시 씀
                    }
                    continue;
                }
                Node node = candidate == null ? null : nodeOf(candidate);
                if (node == null) {
                    // 후보에서 사라졌거나 위치를 모르는 고정 방문은 계산할 수 없다 -> 데이터 구성 실패
                    throw new IllegalStateException("고정 방문의 장소 위치를 알 수 없음: visitId=" + visit.visitId());
                }
                int stay = stayOf(visit, candidate);
                pins.add(new PinnedVisit(visit.visitId(), candidate.candidateId(), day.dayNo(), pin,
                        startOf(visit.startTime()), stay, node, null));
                pinnedCandidates.add(candidate.candidateId());
            }
        }

        for (Long candidateId : pinnedCandidates) {
            if (reusable.containsKey(candidateId)) {
                repeatRemoved++; // 고정 방문이 있는 후보의 고정되지 않은 방문
            }
        }

        List<Place> places = new ArrayList<>();
        for (CandidateResponse candidate : sorted) {
            if (pinnedCandidates.contains(candidate.candidateId())) {
                continue;
            }
            Node node = nodeOf(candidate);
            if (node == null) {
                unlocated.add(candidate.candidateId()); // 위치 미확인: 배분에서 뺌
                continue;
            }
            VisitItem visit = reusable.get(candidate.candidateId());
            int stay = visit == null ? placeDetailService.getDefaultStayMinutes(candidate.category())
                    : stayOf(visit, candidate);
            places.add(new Place(candidate.candidateId(), node, candidate.required(), stay,
                    visit == null ? null : visit.visitId(), null));
        }
        return new Input(List.copyOf(days), dates, byId, List.copyOf(places), List.copyOf(pins),
                List.copyOf(unlocated), List.copyOf(baseline), repeatRemoved);
    }

    // 5) 추천안 만들기
    private AiPlanResponse toResponse(Result result, AiConditionRequest request, Input input) {
        Map<Long, Pin> pinByVisit = new HashMap<>();
        input.pins().forEach(pin -> pinByVisit.put(pin.visitId(), pin.pin()));

        List<AiPlanResponse.Day> days = new ArrayList<>();
        for (PlannedDay day : result.days()) {
            List<AiPlanResponse.PlannedVisit> visits = new ArrayList<>();
            for (PlannedVisit visit : day.visits()) {
                visits.add(new AiPlanResponse.PlannedVisit(visit.visitId(), timeOf(visit.start()), visit.stayMinutes(),
                        Visit.PinType.valueOf(visit.pin().name()), visit.travelMinutes(), visit.travelConfirmed(),
                        place(input.candidates().get(visit.candidateId()))));
            }
            days.add(new AiPlanResponse.Day(day.dayNo(), input.dates().get(day.dayNo()), List.copyOf(visits),
                    result.reasons().get(day.dayNo())));
        }

        // 일정에 넣지 못한 장소 = 계산에서 못 넣은 장소 + 위치 미확인 장소. 위치 미확인 필수 장소도 '필수 누락'
        List<Warning> warnings = new ArrayList<>(result.warnings());
        int requiredMissing = result.requiredMissing();
        Set<Long> unplacedIds = new LinkedHashSet<>(result.unplacedCandidateIds());
        for (Long candidateId : input.unlocated()) {
            if (unplacedIds.add(candidateId) && input.candidates().get(candidateId).required()) {
                requiredMissing++;
                warnings.add(new Warning(WarningType.REQUIRED_UNPLACED, null, candidateId, null));
            }
        }
        List<AiPlanResponse.Place> unplaced = unplacedIds.stream()
                .map(candidateId -> place(input.candidates().get(candidateId)))
                .toList();
        List<AiPlanResponse.Warning> responseWarnings = warnings.stream()
                .map(warning -> new AiPlanResponse.Warning(AiPlanResponse.WarningType.valueOf(warning.type().name()),
                        warning.dayNo(), warning.candidateId(), warning.visitId()))
                .toList();
        return new AiPlanResponse(
                AiPlanResponse.Status.valueOf(AiPlanner.status(warnings).name()),
                request.travelMode(),
                List.copyOf(days),
                unplaced,
                responseWarnings,
                requiredMissing,
                new AiPlanResponse.TravelTotal(result.defaultOrderMinutes(), result.recommendedOrderMinutes(),
                        result.serverOrderMinutes()),
                input.baseline(),
                input.repeatRemoved());
    }

    private static AiPlanResponse.Place place(CandidateResponse candidate) {
        return new AiPlanResponse.Place(candidate.candidateId(), candidate.provider(), candidate.placeId(),
                candidate.placeName(), candidate.address(), candidate.lat(), candidate.lng(), candidate.category(),
                candidate.required());
    }

    // 위치가 확인된 후보만 계산에 쓴다(장소 ID·좌표 있음)
    private static Node nodeOf(CandidateResponse candidate) {
        if (candidate.provider() == null || candidate.placeId() == null || candidate.placeId().isBlank()
                || !AiConditionService.validLocation(candidate.lat(), candidate.lng())) {
            return null;
        }
        return new Node(candidate.provider().name(), candidate.placeId().strip(),
                candidate.lat().doubleValue(), candidate.lng().doubleValue());
    }

    private static Pin pinOf(Visit.PinType pinType) {
        return pinType == null ? Pin.NONE : Pin.valueOf(pinType.name());
    }

    // 기존 방문은 기존 체류시간 유지(AIT-02-02). 값이 비어 있으면 권장 체류시간
    private int stayOf(VisitItem visit, CandidateResponse candidate) {
        if (visit.stayMinutes() == null) {
            return placeDetailService.getDefaultStayMinutes(candidate == null ? null : candidate.category());
        }
        return visit.stayMinutes();
    }

    // 저장된 방문시간 "HH:mm" -> 자정부터 센 분 (고정 시각은 그대로 써야 하므로 5분 단위가 아니어도 받는다)
    private static int startOf(String startTime) {
        if (startTime == null || !HH_MM.matcher(startTime).matches()) {
            throw new IllegalStateException("방문시간 형식이 맞지 않음: " + startTime);
        }
        return Integer.parseInt(startTime.substring(0, 2)) * 60 + Integer.parseInt(startTime.substring(3, 5));
    }

    private static String timeOf(int minutes) {
        return String.format("%02d:%02d", minutes / 60, minutes % 60);
    }

    /** 계산 재료와 추천안에 다시 쓸 값 */
    private record Input(List<Day> days, Map<Integer, LocalDate> dates, Map<Long, CandidateResponse> candidates,
                         List<Place> places, List<PinnedVisit> pins, List<Long> unlocated,
                         List<AiPlanResponse.BaseVisit> baseline, int repeatRemoved) {

        // 항상 실제 조회할 장소: 필수 방문 장소, 도착·출발·숙소 장소
        Set<String> alwaysKeys(Condition condition) {
            Set<String> keys = new HashSet<>();
            places.stream().filter(Place::required).forEach(place -> keys.add(place.node().key()));
            for (Node node : new Node[]{condition.arrival(), condition.departure(), condition.lodging()}) {
                if (node != null) {
                    keys.add(node.key());
                }
            }
            return keys;
        }
    }
}
