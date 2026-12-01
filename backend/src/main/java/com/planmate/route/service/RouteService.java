package com.planmate.route.service;

import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.place.client.ProviderCall;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.place.entity.ApiCallLog;
import com.planmate.place.entity.ApiCallLog.CallType;
import com.planmate.place.repository.ApiCallLogRepository;
import com.planmate.route.client.RouteApiClient;
import com.planmate.route.client.RouteApiClient.RouteResult;
import com.planmate.route.dto.RouteSegmentResponse;
import com.planmate.route.dto.RouteSegmentResponse.LatLng;
import com.planmate.route.dto.RouteSegmentResponse.Status;
import com.planmate.route.entity.RouteSegment;
import com.planmate.route.entity.RouteSegment.Provider;
import com.planmate.route.entity.RouteSegment.TravelMode;
import com.planmate.route.repository.RouteSegmentRepository;
import com.planmate.trip.entity.Trip;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/**
 * 구간 경로·이동시간 조회·보관 (RTE-02-01). 다른 파트가 부르는 메서드: requestSegments / getSegments / refresh.
 *
 * 흐름
 * 1) B가 일정 저장에 성공하면 새로 생긴 구간 목록을 requestSegments로 넘긴다(SCH-06-01).
 * 2) 커밋이 끝난 뒤 캐시를 본다. 유효한 결과가 있으면 끝.
 * 3) 없으면 서버가 따로(비동기로) 외부 경로 API를 부르고, 결과를 ROUTE_SEGMENT에 저장한다.
 * 4) 조회가 끝나면(성공·미확인 모두) SyncService로 ROUTE_SEGMENT를 보낸다(contracts/collab.yaml).
 *    대상 = 그 구간의 출발 VISIT_ID, savedBy 없음(시스템 작업이라 저장한 사람에게도 보냄).
 *
 * 규칙 (RTE-02-01)
 * - 캐시 기준: 제공자 + 출발 장소 + 도착 장소 + 이동수단(해외 대중교통은 + 출발 시간대 1시간 단위), 24시간.
 * - 직선 700m 이하 구간은 도보(WALK)로 조회.
 * - 같은 구간을 동시에 요청하면 외부 호출은 한 번만(서버 메모리, 서버 1대 기준).
 * - 한 번 저장으로 구간이 많아도(예: AI 적용) 외부 동시 호출은 5개까지.
 * - 실패 구간은 '미확인'. 이동시간 0분으로 저장하지 않는다.
 * - 순서·출발 시각이 바뀌면 B가 넘기는 구간(장소 쌍·출발 시간대) 자체가 바뀌므로, 이전 결과가 새 구간의 값으로 보이지 않는다.
 * - 개인 출발 정보(RTE-04)는 이 조회에 쓰지 않는다.
 *
 * 다시 받기가 끝없이 돌지 않게 (12/01, B #80 연결 뒤)
 * - 화면은 ROUTE_SEGMENT를 받으면 시간표를 다시 받고, 시간표 조회는 requestSegments를 다시 부른다.
 * - 그래서 (1) 키가 없는 제공자(지금은 구글)는 조회 중으로 두지 않고 바로 '미확인'(알림 없음),
 *   (2) 조회에 실패한 구간은 [다시 조회] 전까지 자동으로 다시 부르지 않는다(실패 기억 FAILURE_HOLD, 서버 메모리),
 *   (3) 조회 중인 구간에 같은 여행·같은 방문으로 여러 번 붙어도 끝났을 때 알림은 한 번.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RouteService implements DisposableBean {

    /** RTE-02-01 캐시 유효 기간 */
    public static final Duration CACHE_TTL = Duration.ofHours(24);
    /**
     * 조회 실패를 기억하는 기간. 이 동안은 시간표를 열어도 자동으로 다시 부르지 않는다([다시 조회]는 바로 다시 부름).
     * 정의서에 없는 값이라 캐시 기간과 같게 둔다(확정 필요).
     */
    public static final Duration FAILURE_HOLD = CACHE_TTL;
    /** RTE-02-01 외부 동시 호출 최대 수 */
    public static final int MAX_CONCURRENT_CALLS = 5;
    /** RTE-02-01 직선 이 거리 이하면 도보 경로로 조회 */
    public static final long WALK_MAX_METERS = 700L;

    private static final double EARTH_RADIUS_METERS = 6_371_000d;

    private final RouteSegmentRepository routeSegmentRepository;
    private final RouteApiClient routeApiClient;
    private final ApiCallLogRepository apiCallLogRepository;
    private final SyncService syncService;
    private final TripAccessChecker tripAccessChecker;
    private final JsonMapper jsonMapper;

    // 외부 동시 호출 5개 제한
    private final Semaphore callPermits = new Semaphore(MAX_CONCURRENT_CALLS);
    // 경로 조회는 저장 응답을 기다리게 하지 않고 따로 돈다. 대부분 외부 응답을 기다리는 일이라 가상 스레드를 쓴다
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    // 지금 조회 중인 구간. 같은 구간 동시 요청을 한 번으로 묶고, '경로 확인 중' 판단에도 쓴다
    private final Map<SegmentKey, Running> inFlight = new ConcurrentHashMap<>();
    // 조회에 실패한 구간 -> 실패 시각. 자동 재요청을 막는다(저장하지 않는 실패라 캐시에 없음)
    private final Map<SegmentKey, LocalDateTime> failedAt = new ConcurrentHashMap<>();

    // ===== 다른 파트가 부르는 것 =====

    /**
     * B: 일정 저장 성공 후 새로 생긴 구간 조회 요청 (SCH-06-01 -> RTE-02-01).
     * 일정 저장 트랜잭션 안에서 불러도 된다. 실제 확인·조회는 커밋이 끝난 뒤에 하고(저장 실패하면 조회 안 함),
     * 이 메서드는 외부 응답을 기다리지 않고 바로 돌아온다.
     *
     * @param tripMode 여행 기본 이동수단 (TRIP.TRAVEL_MODE)
     * @param segments 새로 생긴 구간만 (같은 날 앞 방문 -> 다음 방문)
     */
    public void requestSegments(Long tripId, Trip.TravelMode tripMode, List<SegmentRequest> segments) {
        if (tripId == null || tripMode == null || segments == null || segments.isEmpty()) {
            return;
        }
        List<SegmentRequest> copied = List.copyOf(segments);
        afterCommit(() -> copied.forEach(segment -> start(tripId, tripMode, segment, false)));
    }

    /**
     * B 시간표(SCH-01-01)·이동시간 부족 경고(SCH-04-01), 지도(PLC-03-03), D 공개 화면이 쓰는 구간 목록.
     * 외부를 부르지 않고 저장된 결과와 '조회 중' 여부만 본다. 넘긴 순서 그대로 돌려준다.
     * 참여 권한 확인은 부르는 쪽이 이미 한 것으로 본다(D 공개 화면은 로그인 없이도 부름). 공개 화면은 forPublic()으로 요금을 뺀다.
     */
    @Transactional(readOnly = true)
    public List<RouteSegmentResponse> getSegments(Trip.TravelMode tripMode, List<SegmentRequest> segments) {
        if (segments == null || segments.isEmpty()) {
            return List.of();
        }
        LocalDateTime now = DateTimeUtil.now();
        List<RouteSegmentResponse> result = new ArrayList<>(segments.size());
        for (SegmentRequest segment : segments) {
            SegmentKey key = keyOf(tripMode, segment);
            if (key == null) {
                result.add(unknown(segment, null));
            } else if (inFlight.containsKey(key)) {
                result.add(checking(segment, key));
            } else {
                Optional<RouteSegment> cached = findValid(key, now);
                result.add(cached.map(found -> toResponse(segment, found)).orElseGet(() -> unknown(segment, key)));
            }
        }
        return List.copyOf(result);
    }

    /**
     * [다시 조회] 버튼 (RTE-02-01). 소유자·편집 참여자만. 저장된 결과가 있어도, 실패를 기억하고 있어도 외부를 다시 부른다.
     * 바로 '경로 확인 중'을 돌려주고, 조회가 끝나면 ROUTE_SEGMENT로 알린다.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public RouteSegmentResponse refresh(Long tripId, Long memberId, Trip.TravelMode tripMode, SegmentRequest segment) {
        tripAccessChecker.requireEditor(tripId, memberId);
        SegmentKey key = keyOf(tripMode, segment);
        if (key == null) {
            return unknown(segment, null);
        }
        start(tripId, tripMode, segment, true);
        return inFlight.containsKey(key) ? checking(segment, key) : getSegments(tripMode, List.of(segment)).getFirst();
    }

    /**
     * 만료된 구간 정리 (RTE-02-01). 24시간이 지난 결과를 남겨 두지 않는다(구글 경로 결과 보관 기간 대비).
     * 정해진 시간 작업(RouteSegmentCleanupScheduler)이 부른다. 지운 행 수를 돌려준다.
     */
    @Transactional
    public int deleteExpiredSegments(LocalDateTime now) {
        return routeSegmentRepository.deleteExpiredBefore(now);
    }

    // ===== 조회 시작·외부 호출 =====

    // 커밋 뒤(또는 [다시 조회]) 구간 하나 처리. force = 캐시·실패 기억을 무시하고 다시 조회
    private void start(Long tripId, Trip.TravelMode tripMode, SegmentRequest segment, boolean force) {
        SegmentKey key = keyOf(tripMode, segment);
        if (key == null) {
            // 장소 ID·좌표가 없거나 제공자가 맞지 않으면 조회할 수 없다 -> 미확인 그대로
            return;
        }
        if (!routeApiClient.isConfigured(key.provider(), key.travelMode())) {
            // 키가 없는 제공자(지금은 구글)는 부르지 않는다. 조회 중으로 두지 않아 바로 '미확인'이고 알림도 없다
            return;
        }
        LocalDateTime now = DateTimeUtil.now();
        if (force) {
            failedAt.remove(key);
        } else if (findValid(key, now).isPresent() || recentlyFailed(key, now)) {
            return; // 유효한 캐시가 있거나 방금 실패한 구간이면 외부를 부르지 않는다
        }
        // 같은 구간이 이미 조회 중이면 그 작업에 붙는다(외부 호출 한 번)
        Running mine = new Running();
        Running running = inFlight.putIfAbsent(key, mine);
        if (running == null) {
            executor.execute(() -> {
                boolean fetched = false;
                try {
                    fetched = fetchAndStore(key, segment);
                } catch (RuntimeException e) {
                    // 백그라운드 작업이라 화면에 돌려줄 곳이 없다. 구간은 '미확인'으로 남고 [다시 조회]할 수 있다
                    log.warn("구간 경로 조회 실패: provider={}, mode={}", key.provider(), key.travelMode(), e);
                } finally {
                    // 알림(다시 받기)보다 먼저 실패 기억·조회 중 해제를 끝낸다
                    if (fetched) {
                        failedAt.remove(key);
                    } else {
                        failedAt.put(key, DateTimeUtil.now());
                    }
                    inFlight.remove(key, mine);
                    mine.done.complete(null);
                }
            });
            running = mine;
        }
        // 같은 여행·같은 출발 방문은 한 번만 알림을 건다(조회 중 시간표를 여러 번 다시 받아도 알림 한 번)
        Watcher watcher = new Watcher(tripId, segment.fromVisitId());
        if (running.watchers.add(watcher)) {
            running.done.whenComplete((ignored, error) -> publish(watcher.tripId(), watcher.fromVisitId()));
        }
    }

    // 실패 기억 기간 안인지. 지난 기억은 이때 지운다
    private boolean recentlyFailed(SegmentKey key, LocalDateTime now) {
        LocalDateTime failed = failedAt.get(key);
        if (failed == null) {
            return false;
        }
        if (failed.plus(FAILURE_HOLD).isAfter(now)) {
            return true;
        }
        failedAt.remove(key, failed);
        return false;
    }

    // 외부 호출 1번 + 결과 저장. 저장까지 했으면 true(경로 없음도 저장), 실패·한도 초과·키 없음이면 false
    private boolean fetchAndStore(SegmentKey key, SegmentRequest segment) {
        if (!routeApiClient.isConfigured(key.provider(), key.travelMode())) {
            return false;
        }
        LocalDateTime calledAt = DateTimeUtil.now();
        long startNanos = System.nanoTime();
        ProviderCall<RouteResult> call;
        try {
            callPermits.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        try {
            call = routeApiClient.findRoute(key.provider(), key.travelMode(),
                    segment.from().lat(), segment.from().lng(), segment.to().lat(), segment.to().lng(),
                    segment.departAt());
        } finally {
            callPermits.release();
        }
        long responseMs = (System.nanoTime() - startNanos) / 1_000_000L;

        if (!call.succeeded()) {
            // 조회 실패·한도 초과: 저장하지 않는다([다시 조회] 때 다시 부름)
            recordCall(callLogProvider(key), ApiCallLog.Result.FAIL, responseMs, calledAt);
            return false;
        }
        RouteResult found = call.body();
        recordCall(sourceOrDefault(found, key), found.durationMin() == null ? ApiCallLog.Result.EMPTY : ApiCallLog.Result.OK,
                responseMs, calledAt);
        store(key, found, DateTimeUtil.now());
        return true;
    }

    // 같은 캐시 기준 행이 있으면 덮어쓰고, 없으면 새로 넣는다 (만료된 행도 덮어씀)
    private void store(SegmentKey key, RouteResult found, LocalDateTime fetchedAt) {
        RouteSegment.Result values = new RouteSegment.Result(
                positiveOrNull(found.durationMin()), found.distanceM(), toPathJson(found.path()),
                found.transitSummary(), found.fareAmount(), found.fareCurrency(), found.fareBasis(),
                found.source(), found.departTimeApplied());
        LocalDateTime expiresAt = fetchedAt.plus(CACHE_TTL);
        Optional<RouteSegment> existing = find(key);
        try {
            if (existing.isPresent()) {
                RouteSegment segment = existing.get();
                segment.apply(values, fetchedAt, expiresAt);
                routeSegmentRepository.save(segment);
            } else {
                routeSegmentRepository.save(RouteSegment.create(key.provider(), key.fromPlaceId(), key.toPlaceId(),
                        key.travelMode(), key.departHour(), values, fetchedAt, expiresAt));
            }
        } catch (DataIntegrityViolationException e) {
            // 같은 구간을 다른 요청이 먼저 넣은 경우(UQ_ROUTE_SEGMENT_01). 그 값을 쓰면 되므로 이번 값은 버린다
            log.info("구간 경로 저장 겹침: provider={}, mode={}", key.provider(), key.travelMode());
        }
    }

    // 조회가 끝난 구간을 그 여행 화면에 알린다. 저장한 사람 없음(null) = 모두에게 (contracts/collab.yaml ROUTE_SEGMENT)
    private void publish(Long tripId, Long fromVisitId) {
        if (tripId == null || fromVisitId == null) {
            return;
        }
        try {
            syncService.publishTripChange(tripId, ChangeType.ROUTE_SEGMENT, List.of(fromVisitId), null);
        } catch (RuntimeException e) {
            log.warn("구간 경로 전파 실패: tripId={}", tripId, e);
        }
    }

    // ===== 캐시 기준 =====

    /**
     * 구간 하나의 캐시 기준 (RTE-02-01). 조회할 수 없는 구간이면 null.
     * - 출발·도착 둘 다 장소 ID·좌표가 있어야 한다(ADDRESS·위치 미확인 장소는 일정에 없음).
     * - 출발·도착 제공자가 같아야 한다(한 여행 안에서 섞지 않음).
     * - 직선 700m 이하면 WALK, 아니면 여행 기본 이동수단.
     * - 해외(구글) 대중교통만 출발 시간대(앞 일정 종료 시각의 시, 0~23)를 기준에 넣는다.
     */
    static SegmentKey keyOf(Trip.TravelMode tripMode, SegmentRequest segment) {
        if (tripMode == null || segment == null || segment.from() == null || segment.to() == null) {
            return null;
        }
        SegmentPlace from = segment.from();
        SegmentPlace to = segment.to();
        Provider provider = routeProvider(from.provider());
        if (provider == null || provider != routeProvider(to.provider())
                || isBlank(from.placeId()) || isBlank(to.placeId())
                || !hasLocation(from) || !hasLocation(to)) {
            return null;
        }
        TravelMode mode = straightMeters(from, to) <= WALK_MAX_METERS
                ? TravelMode.WALK
                : TravelMode.valueOf(tripMode.name());
        Integer departHour = provider == Provider.GOOGLE && mode == TravelMode.TRANSIT_WALK && segment.departAt() != null
                ? segment.departAt().getHour()
                : null;
        return new SegmentKey(provider, from.placeId().strip(), to.placeId().strip(), mode, departHour);
    }

    private Optional<RouteSegment> find(SegmentKey key) {
        return key.departHour() == null
                ? routeSegmentRepository.findByProviderAndFromPlaceIdAndToPlaceIdAndTravelModeAndDepartHourIsNull(
                        key.provider(), key.fromPlaceId(), key.toPlaceId(), key.travelMode())
                : routeSegmentRepository.findByProviderAndFromPlaceIdAndToPlaceIdAndTravelModeAndDepartHour(
                        key.provider(), key.fromPlaceId(), key.toPlaceId(), key.travelMode(), key.departHour());
    }

    // 만료(24시간)되지 않은 결과만. 만료된 행은 최신 결과로 쓰지 않는다
    private Optional<RouteSegment> findValid(SegmentKey key, LocalDateTime now) {
        return find(key).filter(found -> found.isValidAt(now));
    }

    // ===== 응답 만들기 =====

    private RouteSegmentResponse toResponse(SegmentRequest segment, RouteSegment found) {
        return new RouteSegmentResponse(segment.fromVisitId(), segment.toVisitId(), found.getProvider(),
                found.getFromPlaceId(), found.getToPlaceId(), found.getTravelMode(),
                found.hasDuration() ? Status.CONFIRMED : Status.UNKNOWN,
                found.getDurationMin(), found.getDistanceM(), fromPathJson(found.getPath()), found.getTransitSummary(),
                found.getFareAmount(), found.getFareCurrency(), found.getFareBasis(), found.getSource(),
                found.getFetchedAt(), found.getDepartTimeApplied());
    }

    private static RouteSegmentResponse checking(SegmentRequest segment, SegmentKey key) {
        return empty(segment, key, Status.CHECKING);
    }

    private static RouteSegmentResponse unknown(SegmentRequest segment, SegmentKey key) {
        return empty(segment, key, Status.UNKNOWN);
    }

    // 값이 없는 구간 (미확인·조회 중). 이동시간·요금을 0으로 채우지 않는다
    private static RouteSegmentResponse empty(SegmentRequest segment, SegmentKey key, Status status) {
        return new RouteSegmentResponse(segment.fromVisitId(), segment.toVisitId(),
                key == null ? null : key.provider(),
                key == null ? null : key.fromPlaceId(),
                key == null ? null : key.toPlaceId(),
                key == null ? null : key.travelMode(),
                status, null, null, List.of(), null, null, null, null, null, null, false);
    }

    // ===== 경로 좌표 JSON ([[위도, 경도], ...]) =====

    private String toPathJson(List<double[]> path) {
        if (path == null || path.isEmpty()) {
            return null;
        }
        return jsonMapper.writeValueAsString(path.toArray(new double[0][]));
    }

    private List<LatLng> fromPathJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        double[][] points = jsonMapper.readValue(json, double[][].class);
        List<LatLng> path = new ArrayList<>(points.length);
        for (double[] point : points) {
            if (point != null && point.length >= 2) {
                path.add(new LatLng(BigDecimal.valueOf(point[0]), BigDecimal.valueOf(point[1])));
            }
        }
        return List.copyOf(path);
    }

    // ===== 도우미 =====

    // 공통 장소 형식의 제공자 -> 구간 제공자. ADDRESS(장소 ID 없음)는 구간에 쓰지 않는다
    private static Provider routeProvider(PlaceResponse.Provider provider) {
        if (provider == null) {
            return null;
        }
        return switch (provider) {
            case KAKAO -> Provider.KAKAO;
            case GOOGLE -> Provider.GOOGLE;
            case ADDRESS -> null;
        };
    }

    private static boolean hasLocation(SegmentPlace place) {
        return place.lat() != null && place.lng() != null
                && !(place.lat().signum() == 0 && place.lng().signum() == 0);
    }

    // 직선거리(m), 하버사인 공식 (PlaceSearchService.distanceMeters와 같은 계산)
    static long straightMeters(SegmentPlace from, SegmentPlace to) {
        double lat1 = Math.toRadians(from.lat().doubleValue());
        double lat2 = Math.toRadians(to.lat().doubleValue());
        double dLat = lat2 - lat1;
        double dLng = Math.toRadians(to.lng().doubleValue() - from.lng().doubleValue());
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return Math.round(2 * EARTH_RADIUS_METERS * Math.asin(Math.min(1d, Math.sqrt(h))));
    }

    // 0분·음수는 조회 값으로 믿지 않고 비운다(미확인). 0분으로 저장하지 않는다 (RTE-02-01)
    private static Integer positiveOrNull(Integer minutes) {
        return minutes == null || minutes <= 0 ? null : minutes;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private void recordCall(ApiCallLog.Provider provider, ApiCallLog.Result result, long responseMs,
                            LocalDateTime calledAt) {
        apiCallLogRepository.save(ApiCallLog.record(CallType.ROUTE, provider, result, null, 1, responseMs, calledAt));
    }

    // 결과에 출처가 있으면 그것, 없으면 제공자·이동수단으로 정한 출처
    private static ApiCallLog.Provider sourceOrDefault(RouteResult found, SegmentKey key) {
        return found.source() == null ? callLogProvider(key) : ApiCallLog.Provider.valueOf(found.source().name());
    }

    // 국내 자동차 = 카카오모빌리티, 국내 나머지 = 카카오, 해외 = 구글
    private static ApiCallLog.Provider callLogProvider(SegmentKey key) {
        if (key.provider() == Provider.GOOGLE) {
            return ApiCallLog.Provider.GOOGLE;
        }
        return key.travelMode() == TravelMode.CAR ? ApiCallLog.Provider.KAKAO_MOBILITY : ApiCallLog.Provider.KAKAO;
    }

    // 트랜잭션 안이면 커밋이 끝난 뒤에, 밖이면 바로 실행 (롤백되면 조회하지 않음)
    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    @Override
    public void destroy() {
        executor.shutdownNow();
    }

    // ===== 주고받는 모양 =====

    /**
     * 구간 하나 = 같은 날 앞 방문 -> 다음 방문 (B가 만들어 넘김).
     *
     * @param departAt 출발 일시(현지): 그날 날짜 + 앞 방문의 종료 시각(방문시간 + 체류시간). 해외 대중교통 캐시 기준과 구글 출발 시각에 쓴다
     */
    public record SegmentRequest(Long fromVisitId, Long toVisitId, SegmentPlace from, SegmentPlace to,
                                 LocalDateTime departAt) {
    }

    /** 구간 끝 장소: 장소 식별값(제공자 + 장소 ID)과 좌표. B의 공동 후보 값 그대로 */
    public record SegmentPlace(PlaceResponse.Provider provider, String placeId, BigDecimal lat, BigDecimal lng) {
    }

    /** 캐시 기준 (UQ_ROUTE_SEGMENT_01과 같은 칸) */
    record SegmentKey(Provider provider, String fromPlaceId, String toPlaceId, TravelMode travelMode,
                      Integer departHour) {
        SegmentKey {
            Objects.requireNonNull(provider);
            Objects.requireNonNull(travelMode);
        }
    }

    /** 조회가 끝나면 알릴 대상: 여행 + 구간의 출발 방문 */
    private record Watcher(Long tripId, Long fromVisitId) {
    }

    /** 조회 중인 구간 하나: 끝나면 완료되는 작업 + 알릴 대상(같은 대상은 한 번만) */
    private static final class Running {
        private final CompletableFuture<Void> done = new CompletableFuture<>();
        private final Set<Watcher> watchers = ConcurrentHashMap.newKeySet();
    }
}
