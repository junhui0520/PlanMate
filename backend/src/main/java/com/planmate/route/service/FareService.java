package com.planmate.route.service;

import com.planmate.budget.dto.RouteFareItemRequest;
import com.planmate.budget.entity.BudgetItem.CalcType;
import com.planmate.budget.service.BudgetService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.route.dto.FarePreviewResponse;
import com.planmate.route.dto.FarePreviewResponse.ChangedLink;
import com.planmate.route.dto.FarePreviewResponse.DayTotal;
import com.planmate.route.dto.FarePreviewResponse.FareKind;
import com.planmate.route.dto.FarePreviewResponse.Reflected;
import com.planmate.route.dto.FarePreviewResponse.SegmentFare;
import com.planmate.route.dto.FareReflectRequest;
import com.planmate.route.dto.FareReflectResponse;
import com.planmate.route.dto.RouteSegmentResponse;
import com.planmate.route.entity.FareExpenseLink;
import com.planmate.route.entity.FareExpenseLink.Unit;
import com.planmate.route.entity.RouteSegment.FareBasis;
import com.planmate.route.entity.RouteSegment.Source;
import com.planmate.route.entity.RouteSegment.TravelMode;
import com.planmate.route.repository.FareExpenseLinkRepository;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.service.ScheduleService;
import com.planmate.trip.repository.TripRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * RTE-03-02 교통비 경비 반영 (FARE_EXPENSE_LINK 주인). 약속: contracts/route.yaml
 * 교통비 요약 [경비에 반영] -> 반영 미리보기(preview) -> [반영](reflect) -> D의 경비 항목 생성·금액 변경(BUD-02-02).
 *
 * 규칙 (기능정의서 v35 RTE-03-02·BUD-02-02, 기준값)
 * - 사용자가 확인한 금액만 반영한다. 미리보기는 아무것도 저장하지 않는다(경비 총액 그대로).
 * - 금액은 화면에서 받지 않고 서버가 지금 시간표의 구간 요금으로 다시 계산한다(B ScheduleService.read).
 *   해외 여행은 그 일차 구간만 구글에서 그때 받는다(저장 불가, 12/01). 그래서 이 서비스는 트랜잭션 밖에서 읽고,
 *   저장만 트랜잭션 안에서 한다(구글 응답을 기다리는 동안 DB를 잡지 않음).
 * - 반영 단위: 일차별 합계(DAY, 통화마다 경비 1개) / 구간별(SEGMENT, 구간마다 경비 1개). 같은 일차를 두 방식으로 반영하지 않는다.
 * - 계산 방식: 대중교통(PER_PERSON) = 1인 금액 -> 경비 '1인당'(인원 곱하기는 D), 통행료(PER_VEHICLE) = 전체 금액 -> '전체 금액'.
 * - 미확인 구간(이동시간·요금 미확인)은 반영하지 않는다(0원으로 넣지 않음). 도보는 실제 무료라 반영할 금액이 없다.
 * - 같은 일차·구간이 이미 반영돼 있으면 새 경비를 만들지 않는다. updateReflected면 D가 금액만 바꾸고, 아니면 건너뛴다.
 *   같은 구간 = 여행 + 출발 방문 + 도착 방문(12/07 조장님). 방문이 지워져 칸이 빈 연결은 이 검사에서 빠진다.
 * - 일정이 바뀌어 반영한 구간이 없어져도 경비는 지우지 않고 미리보기에 "연결 구간이 바뀌었어요"(changedLinks).
 * - 같은 여행 반영은 여행 행을 잠가 하나씩 처리한다(두 번 눌러도 같은 교통비가 두 번 더해지지 않음).
 * - 권한: 미리보기는 여행 참여자, 반영은 소유자·편집 참여자("편집 권한이 없어요."). D도 저장 직전에 다시 확인한다.
 *
 * 경비 항목 이름(12/07 D와 정함): 일차별 "1일차 교통비", 구간별 "1일차 교통비 하카타역→텐진역".
 * - 장소 이름은 국내(카카오)면 시간표의 이름, 해외(구글)면 화면이 보낸 이름(구글 이름은 서버에 저장하지 않음, V05)
 * - 경비 이름은 50자까지라 넘으면 장소 이름을 줄인다("…"). 이름을 모르면 시간표 순서 번호 "1일차 교통비 2→3"
 */
