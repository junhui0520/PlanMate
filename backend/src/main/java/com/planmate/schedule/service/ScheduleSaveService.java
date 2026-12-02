package com.planmate.schedule.service;

import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.dto.SyncMessage.ChangedTarget;
import com.planmate.collab.service.SyncService;
import com.planmate.common.duplicate.DuplicateRequestChecker;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.ApiResponse.FieldErrorData;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.notification.entity.Notification;
import com.planmate.notification.service.NotificationService;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.place.service.PlaceDetailService;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.dto.ScheduleSaveRequest;
import com.planmate.schedule.entity.TripCandidate;
import com.planmate.schedule.entity.Visit;
import com.planmate.schedule.entity.Visit.PinType;
import com.planmate.schedule.entity.VisitMemo;
import com.planmate.schedule.repository.TripCandidateRepository;
import com.planmate.schedule.repository.VisitMemoRepository;
import com.planmate.schedule.repository.VisitRepository;
import com.planmate.trip.repository.TripDayRepository;
import com.planmate.trip.repository.TripRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * SCH-06-01 일정 변경 저장(바로 저장). 약속: contracts/schedule.yaml
 * 일정 화면의 편집 동작(추가·삭제·순서 변경·수정·고정·메모)과 C의 AI 적용(AIT-06-01)·D의 복제(PUB-07-02)가 모두 이 서비스를 탄다.
 * 다른 저장 경로를 만들지 않는다(AGENTS_B §4).
 *
 * 순서
 * 1) 권한(소유자·편집 참여자, 여행 활성) -> 여행 행을 잠근다(같은 여행 저장은 한 번에 하나씩, 하루 25개를 넘지 않게)
 * 2) 같은 요청 식별값이면 저장하지 않고 지금 시간표를 그대로 돌려준다(중복 저장 방지)
 * 3) 변경을 차례로 적용하며 검사. 하나라도 오류면 전체를 저장하지 않는다(일부만 저장 금지)
 *    - 이미 삭제된 항목: VISIT_ALREADY_DELETED
 *    - 고정 오류: VISIT_PINNED (문제 항목 목록 포함)
 *    - 형식 오류: SCHEDULE_INVALID (문제 항목 목록 포함, 화면이 개수 n을 셈)
 * 4) 저장, 버전 +1 (다른 참여자가 먼저 바꾼 항목도 내 값으로 덮어씀, COL-06-02)
 * 5) 다른 참여자에게 전파(커밋 뒤, 저장한 사람 제외) -> 최신 시간표를 돌려준다
 *
 * 겹침·이동시간 부족·활동시간 초과·자정 넘김은 경고만이라 서버는 막지 않는다(화면이 계산, SCH-04-01).
 * 6) 커밋이 끝난 뒤 최신 시간표를 읽으면서 구간을 C의 RouteService에 넘긴다(ScheduleService.read).
 *    바뀐 순서·시간으로 구간을 다시 만들기 때문에 새로 생긴 구간만 실제로 조회되고, 그 구간은 '경로 확인 중'으로 보인다
 *    (AI 적용·복제처럼 부르는 쪽 트랜잭션 안이면 C가 그 커밋 뒤에 조회를 시작한다)
 * 5-1) 바뀐 항목 점: 추가·수정·삭제한 방문과 메모를 고친 방문을 A NotificationService에 일정 변경 알림으로 남긴다
 *    (TARGET_TYPE=VISIT, 받는 사람 = 바꾼 사람을 뺀 활성 참여자, 커밋 뒤 저장). 지운 방문은 점 없이 알림함에만
 */
@Service
public class ScheduleSaveService {

    // SCH-02-01 하루 방문 항목 최대 개수
    static final int MAX_VISITS_PER_DAY = 25;
    // SCH-02-01 그날 방문이 없을 때 추가하는 방문시간 = 활동 시작 시각 기본값
    static final String FIRST_START_TIME = "09:00";
    // 방문시간 마지막 값 (계산값이 이보다 늦으면 이 값)
    static final String LAST_START_TIME = "23:55";
    // 체류시간 범위·단위 (SCH-02-01)
    static final int MIN_STAY = 10;
    static final int MAX_STAY = 720;
    static final int MINUTE_STEP = 5;

