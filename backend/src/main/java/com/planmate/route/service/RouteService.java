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
import com.planmate.route.dto.RouteSegmentResponse.UnknownReason;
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
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 구간 경로·이동시간 조회·보관 (RTE-02-01). 다른 파트가 부르는 메서드: requestSegments / getSegments / refresh.
 * C AI 추천(AIT-02-01)은 lookupAndWait로 그날 장소끼리의 이동시간을 조회한다(같은 캐시·같은 동시 호출 제한).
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
 *
 * 미확인 이유 (RTE-02-01 오류 문구, 12/02)
 * - 경로 없음(NO_ROUTE): 정상 응답인데 경로가 없음. 국내는 저장된 결과(이동시간 없음)로, 해외는 실패 기억으로 안다.
 * - 한도 초과(RATE_LIMITED): 제공자가 HTTP 429. 조회 실패(FAILED): 그 밖의 실패. 저장하지 않으므로 실패 기억으로 안다.
 * - 실패 기억 기간(FAILURE_HOLD)이 지났거나 아직 조회 전이면 이유 없음(null) = "이동시간 미확인".
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RouteService implements DisposableBean {

    /** RTE-02-01 캐시 유효 기간 */
    public static final Duration CACHE_TTL = Duration.ofHours(24);
    /**
     * 조회 실패를 기억하는 기간. 이 동안은 시간표를 열어도 자동으로 다시 부르지 않는다([다시 조회]는 바로 다시 부름).
     * 12/01 B와 정한 값.
     */
    public static final Duration FAILURE_HOLD = Duration.ofMinutes(10);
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
    // 조회에 실패한 구간 -> 실패 시각·이유. 자동 재요청을 막고, 미확인 이유를 화면에 알려 준다(저장하지 않는 실패라 캐시에 없음)
    private final Map<SegmentKey, Failure> failedAt = new ConcurrentHashMap<>();
    // 해외(구글) 구간 중 지금 구글을 부르고 있는 것. 같은 구간을 동시에 보여 달라고 하면 한 번만 부르고 그 결과를 같이 쓴다.
    // 결과는 응답에만 쓰고 끝나면 바로 지운다(구글 경로 결과는 저장하지 않음)
    private final Map<SegmentKey, CompletableFuture<RouteResult>> googleInFlight = new ConcurrentHashMap<>();

    // ===== 다른 파트가 부르는 것 =====

    /**
     * B: 일정 저장 성공 후 새로 생긴 구간 조회 요청 (SCH-06-01 -> RTE-02-01).
     * 일정 저장 트랜잭션 안에서 불러도 된다. 실제 확인·조회는 커밋이 끝난 뒤에 하고(저장 실패하면 조회 안 함),
     * 이 메서드는 외부 응답을 기다리지 않고 바로 돌아온다.
     * 해외(구글) 구간은 미리 조회하지 않는다(저장할 수 없음). 보여 줄 때 getSegmentsForView가 부른다.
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
     * 해외(구글) 구간은 저장하지 않으므로 여기서는 '미확인'이다. 화면에 이동시간을 보여 줄 때는 getSegmentsForView를 쓴다.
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
            } else if (key.provider() == Provider.GOOGLE) {
                result.add(unknown(segment, key));
            } else if (inFlight.containsKey(key)) {
                result.add(checking(segment, key));
            } else {
                Optional<RouteSegment> cached = findValid(key, now);
                result.add(cached.map(found -> toResponse(segment, found))
                        .orElseGet(() -> unknown(segment, key, failureReason(key, now))));
            }
        }
        return List.copyOf(result);
    }

    /**
     * B 시간표 화면(SCH-01-01)에 보여 줄 구간 목록 (RTE-02-01 3단계, 12/01 B와 정한 (가)).
     * - 국내(카카오): getSegments와 같다(저장된 결과·조회 중 여부, 외부 호출 없음).
     * - 해외(구글): 구글 이용 조건상 경로 결과를 저장할 수 없어서, 부를 때마다 구글을 바로 불러 결과를 돌려준다.
     *   저장하지 않고 ROUTE_SEGMENT 알림도 보내지 않는다. 외부 동시 호출 5개, 같은 구간이 동시에 들어오면 호출 한 번.
     *   조회 실패·경로 없음은 FAILURE_HOLD 동안 다시 부르지 않는다([다시 조회]는 바로 부름).
     * 구글 호출(요금)이 생기므로 사용자가 보고 있는 날짜의 구간만 넘긴다.
     * 공개 화면·복제·일정 저장 응답처럼 이동시간을 보여 주지 않는 곳은 getSegments를 쓴다.
     * 외부 응답을 기다리는 동안 DB 연결을 잡지 않도록 트랜잭션 없이 돈다(트랜잭션 밖에서 부른다).
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<RouteSegmentResponse> getSegmentsForView(Trip.TravelMode tripMode, List<SegmentRequest> segments) {
        if (segments == null || segments.isEmpty()) {
            return List.of();
        }
        List<RouteSegmentResponse> result = new ArrayList<>(getSegments(tripMode, segments));
        // 해외 구간의 구글 호출을 먼저 모두 시작하고(동시 5개) 끝나기를 기다린다
        List<SegmentKey> keys = new ArrayList<>(segments.size());
        List<CompletableFuture<RouteResult>> calls = new ArrayList<>(segments.size());
        for (SegmentRequest segment : segments) {
            SegmentKey key = keyOf(tripMode, segment);
            keys.add(key);
            calls.add(key != null && key.provider() == Provider.GOOGLE ? fetchGoogle(key, segment, false) : null);
        }
        for (int i = 0; i < segments.size(); i++) {
            if (calls.get(i) != null) {
                result.set(i, googleResponse(segments.get(i), keys.get(i), calls.get(i).join()));
            }
        }
        return List.copyOf(result);
    }

    /**
     * [다시 조회] 버튼 (RTE-02-01). 소유자·편집 참여자만. 저장된 결과가 있어도, 실패를 기억하고 있어도 외부를 다시 부른다.
     * - 국내: 바로 '경로 확인 중'을 돌려주고, 조회가 끝나면 ROUTE_SEGMENT로 알린다.
     * - 해외(구글): 구글 응답을 기다렸다가 결과(확인·미확인)를 바로 돌려준다. 저장·알림 없음.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public RouteSegmentResponse refresh(Long tripId, Long memberId, Trip.TravelMode tripMode, SegmentRequest segment) {
        tripAccessChecker.requireEditor(tripId, memberId);
        SegmentKey key = keyOf(tripMode, segment);
        if (key == null) {
            return unknown(segment, null);
        }
        if (key.provider() == Provider.GOOGLE) {
            return googleResponse(segment, key, fetchGoogle(key, segment, true).join());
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

    // ===== C AI 추천이 부르는 것 =====

    /**
     * AI 추천의 그날 이동시간 표 (AIT-02-01). 구간들의 실제 이동시간을 조회하고, 끝나기를 최대 wait만큼 기다린다.
     * - 국내(카카오): 유효한 저장 결과가 있으면 그 값. 없으면 외부를 불러 저장한다(requestSegments와 같은 캐시 기준·
     *   동시 호출 5개·같은 구간은 호출 한 번). 일정에 없는 구간이라 끝나도 ROUTE_SEGMENT 알림은 보내지 않는다.
     * - 해외(구글): 구글을 바로 불러 결과를 돌려준다. 저장하지 않는다(getSegmentsForView와 같음).
     * - 미확인: 키가 없는 제공자, 최근에 실패한 구간(FAILURE_HOLD), 조회 실패·경로 없음.
     *   wait 안에 끝나지 않은 구간은 국내면 '경로 확인 중', 해외면 '미확인'. 국내 조회는 계속 돌아 저장된다(다음 추천에서 재사용).
     * 넘긴 순서대로 돌려준다. 외부 응답을 기다리는 동안 DB 연결을 잡지 않도록 트랜잭션 없이 돈다.
     *
     * @param tripMode 이번 추천의 이동수단 (조건 창에서 고른 값, AIT-01-01)
     * @param wait     최대로 기다릴 시간. 0이면 기다리지 않는다
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<RouteSegmentResponse> lookupAndWait(Trip.TravelMode tripMode, List<SegmentRequest> segments,
                                                    Duration wait) {
        if (segments == null || segments.isEmpty()) {
            return List.of();
        }
        long deadline = System.nanoTime() + (wait == null || wait.isNegative() ? 0L : wait.toNanos());
        // 조회를 먼저 모두 시작하고(동시 5개) 끝나기를 기다린다
        List<SegmentKey> keys = new ArrayList<>(segments.size());
        List<CompletableFuture<RouteResult>> googleCalls = new ArrayList<>(segments.size());
        List<CompletableFuture<Void>> domesticCalls = new ArrayList<>(segments.size());
        for (SegmentRequest segment : segments) {
            SegmentKey key = keyOf(tripMode, segment);
            keys.add(key);
            boolean google = key != null && key.provider() == Provider.GOOGLE;
            googleCalls.add(google ? fetchGoogle(key, segment, false) : null);
            domesticCalls.add(key != null && !google ? fetchDomestic(key, segment) : null);
        }
        googleCalls.forEach(call -> awaitUntil(call, deadline));
        domesticCalls.forEach(call -> awaitUntil(call, deadline));

        LocalDateTime now = DateTimeUtil.now();
        List<RouteSegmentResponse> result = new ArrayList<>(segments.size());
        for (int i = 0; i < segments.size(); i++) {
            SegmentRequest segment = segments.get(i);
            SegmentKey key = keys.get(i);
            if (key == null) {
                result.add(unknown(segment, null));
            } else if (key.provider() == Provider.GOOGLE) {
                // 끝나지 않았으면 null -> 미확인
                result.add(googleResponse(segment, key, googleCalls.get(i).getNow(null)));
            } else {
                Optional<RouteSegment> stored = findValid(key, now);
                if (stored.isPresent()) {
                    result.add(toResponse(segment, stored.get()));
                } else {
                    result.add(inFlight.containsKey(key)
                            ? checking(segment, key)
                            : unknown(segment, key, failureReason(key, now)));
                }
            }
        }
        return List.copyOf(result);
    }

    // ===== 조회 시작·외부 호출 =====

    // 커밋 뒤(또는 [다시 조회]) 구간 하나 처리. force = 캐시·실패 기억을 무시하고 다시 조회
    private void start(Long tripId, Trip.TravelMode tripMode, SegmentRequest segment, boolean force) {
        SegmentKey key = keyOf(tripMode, segment);
        if (key == null) {
            // 장소 ID·좌표가 없거나 제공자가 맞지 않으면 조회할 수 없다 -> 미확인 그대로
            return;
        }
        if (key.provider() == Provider.GOOGLE) {
            // 해외는 결과를 저장하지 않으므로 미리 불러 두지 않는다. 보여 줄 때 부른다(getSegmentsForView)
            return;
        }
        if (!routeApiClient.isConfigured(key.provider(), key.travelMode())) {
            // 키가 없는 제공자는 부르지 않는다. 조회 중으로 두지 않아 바로 '미확인'이고 알림도 없다
            return;
        }
        LocalDateTime now = DateTimeUtil.now();
        if (force) {
            failedAt.remove(key);
        } else if (findValid(key, now).isPresent() || recentlyFailed(key, now)) {
            return; // 유효한 캐시가 있거나 방금 실패한 구간이면 외부를 부르지 않는다
        }
        // 같은 구간이 이미 조회 중이면 그 작업에 붙는다(외부 호출 한 번)
        Running running = join(key, segment);
        // 같은 여행·같은 출발 방문은 한 번만 알림을 건다(조회 중 시간표를 여러 번 다시 받아도 알림 한 번)
        Watcher watcher = new Watcher(tripId, segment.fromVisitId());
        if (running.watchers.add(watcher)) {
            running.done.whenComplete((ignored, error) -> publish(watcher.tripId(), watcher.fromVisitId()));
        }
    }

    // 국내 구간 조회를 시작한다(이미 조회 중이면 그 작업). 키가 없거나, 유효한 저장 결과가 있거나, 방금 실패한 구간이면
    // 부르지 않고 null (lookupAndWait용, 알림 없음)
    private CompletableFuture<Void> fetchDomestic(SegmentKey key, SegmentRequest segment) {
        if (!routeApiClient.isConfigured(key.provider(), key.travelMode())) {
            return null;
        }
        LocalDateTime now = DateTimeUtil.now();
        if (findValid(key, now).isPresent() || recentlyFailed(key, now)) {
            return null;
        }
        return join(key, segment).done;
    }

    // 구간 하나 조회 작업. 같은 구간이 이미 조회 중이면 새로 부르지 않고 그 작업을 돌려준다(외부 호출 한 번).
    // 끝나면(성공·실패 모두) 실패 기억을 고치고 조회 중에서 뺀 다음 done을 완료한다
    private Running join(SegmentKey key, SegmentRequest segment) {
        Running mine = new Running();
        Running running = inFlight.putIfAbsent(key, mine);
        if (running != null) {
            return running;
        }
        executor.execute(() -> {
            UnknownReason failure = UnknownReason.FAILED; // null = 저장까지 함
            try {
                failure = fetchAndStore(key, segment);
            } catch (RuntimeException e) {
                // 백그라운드 작업이라 화면에 돌려줄 곳이 없다. 구간은 '미확인'으로 남고 [다시 조회]할 수 있다
                log.warn("구간 경로 조회 실패: provider={}, mode={}", key.provider(), key.travelMode(), e);
            } finally {
                // 알림(다시 받기)보다 먼저 실패 기억·조회 중 해제를 끝낸다
                remember(key, failure);
                inFlight.remove(key, mine);
                mine.done.complete(null);
            }
        });
        return mine;
    }

    // 마감 시각까지 끝나기를 기다린다. 시간이 지나면 더 기다리지 않는다(조회 작업은 계속 돈다)
    private static void awaitUntil(CompletableFuture<?> call, long deadlineNanos) {
        if (call == null || call.isDone()) {
            return;
        }
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining <= 0L) {
            return;
        }
        try {
            call.get(remaining, TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            // 실패·시간 초과는 부르는 쪽에서 미확인(국내는 조회 중)으로 본다
        }
    }

    // 실패 기억 기간 안인지. 지난 기억은 이때 지운다
    private boolean recentlyFailed(SegmentKey key, LocalDateTime now) {
        Failure failed = failedAt.get(key);
        if (failed == null) {
            return false;
        }
        if (failed.at().plus(FAILURE_HOLD).isAfter(now)) {
            return true;
        }
        failedAt.remove(key, failed);
        return false;
    }

    // 실패 기억 고치기. failure = null이면 성공(기억을 지움)
    private void remember(SegmentKey key, UnknownReason failure) {
        if (failure == null) {
            failedAt.remove(key);
        } else {
            failedAt.put(key, new Failure(DateTimeUtil.now(), failure));
        }
    }

    // 기억하고 있는 미확인 이유(한도 초과·조회 실패, 해외는 경로 없음도). 기억이 없거나 기간이 지났으면 null
    private UnknownReason failureReason(SegmentKey key, LocalDateTime now) {
        Failure failed = key == null ? null : failedAt.get(key);
        return failed != null && failed.at().plus(FAILURE_HOLD).isAfter(now) ? failed.reason() : null;
    }

    // 외부 호출 1번 + 결과 저장. 저장까지 했으면 null(경로 없음도 저장), 아니면 실패 이유(한도 초과·조회 실패)
    private UnknownReason fetchAndStore(SegmentKey key, SegmentRequest segment) {
        if (!routeApiClient.isConfigured(key.provider(), key.travelMode())) {
            return UnknownReason.FAILED;
        }
        ProviderCall<RouteResult> call = callAndRecord(key, segment);
        if (!call.succeeded()) {
            // 조회 실패·한도 초과: 저장하지 않는다([다시 조회] 때 다시 부름)
            return failureOf(call);
        }
        store(key, call.body(), DateTimeUtil.now());
        return null;
    }

    // 실패한 호출의 이유: 제공자가 HTTP 429면 한도 초과, 그 밖에는 조회 실패
    private static UnknownReason failureOf(ProviderCall<RouteResult> call) {
        return call != null && call.rateLimited() ? UnknownReason.RATE_LIMITED : UnknownReason.FAILED;
    }

    /**
     * 외부 호출 1번(동시 5개 제한) + 호출 기록(API_CALL_LOG). null을 돌려주지 않는다.
     * 조회 실패·한도 초과면 body 없음(한도 초과는 rateLimited = true), 경로 없음은 durationMin = null인 결과.
     * API_CALL_LOG 결과 칸에는 한도 초과 값이 없어(OK·EMPTY·FAIL) 한도 초과도 FAIL로 남긴다.
     */
    private ProviderCall<RouteResult> callAndRecord(SegmentKey key, SegmentRequest segment) {
        LocalDateTime calledAt = DateTimeUtil.now();
        long startNanos = System.nanoTime();
        ProviderCall<RouteResult> call;
        try {
            callPermits.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ProviderCall.failed();
        }
        try {
            call = routeApiClient.findRoute(key.provider(), key.travelMode(),
                    segment.from().lat(), segment.from().lng(), segment.to().lat(), segment.to().lng(),
                    segment.departAt(), segment.timezone());
        } finally {
            callPermits.release();
        }
        long responseMs = (System.nanoTime() - startNanos) / 1_000_000L;

        if (call == null || !call.succeeded()) {
            recordCall(callLogProvider(key), ApiCallLog.Result.FAIL, 1, responseMs, calledAt);
            return call == null ? ProviderCall.failed() : call;
        }
        RouteResult found = call.body();
        // 해외 대중교통이 걷기만 와서 자동차로 다시 부른 구간은 호출 2번(found.apiCalls())
        recordCall(sourceOrDefault(found, key), found.durationMin() == null ? ApiCallLog.Result.EMPTY : ApiCallLog.Result.OK,
                found.apiCalls(), responseMs, calledAt);
        return call;
    }

    /**
     * 해외 구간 하나를 구글에서 바로 받는다(저장하지 않음). 끝나면 결과, 실패하면 null로 완료된다.
     * - 구글 키가 없으면 부르지 않는다(미확인).
     * - 최근에 실패했거나 경로가 없던 구간은 FAILURE_HOLD 동안 다시 부르지 않는다(force = [다시 조회]면 무시).
     *   기억하는 것은 '실패한 시각·이유(한도 초과·경로 없음·조회 실패)'뿐이고 경로 값은 기억하지 않는다.
     * - 같은 구간을 지금 부르는 중이면 그 결과를 같이 쓴다(외부 호출 한 번).
     */
    private CompletableFuture<RouteResult> fetchGoogle(SegmentKey key, SegmentRequest segment, boolean force) {
        if (!routeApiClient.isConfigured(key.provider(), key.travelMode())) {
            return CompletableFuture.completedFuture(null);
        }
        if (force) {
            failedAt.remove(key);
        } else if (recentlyFailed(key, DateTimeUtil.now())) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<RouteResult> mine = new CompletableFuture<>();
        CompletableFuture<RouteResult> running = googleInFlight.putIfAbsent(key, mine);
        if (running != null) {
            return running;
        }
        executor.execute(() -> {
            RouteResult found = null;
            UnknownReason failure = UnknownReason.FAILED; // null = 이동시간 확인
            try {
                ProviderCall<RouteResult> call = callAndRecord(key, segment);
                found = call.body();
                if (!call.succeeded()) {
                    failure = failureOf(call);
                } else {
                    failure = positiveOrNull(found.durationMin()) == null ? UnknownReason.NO_ROUTE : null;
                }
            } catch (RuntimeException e) {
                log.warn("구간 경로 조회 실패: provider={}, mode={}", key.provider(), key.travelMode(), e);
            } finally {
                remember(key, failure);
                googleInFlight.remove(key, mine);
                mine.complete(found);
            }
        });
        return mine;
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
                found.getFetchedAt(), found.getDepartTimeApplied(),
                found.hasDuration() ? null : UnknownReason.NO_ROUTE); // 저장된 결과에 이동시간이 없음 = 경로 없음
    }

    /**
     * 구글에서 바로 받은 결과 -> 응답 (저장하지 않은 값). 결과가 없거나 이동시간이 없으면 미확인(0분으로 보이지 않게).
     * 미확인 이유: 결과는 왔는데 이동시간이 없으면 경로 없음, 결과가 없으면 실패 기억의 이유
     * (키가 없거나 아직 끝나지 않아 기억이 없으면 null)
     */
    private RouteSegmentResponse googleResponse(SegmentRequest segment, SegmentKey key, RouteResult found) {
        Integer minutes = found == null ? null : positiveOrNull(found.durationMin());
        if (minutes == null) {
            return unknown(segment, key,
                    found != null ? UnknownReason.NO_ROUTE : failureReason(key, DateTimeUtil.now()));
        }
        return new RouteSegmentResponse(segment.fromVisitId(), segment.toVisitId(), key.provider(),
                key.fromPlaceId(), key.toPlaceId(), key.travelMode(), Status.CONFIRMED,
                minutes, found.distanceM(), toLatLngs(found.path()), found.transitSummary(),
                found.fareAmount(), found.fareCurrency(), found.fareBasis(), found.source(),
                DateTimeUtil.now(), found.departTimeApplied(), null);
    }

    private static RouteSegmentResponse checking(SegmentRequest segment, SegmentKey key) {
        return empty(segment, key, Status.CHECKING, null);
    }

    // 이유를 모르는 미확인 (조회할 수 없는 구간, 해외 구간의 저장된 결과 보기 등)
    private static RouteSegmentResponse unknown(SegmentRequest segment, SegmentKey key) {
        return unknown(segment, key, null);
    }

    private static RouteSegmentResponse unknown(SegmentRequest segment, SegmentKey key, UnknownReason reason) {
        return empty(segment, key, Status.UNKNOWN, reason);
    }

    // 값이 없는 구간 (미확인·조회 중). 이동시간·요금을 0으로 채우지 않는다
    private static RouteSegmentResponse empty(SegmentRequest segment, SegmentKey key, Status status,
                                              UnknownReason reason) {
        return new RouteSegmentResponse(segment.fromVisitId(), segment.toVisitId(),
                key == null ? null : key.provider(),
                key == null ? null : key.fromPlaceId(),
                key == null ? null : key.toPlaceId(),
                key == null ? null : key.travelMode(),
                status, null, null, List.of(), null, null, null, null, null, null, false, reason);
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
        return toLatLngs(Arrays.asList(jsonMapper.readValue(json, double[][].class)));
    }

    // [위도, 경도] 목록 -> 응답 좌표. 칸이 모자란 점은 건너뛴다
    private static List<LatLng> toLatLngs(List<double[]> points) {
        if (points == null || points.isEmpty()) {
            return List.of();
        }
        List<LatLng> path = new ArrayList<>(points.size());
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

    private void recordCall(ApiCallLog.Provider provider, ApiCallLog.Result result, int callCount, long responseMs,
                            LocalDateTime calledAt) {
        apiCallLogRepository.save(ApiCallLog.record(CallType.ROUTE, provider, result, null, callCount, responseMs,
                calledAt));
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
     * @param timezone 여행 도시의 IANA 시간대 (CITY.TIMEZONE, 예: Asia/Tokyo). 해외 대중교통 출발 시각을 구글에 넣을 때 쓴다.
     *                 모르면 null: 출발 시각 없이 조회해 '(예상)'으로 보인다. 국내는 쓰지 않는다
     */
    public record SegmentRequest(Long fromVisitId, Long toVisitId, SegmentPlace from, SegmentPlace to,
                                 LocalDateTime departAt, String timezone) {

        /** 시간대 없이 (국내, 또는 시간대를 아직 넘기지 않는 곳) */
        public SegmentRequest(Long fromVisitId, Long toVisitId, SegmentPlace from, SegmentPlace to,
                              LocalDateTime departAt) {
            this(fromVisitId, toVisitId, from, to, departAt, null);
        }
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

    /** 실패 기억 하나: 실패 시각 + 미확인 이유 (서버 메모리, FAILURE_HOLD 동안) */
    private record Failure(LocalDateTime at, UnknownReason reason) {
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