@Slf4j
@Service
public class FareService {

    /** 구간별로 한 번에 반영할 수 있는 구간 수 (하루 방문 25개 -> 구간 24개) */
    static final int MAX_SEGMENTS = 24;
    /** 경비 항목 이름 최대 글자 수 (BUDGET_ITEM.NAME 50자, BUD-01-02) */
    static final int MAX_ITEM_NAME = 50;
    /** 줄인 장소 이름 끝 표시 */
    static final String ELLIPSIS = "…";

    private final ScheduleService scheduleService;
    private final BudgetService budgetService;
    private final FareExpenseLinkRepository fareExpenseLinkRepository;
    private final TripRepository tripRepository;
    private final TripAccessChecker tripAccessChecker;
    private final TransactionTemplate transactionTemplate;

    public FareService(ScheduleService scheduleService, BudgetService budgetService,
                       FareExpenseLinkRepository fareExpenseLinkRepository, TripRepository tripRepository,
                       TripAccessChecker tripAccessChecker, PlatformTransactionManager transactionManager) {
        this.scheduleService = scheduleService;
        this.budgetService = budgetService;
        this.fareExpenseLinkRepository = fareExpenseLinkRepository;
        this.tripRepository = tripRepository;
        this.tripAccessChecker = tripAccessChecker;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    // ===== 미리보기 =====

    /** RTE-03-02 반영 미리보기 (여행 참여자). 저장하지 않는다 */
    public FarePreviewResponse preview(Long tripId, Long memberId, Integer dayNo) {
        tripAccessChecker.requireParticipant(tripId, memberId);
        DayFares fares = DayFares.of(readDay(tripId, dayNo));
        List<FareExpenseLink> links = fareExpenseLinkRepository.findByTripIdOrderByLinkIdAsc(tripId);

        List<DayTotal> totals = new ArrayList<>();
        for (Group group : fares.groups().values()) {
            Reflected reflected = findDayLink(links, dayNo, group.currency()).map(FareService::reflected).orElse(null);
            totals.add(new DayTotal(group.currency(), group.amount(), group.singleBasis(), reflected));
        }
        List<SegmentFare> segments = new ArrayList<>();
        for (Fare fare : fares.all()) {
            Reflected reflected = fare.kind() == FareKind.FARE
                    ? findSegmentLink(links, fare.fromVisitId(), fare.toVisitId()).map(FareService::reflected).orElse(null)
                    : null;
            segments.add(new SegmentFare(fare.fromVisitId(), fare.toVisitId(), fare.kind(), fare.amount(),
                    fare.currency(), fare.basis(), reflected));
        }
        List<ChangedLink> changed = links.stream()
                .filter(link -> link.getLinkUnit() == Unit.SEGMENT && Objects.equals(link.getDayNo(), dayNo))
                .filter(link -> !fares.hasSegment(link.getFromVisitId(), link.getToVisitId()))
                .map(link -> new ChangedLink(link.getItemId(), link.getAmount(), link.currencyCode()))
                .toList();

        boolean dayAvailable = !totals.isEmpty() && !fares.mixedBasis() && !hasSegmentLinks(links, dayNo, fares);
        boolean segmentAvailable = fares.hasFare() && !hasDayLinks(links, dayNo);
        return new FarePreviewResponse(dayNo, dayAvailable, segmentAvailable, totals, segments,
                fares.unknownCount(), changed);
    }

    // ===== 반영 =====

    /**
     * RTE-03-02 [반영] (소유자·편집 참여자). 지금 교통비로 D 경비를 만들거나(새 일차·구간) 금액을 바꾼다(이미 반영, updateReflected).
     * 하나라도 실패하면 전부 되돌린다(경비·연결 모두).
     */
    public FareReflectResponse reflect(Long tripId, Long memberId, FareReflectRequest request) {
        tripAccessChecker.requireEditor(tripId, memberId);
        if (request == null || request.dayNo() == null || request.unit() == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        int dayNo = request.dayNo();
        boolean update = Boolean.TRUE.equals(request.updateReflected());
        DayFares fares = DayFares.of(readDay(tripId, dayNo));
        List<Target> targets = request.unit() == Unit.DAY
                ? dayTargets(fares, dayNo)
                : segmentTargets(fares, dayNo, request.segments());
        if (targets.isEmpty()) {
            throw new BusinessException(ErrorCode.FARE_NOTHING_TO_REFLECT);
        }
        try {
            return transactionTemplate.execute(status -> write(tripId, memberId, dayNo, request.unit(), fares,
                    targets, update));
        } catch (BusinessException e) {
            throw e; // D 규칙 위반(권한·200개·1억·통화 등)은 그 문구 그대로
        } catch (RuntimeException e) {
            log.warn("교통비 반영 실패: tripId={}, dayNo={}, unit={}", tripId, dayNo, request.unit(), e);
            throw new BusinessException(ErrorCode.FARE_REFLECT_FAILED);
        }
    }

    // 일차별 합계: 통화마다 경비 1개. 같은 통화 안에서 1인 금액과 전체 금액이 섞이면 한 경비로 묶을 수 없다
    private static List<Target> dayTargets(DayFares fares, int dayNo) {
        if (fares.mixedBasis()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        List<Target> targets = new ArrayList<>();
        for (Group group : fares.groups().values()) {
            targets.add(new Target(null, null, dayNo + "일차 교통비", group.amount(), group.currency(),
                    group.singleBasis(), group.source(), group.fetchedAt()));
        }
        return targets;
    }

    // 구간별: 고른 구간 중 지금 요금이 확인된 구간만(미확인·도보·그사이 없어진 구간은 뺌). 같은 구간을 두 번 고르면 한 번만
    private static List<Target> segmentTargets(DayFares fares, int dayNo, List<FareReflectRequest.SegmentKey> keys) {
        if (keys == null || keys.isEmpty() || keys.size() > MAX_SEGMENTS
                || keys.stream().anyMatch(key -> key == null || key.fromVisitId() == null || key.toVisitId() == null)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        // 같은 구간은 방문 ID로만 본다(이름이 달라도 같은 구간). 두 번 오면 처음 것
        Map<String, FareReflectRequest.SegmentKey> picked = new LinkedHashMap<>();
        keys.forEach(key -> picked.putIfAbsent(key.fromVisitId() + "-" + key.toVisitId(), key));
        List<Target> targets = new ArrayList<>();
        List<Fare> all = fares.all();
        for (int i = 0; i < all.size(); i++) {
            Fare fare = all.get(i);
            FareReflectRequest.SegmentKey key = picked.get(fare.fromVisitId() + "-" + fare.toVisitId());
            if (fare.kind() != FareKind.FARE || key == null) {
                continue;
            }
            String fromName = firstName(fares.placeName(fare.fromVisitId()), key.fromName());
            String toName = firstName(fares.placeName(fare.toVisitId()), key.toName());
            String name = segmentItemName(dayNo, i, fromName, toName);
            targets.add(new Target(fare.fromVisitId(), fare.toVisitId(), name, fare.amount(), fare.currency(),
                    fare.basis(), fare.source(), fare.fetchedAt()));
        }
        return targets;
    }

    // 트랜잭션 안: 여행 행을 잠그고 반영 기록을 다시 읽은 뒤 만들거나 바꾼다
    private FareReflectResponse write(Long tripId, Long memberId, int dayNo, Unit unit, DayFares fares,
                                      List<Target> targets, boolean update) {
        tripRepository.findByIdForUpdate(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        List<FareExpenseLink> links = fareExpenseLinkRepository.findByTripIdOrderByLinkIdAsc(tripId);
        // 같은 일차를 두 방식으로 반영하지 않음 (미리보기 뒤 다른 참여자가 반영했을 수 있어 다시 본다)
        if (unit == Unit.DAY ? hasSegmentLinks(links, dayNo, fares) : hasDayLinks(links, dayNo)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        LocalDateTime now = DateTimeUtil.now();
        int created = 0;
        int updated = 0;
        int skipped = 0;
        for (Target target : targets) {
            Optional<FareExpenseLink> existing = unit == Unit.DAY
                    ? findDayLink(links, dayNo, target.currency())
                    : findSegmentLink(links, target.fromVisitId(), target.toVisitId());
            if (existing.isPresent()) {
                if (!update) {
                    skipped++;
                    continue;
                }
                FareExpenseLink link = existing.get();
                budgetService.changeRouteFareAmount(tripId, link.getItemId(), memberId, target.amount(),
                        target.source(), target.fetchedAt(), target.basis());
                link.reflectAgain(dayNo, target.amount(), now);
                updated++;
                continue;
            }
            Long itemId = budgetService.createRouteFareItem(new RouteFareItemRequest(tripId, memberId, target.name(),
                    target.amount(), target.currency(), calcTypeOf(target.basis()), target.source(),
                    target.fetchedAt(), target.basis()));
            FareExpenseLink link = unit == Unit.DAY
                    ? FareExpenseLink.forDay(tripId, dayNo, itemId, target.amount(), target.currency(), now)
                    : FareExpenseLink.forSegment(tripId, dayNo, target.fromVisitId(), target.toVisitId(), itemId,
                            target.amount(), target.currency(), now);
            fareExpenseLinkRepository.save(link);
            created++;
        }
        return new FareReflectResponse(created, updated, skipped);
    }

    // ===== 읽기·도움 =====

    // 지금 시간표의 그 일차 (해외면 그 일차 구간만 구글에서 받음). 없는 일차면 RESOURCE_NOT_ACCESSIBLE
    private TimetableResponse.Day readDay(Long tripId, Integer dayNo) {
        if (dayNo == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return scheduleService.read(tripId, dayNo).days().stream()
                .filter(day -> dayNo.equals(day.dayNo()))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
    }

    /**
     * 구간별 경비 이름: "1일차 교통비 하카타역→텐진역". 50자를 넘으면 두 장소 이름을 반씩 나눠 줄인다("…").
     * 장소 이름을 하나라도 모르면 시간표 순서 번호 "1일차 교통비 2→3" (index = 구간 순서, 0부터)
     */
    static String segmentItemName(int dayNo, int index, String fromName, String toName) {
        String prefix = dayNo + "일차 교통비 ";
        if (fromName == null || toName == null) {
            return prefix + (index + 1) + "→" + (index + 2);
        }
        int room = MAX_ITEM_NAME - length(prefix) - length("→"); // 두 이름에 쓸 수 있는 글자 수
        int fromLength = length(fromName);
        int toLength = length(toName);
        if (fromLength + toLength > room) {
            int half = room / 2;
            int fromRoom = toLength < half ? room - toLength : Math.max(half, room - toLength);
            fromName = shorten(fromName, Math.min(fromRoom, fromLength));
            toName = shorten(toName, room - length(fromName));
        }
        return prefix + fromName + "→" + toName;
    }

    // 화면이 보낸 이름 정리: 앞뒤 공백·제어문자를 빼고, 비었으면 null
    static String cleanName(String name) {
        if (name == null) {
            return null;
        }
        String cleaned = name.replaceAll("\\p{Cntrl}", "").strip();
        return cleaned.isEmpty() ? null : cleaned;
    }

    // 서버가 아는 이름(국내) 먼저, 없으면 화면이 보낸 이름(해외)
    private static String firstName(String serverName, String clientName) {
        String server = cleanName(serverName);
        return server != null ? server : cleanName(clientName);
    }

    // 글자 수 (한글·이모지도 한 글자)
    private static int length(String text) {
        return text.codePointCount(0, text.length());
    }

    // max 글자 안으로 줄임. 줄이면 끝에 "…"(이것도 한 글자)
    private static String shorten(String text, int max) {
        if (length(text) <= max) {
            return text;
        }
        if (max <= 1) {
            return ELLIPSIS;
        }
        return text.substring(0, text.offsetByCodePoints(0, max - 1)) + ELLIPSIS;
    }

    // 대중교통 운임 = 1인 금액 -> 경비 '1인당' / 통행료 = 차량 전체 금액 -> '전체 금액' (R07)
    static CalcType calcTypeOf(FareBasis basis) {
        return basis == FareBasis.PER_PERSON ? CalcType.PER_PERSON : CalcType.TOTAL;
    }

    private static Optional<FareExpenseLink> findDayLink(List<FareExpenseLink> links, Integer dayNo, String currency) {
        return links.stream()
                .filter(link -> link.getLinkUnit() == Unit.DAY && Objects.equals(link.getDayNo(), dayNo)
                        && Objects.equals(link.currencyCode(), currency))
                .findFirst();
    }

    // 같은 구간 = 여행 + 출발 방문 + 도착 방문. 칸이 빈 연결(방문이 지워짐)은 어느 구간과도 같지 않다
    private static Optional<FareExpenseLink> findSegmentLink(List<FareExpenseLink> links, Long fromVisitId,
                                                             Long toVisitId) {
        if (fromVisitId == null || toVisitId == null) {
            return Optional.empty();
        }
        return links.stream()
                .filter(link -> link.getLinkUnit() == Unit.SEGMENT
                        && fromVisitId.equals(link.getFromVisitId()) && toVisitId.equals(link.getToVisitId()))
                .findFirst();
    }

    private static boolean hasDayLinks(List<FareExpenseLink> links, Integer dayNo) {
        return links.stream().anyMatch(link -> link.getLinkUnit() == Unit.DAY && Objects.equals(link.getDayNo(), dayNo));
    }

    // 그 일차를 구간별로 반영했는지: 반영할 때의 일차가 같거나, 출발 방문이 지금 그 일차에 있음(방문을 다른 날로 옮긴 경우)
    private static boolean hasSegmentLinks(List<FareExpenseLink> links, Integer dayNo, DayFares fares) {
        return links.stream().anyMatch(link -> link.getLinkUnit() == Unit.SEGMENT
                && (Objects.equals(link.getDayNo(), dayNo) || fares.hasVisit(link.getFromVisitId())));
    }

    private static Reflected reflected(FareExpenseLink link) {
        return new Reflected(link.getItemId(), link.getAmount(), link.currencyCode());
    }

    /** 반영할 것 하나 (일차별이면 방문 ID가 비어 있음) */
    record Target(Long fromVisitId, Long toVisitId, String name, BigDecimal amount, String currency, FareBasis basis,
                  Source source, LocalDateTime fetchedAt) {
    }

    /** 구간 하나의 요금 */
    record Fare(Long fromVisitId, Long toVisitId, FareKind kind, BigDecimal amount, String currency, FareBasis basis,
                Source source, LocalDateTime fetchedAt) {

        /**
         * 구간 응답 -> 요금 종류 (RTE-03-01 화면 규칙과 같음).
         * 이동시간 확인 + 도보 = 무료 / 이동시간 확인 + 금액·통화·요금 기준이 있음 = 확인된 요금 / 그 밖 = 미확인
         */
        static Fare of(RouteSegmentResponse segment) {
            boolean confirmed = segment.status() == RouteSegmentResponse.Status.CONFIRMED;
            if (confirmed && segment.travelMode() == TravelMode.WALK) {
                return new Fare(segment.fromVisitId(), segment.toVisitId(), FareKind.FREE, null, null, null, null, null);
            }
            String currency = segment.fareCurrency() == null ? null : segment.fareCurrency().strip();
            if (confirmed && segment.fareAmount() != null && segment.fareAmount().signum() >= 0
                    && currency != null && !currency.isEmpty() && segment.fareBasis() != null) {
                return new Fare(segment.fromVisitId(), segment.toVisitId(), FareKind.FARE, segment.fareAmount(),
                        currency, segment.fareBasis(), segment.source(), segment.fetchedAt());
            }
            return new Fare(segment.fromVisitId(), segment.toVisitId(), FareKind.UNKNOWN, null, null, null, null, null);
        }
    }

    /** 일차 합계 한 통화 (요금 기준이 섞였는지, 가장 최근 조회 시각, 처음 나온 출처) */
    record Group(String currency, BigDecimal amount, Set<FareBasis> bases, Source source, LocalDateTime fetchedAt) {

        Group add(Fare fare) {
            Set<FareBasis> nextBases = new HashSet<>(bases);
            nextBases.add(fare.basis());
            LocalDateTime latest = fetchedAt == null || (fare.fetchedAt() != null && fare.fetchedAt().isAfter(fetchedAt))
                    ? fare.fetchedAt() : fetchedAt;
            return new Group(currency, amount.add(fare.amount()), nextBases, source != null ? source : fare.source(),
                    latest);
        }

        /** 요금 기준이 하나면 그것, 섞였으면 null */
        FareBasis singleBasis() {
            return bases.size() == 1 ? bases.iterator().next() : null;
        }
    }

    /** 한 일차의 구간 요금 정리 (visitNames = 방문 ID -> 서버가 아는 장소 이름, 구글 장소는 없음) */
    record DayFares(List<Fare> all, Map<String, Group> groups, Set<Long> visitIds, Map<Long, String> visitNames) {

        static DayFares of(TimetableResponse.Day day) {
            List<Fare> all = new ArrayList<>();
            Map<String, Group> groups = new LinkedHashMap<>(); // 통화 -> 합계 (처음 나온 차례)
            List<RouteSegmentResponse> segments = day.segments() == null ? List.of() : day.segments();
            for (RouteSegmentResponse segment : segments) {
                Fare fare = Fare.of(segment);
                all.add(fare);
                if (fare.kind() == FareKind.FARE) {
                    groups.merge(fare.currency(),
                            new Group(fare.currency(), fare.amount(), Set.of(fare.basis()), fare.source(),
                                    fare.fetchedAt()),
                            (before, ignored) -> before.add(fare));
                }
            }
            Set<Long> visitIds = new HashSet<>();
            Map<Long, String> visitNames = new HashMap<>();
            if (day.visits() != null) {
                day.visits().forEach(visit -> {
                    visitIds.add(visit.visitId());
                    if (visit.place() != null && visit.place().placeName() != null) {
                        visitNames.put(visit.visitId(), visit.place().placeName());
                    }
                });
            }
            return new DayFares(List.copyOf(all), groups, visitIds, visitNames);
        }

        String placeName(Long visitId) {
            return visitNames.get(visitId);
        }

        boolean hasFare() {
            return !groups.isEmpty();
        }

        boolean mixedBasis() {
            return groups.values().stream().anyMatch(group -> group.bases().size() > 1);
        }

        int unknownCount() {
            return (int) all.stream().filter(fare -> fare.kind() == FareKind.UNKNOWN).count();
        }

        boolean hasVisit(Long visitId) {
            return visitId != null && visitIds.contains(visitId);
        }

        boolean hasSegment(Long fromVisitId, Long toVisitId) {
            return fromVisitId != null && toVisitId != null && all.stream()
                    .anyMatch(fare -> fromVisitId.equals(fare.fromVisitId()) && toVisitId.equals(fare.toVisitId()));
        }
    }
}