    // 문제 항목 안내 문구 (기능정의서 SCH-04-01·SCH-02-01 그대로)
    static final String MSG_TIME_STEP = "방문시간은 5분 단위로 입력해 주세요.";
    static final String MSG_STAY_RANGE = "체류시간은 10분~720분 사이로 입력해 주세요.";
    static final String MSG_DAY_FULL = "그날은 이미 25개의 일정이 있어요.";
    static final String MSG_PINNED_DELETE = "고정을 해제한 뒤 삭제할 수 있어요.";
    static final String MSG_PINNED_CHANGE = "고정을 풀어야 바꿀 수 있어요.";

    private final VisitRepository visitRepository;
    private final VisitMemoRepository visitMemoRepository;
    private final TripCandidateRepository tripCandidateRepository;
    private final TripRepository tripRepository;
    private final TripDayRepository tripDayRepository;
    private final TripAccessChecker tripAccessChecker;
    private final DuplicateRequestChecker duplicateRequestChecker;
    private final PlaceDetailService placeDetailService;
    private final SyncService syncService;
    private final NotificationService notificationService; // 바뀐 항목 점 (A, COL-06-01)
    private final ScheduleService scheduleService;
    private final TransactionTemplate transactionTemplate;

    public ScheduleSaveService(VisitRepository visitRepository, VisitMemoRepository visitMemoRepository,
                               TripCandidateRepository tripCandidateRepository, TripRepository tripRepository,
                               TripDayRepository tripDayRepository, TripAccessChecker tripAccessChecker,
                               DuplicateRequestChecker duplicateRequestChecker, PlaceDetailService placeDetailService,
                               SyncService syncService, NotificationService notificationService,
                               ScheduleService scheduleService, PlatformTransactionManager transactionManager) {
        this.visitRepository = visitRepository;
        this.visitMemoRepository = visitMemoRepository;
        this.tripCandidateRepository = tripCandidateRepository;
        this.tripRepository = tripRepository;
        this.tripDayRepository = tripDayRepository;
        this.tripAccessChecker = tripAccessChecker;
        this.duplicateRequestChecker = duplicateRequestChecker;
        this.placeDetailService = placeDetailService;
        this.syncService = syncService;
        this.notificationService = notificationService;
        this.scheduleService = scheduleService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * SCH-06-01 일정 저장. 저장한 뒤의 여행 전체 시간표를 돌려준다(화면은 이것으로 바로 갱신).
     * 체류시간을 비운 추가(ADD)가 구글 장소면 카테고리를 알기 위해 C의 장소 정보를 먼저 받는다.
     * 외부 호출 중에 DB 연결·여행 잠금을 잡고 있지 않도록, 그 조회는 트랜잭션을 시작하기 전에 한다.
     */
    public TimetableResponse save(Long tripId, Long memberId, ScheduleSaveRequest request) {
        // 외부 호출 전에 권한부터 (조회 참여자가 구글 호출을 일으키지 못하게). 저장 직전에 한 번 더 확인한다
        tripAccessChecker.requireEditor(tripId, memberId, ErrorCode.SCHEDULE_EDIT_PERMISSION_CHANGED);
        Map<Long, PlaceResponse.Category> googleCategories = findGoogleCategories(tripId, request.changes());
        transactionTemplate.executeWithoutResult(status -> saveInTransaction(tripId, memberId, request, googleCategories));
        // 커밋 뒤에 읽어야 새 구간 조회가 바로 시작돼 '경로 확인 중'으로 보인다(같은 요청 다시 옴도 지금 시간표)
        return scheduleService.read(tripId);
    }

    // ===== 저장 =====

    private void saveInTransaction(Long tripId, Long memberId, ScheduleSaveRequest request,
                                   Map<Long, PlaceResponse.Category> googleCategories) {
        // 요청 시점의 현재 역할로 다시 확인 (편집하는 동안 조회로 바뀜·참여 종료·휴지통)
        tripAccessChecker.requireEditor(tripId, memberId, ErrorCode.SCHEDULE_EDIT_PERMISSION_CHANGED);
        tripRepository.findByIdForUpdate(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        if (duplicateRequestChecker.findProcessed(request.requestKey(), memberId).isPresent()) {
            return; // 이미 저장한 요청: 다시 저장하지 않는다(응답은 지금 시간표)
        }

        Work work = new Work(tripId, memberId,
                tripDayRepository.findByTripIdOrderByDayNoAsc(tripId).size(),
                visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(tripId),
                tripCandidateRepository.findByTripIdOrderByCandidateIdDesc(tripId),
                googleCategories);
        List<ScheduleSaveRequest.Change> changes = request.changes();
        for (int i = 0; i < changes.size(); i++) {
            work.apply(i, changes.get(i));
        }
        work.checkDayLimits();
        work.throwIfFailed();

        work.persist();
        duplicateRequestChecker.record(request.requestKey(), memberId, tripId);
        work.publish();
    }

    /**
     * 한 번의 저장 작업. 변경을 메모리의 방문 목록에 차례로 적용하며 검사하고, 오류가 없을 때만 DB에 반영한다.
     * (바꾼 방문 항목은 관리 중인 엔티티라, 오류로 예외가 나면 트랜잭션과 함께 되돌려진다)
     */
    private final class Work {

        private final Long tripId;
        private final Long memberId;
        private final int dayCount;
        private final List<Visit> visits;                          // 지금 시간표 (추가·삭제를 바로 반영)
        private final Map<Long, Visit> visitById;
        private final Map<Long, TripCandidate> candidates;
        private final Map<Long, PlaceResponse.Category> googleCategories;

        private final List<Visit> added = new ArrayList<>();
        private final Map<Visit, Integer> changeIndexOf = new HashMap<>(); // 하루 개수 초과를 알릴 변경 순번
        private final Set<Long> updatedIds = new LinkedHashSet<>();
        private final Set<Long> deletedIds = new LinkedHashSet<>();
        private final Map<Long, String> memoContents = new LinkedHashMap<>(); // 방문 ID -> 내용(null = 삭제)

        private final Map<Integer, String> invalid = new LinkedHashMap<>(); // 변경 순번 -> 문구
        private final Map<Integer, String> pinned = new LinkedHashMap<>();

        Work(Long tripId, Long memberId, int dayCount, List<Visit> visits, List<TripCandidate> candidates,
             Map<Long, PlaceResponse.Category> googleCategories) {
            this.tripId = tripId;
            this.memberId = memberId;
            this.dayCount = dayCount;
            this.visits = new ArrayList<>(visits);
            this.visitById = visits.stream().collect(Collectors.toMap(Visit::getVisitId, Function.identity()));
            this.candidates = candidates.stream()
                    .collect(Collectors.toMap(TripCandidate::getCandidateId, Function.identity()));
            this.googleCategories = googleCategories;
        }

        void apply(int index, ScheduleSaveRequest.Change change) {
            switch (change.type()) {
                case ADD -> add(index, change);
                case UPDATE -> update(index, change);
                case DELETE -> delete(index, change);
                case MEMO_SAVE -> saveMemo(index, change);
                case MEMO_DELETE -> deleteMemo(change);
            }
        }

        // SCH-02-01 고른 일차의 마지막 일정 뒤에 추가. 시간을 비우면 기본값
        private void add(int index, ScheduleSaveRequest.Change change) {
            TripCandidate candidate = change.candidateId() == null ? null : candidates.get(change.candidateId());
            if (candidate == null || !isValidDay(change.dayNo())) {
                invalid.put(index, ErrorCode.INVALID_INPUT.getMessage()); // 이 여행 후보가 아니거나(그사이 삭제 등) 없는 일차
                return;
            }
            String startTime = change.startTime() != null ? change.startTime() : nextStartTime(change.dayNo());
            int stayMinutes = change.stayMinutes() != null ? change.stayMinutes() : recommendedStay(candidate);
            if (!checkTime(index, startTime, stayMinutes)) {
                return;
            }
            Visit visit = Visit.create(tripId, candidate.getCandidateId(), change.dayNo(), startTime, stayMinutes);
            visits.add(visit);
            added.add(visit);
            changeIndexOf.put(visit, index);
        }

        // SCH-03-01·SCH-04-01·SCH-04-02 비운 칸은 지금 값 그대로
        private void update(int index, ScheduleSaveRequest.Change change) {
            Visit visit = requireVisit(change.visitId());
            int dayNo = change.dayNo() != null ? change.dayNo() : visit.getDayNo();
            String startTime = change.startTime() != null ? change.startTime() : visit.getStartTime();
            int stayMinutes = change.stayMinutes() != null ? change.stayMinutes() : visit.getStayMinutes();

            boolean dayChanged = dayNo != visit.getDayNo();
            boolean timeChanged = !startTime.equals(visit.getStartTime()) || stayMinutes != visit.getStayMinutes();
            boolean release = Boolean.TRUE.equals(change.releasePin());
            // 지금 고정이 막는 값을 [풀고 저장] 없이 바꾸면 고정 오류 (다른 참여자가 먼저 고정한 경우 포함)
            if (!release && (visit.getPinType() == PinType.TIME && (dayChanged || timeChanged)
                    || visit.getPinType() == PinType.DATE && dayChanged)) {
                pinned.put(index, MSG_PINNED_CHANGE);
                return;
            }
            if (!isValidDay(dayNo)) {
                invalid.put(index, ErrorCode.INVALID_INPUT.getMessage());
                return;
            }
            if (!checkTime(index, startTime, stayMinutes)) {
                return;
            }
            PinType pinType = change.pinType() != null ? change.pinType() : (release ? PinType.NONE : visit.getPinType());
            visit.change(dayNo, startTime, stayMinutes, pinType);
            if (visit.getVisitId() != null) {
                updatedIds.add(visit.getVisitId());
            }
            changeIndexOf.put(visit, index);
        }

        // SCH-02-01 방문 하나만 삭제 (메모는 DB가 함께 지움). 고정 항목은 삭제 불가
        private void delete(int index, ScheduleSaveRequest.Change change) {
            Visit visit = requireVisit(change.visitId());
            if (visit.isPinned()) {
                pinned.put(index, MSG_PINNED_DELETE);
                return;
            }
            visits.remove(visit);
            visitById.remove(visit.getVisitId());
            deletedIds.add(visit.getVisitId());
            memoContents.remove(visit.getVisitId());
        }

        // SCH-05-01 메모 작성·수정. 내용을 다 지우고 [완료]하면 삭제
        private void saveMemo(int index, ScheduleSaveRequest.Change change) {
            Visit visit = requireVisit(change.visitId());
            String content = change.content();
            if (content == null) {
                invalid.put(index, ErrorCode.INVALID_INPUT.getMessage());
                return;
            }
            if (content.isBlank()) {
                memoContents.put(visit.getVisitId(), null);
                return;
            }
            if (content.codePointCount(0, content.length()) > VisitMemo.MAX_LENGTH) {
                invalid.put(index, ErrorCode.INVALID_INPUT.getMessage()); // 화면이 1,000자에서 막음
                return;
            }
            memoContents.put(visit.getVisitId(), content);
        }

        // SCH-05-01 메모 삭제 (메모가 없으면 할 일 없음)
        private void deleteMemo(ScheduleSaveRequest.Change change) {
            Visit visit = requireVisit(change.visitId());
            memoContents.put(visit.getVisitId(), null);
        }

        // 이 여행의 지금 방문 항목. 없으면(다른 참여자가 먼저 삭제, 이 요청에서 이미 삭제) 저장 불가
        private Visit requireVisit(Long visitId) {
            Visit visit = visitId == null ? null : visitById.get(visitId);
            if (visit == null) {
                throw new BusinessException(ErrorCode.VISIT_ALREADY_DELETED);
            }
            return visit;
        }

        // 방문시간 00:00~23:55·5분 단위, 체류시간 10~720분·5분 단위. 틀리면 그 변경에 문구를 남긴다
        private boolean checkTime(int index, String startTime, int stayMinutes) {
            if (!isValidStartTime(startTime)) {
                invalid.put(index, MSG_TIME_STEP);
                return false;
            }
            if (stayMinutes < MIN_STAY || stayMinutes > MAX_STAY || stayMinutes % MINUTE_STEP != 0) {
                invalid.put(index, MSG_STAY_RANGE);
                return false;
            }
            return true;
        }

        private boolean isValidDay(Integer dayNo) {
            return dayNo != null && dayNo >= 1 && dayNo <= dayCount;
        }

        /**
         * SCH-02-01 기본 방문시간: 그날 마지막 방문 항목(시간표 순서)의 종료시각을 5분 단위로 올림.
         * 그날 방문이 없으면 09:00, 23:55를 넘으면(자정 넘김 포함) 23:55
         */
        private String nextStartTime(int dayNo) {
            Optional<Visit> last = visits.stream()
                    .filter(visit -> visit.getDayNo() == dayNo)
                    .max(timetableOrder());
            if (last.isEmpty()) {
                return FIRST_START_TIME;
            }
            int end = toMinutes(last.get().getStartTime()) + last.get().getStayMinutes();
            int rounded = (end + MINUTE_STEP - 1) / MINUTE_STEP * MINUTE_STEP;
            return rounded > toMinutes(LAST_START_TIME) ? LAST_START_TIME
                    : DateTimeUtil.formatHhMm(LocalTime.of(rounded / 60, rounded % 60));
        }

        /**
         * SCH-02-01 기본 체류시간 = C의 권장 체류시간(PLC-02-01, RECOMMENDED_STAY, 12/01 공용 DB 기준 데이터 넣음).
         * 관광명소 180 / 식당 90 / 카페 60 / 쇼핑 90 / 기타 60분, 숙소·교통 30분, 카테고리를 모르면 기타(C 규칙).
         * 구글 장소는 카테고리를 저장하지 않아 저장 전에 C 장소 정보로 받은 카테고리를 넘긴다.
         */
        private int recommendedStay(TripCandidate candidate) {
            PlaceResponse.Category category = candidate.isGoogle()
                    ? googleCategories.get(candidate.getCandidateId())
                    : candidate.getCategory() == null ? null : PlaceResponse.Category.valueOf(candidate.getCategory());
            return placeDetailService.getDefaultStayMinutes(category);
        }

        // SCH-02-01·SCH-04-01 하루 최대 25개. 넘는 날로 들어온 변경(추가·날짜 이동)에 문구를 남긴다
        void checkDayLimits() {
            Map<Integer, Long> counts = visits.stream()
                    .collect(Collectors.groupingBy(Visit::getDayNo, Collectors.counting()));
            for (Map.Entry<Visit, Integer> entry : changeIndexOf.entrySet()) {
                Visit visit = entry.getKey();
                if (visits.contains(visit) && counts.getOrDefault(visit.getDayNo(), 0L) > MAX_VISITS_PER_DAY) {
                    invalid.putIfAbsent(entry.getValue(), MSG_DAY_FULL);
                }
            }
        }

        // 고정 오류가 형식 오류보다 먼저 (화면이 최신 고정 상태를 보여 줘야 해서)
        void throwIfFailed() {
            if (!pinned.isEmpty()) {
                throw new BusinessException(ErrorCode.VISIT_PINNED, toFieldErrors(pinned));
            }
            if (!invalid.isEmpty()) {
                throw new BusinessException(ErrorCode.SCHEDULE_INVALID, toFieldErrors(invalid));
            }
        }

        // DB에 반영: 추가 -> 메모 -> 삭제 (바꾼 방문 항목은 관리 중인 엔티티라 커밋 때 저장됨)
        void persist() {
            visitRepository.saveAll(added);
            for (Map.Entry<Long, String> entry : memoContents.entrySet()) {
                Optional<VisitMemo> memo = visitMemoRepository.findByVisitId(entry.getKey());
                if (entry.getValue() == null) {
                    memo.ifPresent(visitMemoRepository::delete);
                } else if (memo.isPresent()) {
                    memo.get().change(entry.getValue(), memberId);
                } else {
                    visitMemoRepository.save(VisitMemo.create(entry.getKey(), entry.getValue(), memberId));
                }
            }
            if (!deletedIds.isEmpty()) {
                visitRepository.deleteAllById(deletedIds);
            }
            visitRepository.flush();
            visitMemoRepository.flush();
        }

        /** COL-06-01 다른 참여자에게 전파(커밋 뒤 전송, 저장한 사람 제외). 버전 있는 항목이라 바뀐 뒤 버전도 같이 */
        void publish() {
            List<ChangedTarget> visitTargets = new ArrayList<>();
            added.forEach(visit -> visitTargets.add(new ChangedTarget(visit.getVisitId(), visit.getVersion())));
            updatedIds.stream().map(visitById::get).filter(Objects::nonNull)
                    .forEach(visit -> visitTargets.add(new ChangedTarget(visit.getVisitId(), visit.getVersion())));
            deletedIds.forEach(id -> visitTargets.add(new ChangedTarget(id, null)));
            if (!visitTargets.isEmpty()) {
                syncService.publishVersionedChange(tripId, ChangeType.VISIT, visitTargets, memberId);
            }

            // 메모: 대상 = 그 메모의 방문 항목 ID (contracts/collab.yaml)
            List<ChangedTarget> memoTargets = new ArrayList<>();
            for (Long visitId : memoContents.keySet()) {
                Integer version = visitMemoRepository.findByVisitId(visitId).map(VisitMemo::getVersion).orElse(null);
                memoTargets.add(new ChangedTarget(visitId, version));
            }
            if (!memoTargets.isEmpty()) {
                syncService.publishVersionedChange(tripId, ChangeType.MEMO, memoTargets, memberId);
            }

            // 일정 변경 알림(바뀐 항목 점·알림함): 추가·수정·삭제한 방문 + 메모를 고친 방문 (같은 방문은 한 번).
            // 지운 방문은 카드가 없어 점은 안 보이지만 알림함에는 남는다(12/02 A 안내: publish 전체를 알림)
            Set<Long> changedVisitIds = new LinkedHashSet<>();
            added.forEach(visit -> changedVisitIds.add(visit.getVisitId()));
            changedVisitIds.addAll(updatedIds);
            changedVisitIds.addAll(memoContents.keySet());
            changedVisitIds.addAll(deletedIds);
            if (!changedVisitIds.isEmpty()) {
                notificationService.notifyScheduleChanged(tripId, memberId, Notification.TargetType.VISIT,
                        List.copyOf(changedVisitIds));
            }
        }
    }

    // ===== 도우미 =====

    /**
     * 체류시간을 비운 추가(ADD) 중 구글 장소 후보의 카테고리 (구글 장소는 카테고리를 저장하지 않음, 11/30 결정).
     * 받아 오지 못하면 카테고리 없음 -> C 규칙대로 기타.
     */
    private Map<Long, PlaceResponse.Category> findGoogleCategories(Long tripId, List<ScheduleSaveRequest.Change> changes) {
        Set<Long> candidateIds = changes.stream()
                .filter(change -> change.type() == ScheduleSaveRequest.Change.Type.ADD && change.stayMinutes() == null
                        && change.candidateId() != null)
                .map(ScheduleSaveRequest.Change::candidateId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (candidateIds.isEmpty()) {
            return Map.of();
        }
        List<TripCandidate> googles = tripCandidateRepository.findByTripIdAndCandidateIdIn(tripId, candidateIds).stream()
                .filter(TripCandidate::isGoogle)
                .limit(PlaceDetailService.MAX_GOOGLE_LOOKUP)
                .toList();
        if (googles.isEmpty()) {
            return Map.of(); // 카카오만 있으면 구글을 부르지 않음
        }
        List<PlaceResponse> places = placeDetailService.getGooglePlaces(googles.stream().map(TripCandidate::getPlaceId).toList());
        Map<Long, PlaceResponse.Category> result = new HashMap<>();
        for (int i = 0; i < googles.size(); i++) {
            PlaceResponse.Category category = places.get(i).category();
            if (category != null) {
                result.put(googles.get(i).getCandidateId(), category);
            }
        }
        return result;
    }

    private static List<FieldErrorData> toFieldErrors(Map<Integer, String> errors) {
        return errors.entrySet().stream()
                .map(entry -> new FieldErrorData("changes[" + entry.getKey() + "]", entry.getValue()))
                .toList();
    }

    // "HH:mm" 00:00~23:55, 5분 단위
    static boolean isValidStartTime(String value) {
        return DateTimeUtil.isValidHhMm(value) && toMinutes(value) % MINUTE_STEP == 0;
    }

    static int toMinutes(String hhMm) {
        LocalTime time = DateTimeUtil.parseHhMm(hhMm);
        return time.getHour() * 60 + time.getMinute();
    }

    // 시간표 순서: 방문시간 -> 방문 항목 ID (새로 추가한 항목은 ID가 없어 같은 시간의 맨 뒤)
    private static Comparator<Visit> timetableOrder() {
        return Comparator.comparing(Visit::getStartTime)
                .thenComparing(Visit::getVisitId, Comparator.nullsLast(Comparator.naturalOrder()));
    }
}
