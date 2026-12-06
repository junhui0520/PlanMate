package com.planmate.trip.service;

import com.planmate.budget.service.BudgetService;
import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import com.planmate.common.duplicate.DuplicateRequestChecker;
import com.planmate.community.dto.PostShareStatusResponse;
import com.planmate.community.service.PublicPostService;
import com.planmate.common.duplicate.RequestLog;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.service.ParticipantService;
import com.planmate.trip.dto.CityResponse;
import com.planmate.trip.dto.TripBasicInfo;
import com.planmate.trip.dto.TripCreateRequest;
import com.planmate.trip.dto.TripCreateResponse;
import com.planmate.trip.dto.TripCreationCheckResponse;
import com.planmate.trip.dto.TripDetailResponse;
import com.planmate.trip.dto.TripListResponse;
import com.planmate.trip.dto.TripUpdateRequest;
import com.planmate.trip.dto.TripSearchRequest;
import com.planmate.schedule.service.ScheduleService;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.entity.TripDay;
import com.planmate.trip.repository.TripDayRepository;
import com.planmate.trip.repository.TripRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 여행 생성·목록·검색·상세·정보 수정 (TRP-01~03).
 * 지금은 TRP-01 여행 생성, TRP-02-01 내 여행 목록, TRP-02-02 상세 진입, TRP-03-01 여행 정보 수정이 있다. D 파트 공개 여행 복제(PUB-07)도 create를 쓴다.
 */
@Service
@RequiredArgsConstructor
public class TripService {

    // TRP-01-01 참여 중인 활성 여행 최대 개수 (구독 기능 전까지 3)
    static final int MAX_ACTIVE_TRIPS = 3;
    // TRP-01-01 여행 기간 최대 일수 (11/13 결정)
    static final int MAX_TRIP_DAYS = 7;
    // TRP-02-01 목록 한 번에 10개
    static final int LIST_PAGE_SIZE = 10;
    // TRP-02-01 검색어 최대 글자 수
    static final int KEYWORD_MAX = 50;

    /** TRP-02-01 목록 탭 */
    private enum Tab { ALL, UPCOMING, PAST }

    private final TripRepository tripRepository;
    private final TripDayRepository tripDayRepository;
    private final CityService cityService;
    private final DuplicateRequestChecker duplicateRequestChecker;
    private final TripAccessChecker tripAccessChecker;
    private final ParticipantService participantService; // TRIP_MEMBER(A 테이블)는 이 서비스로만 읽고 쓴다
    private final SyncService syncService; // 저장한 뒤 다른 참여자 화면에 알림 (COL-06-01, 실제 전송은 커밋 뒤)
    // D 공개 상태 (PUB-02-03). PublicPostService도 TripService를 써서 바로 주입하면 서로를 기다리게 되므로, 쓸 때 꺼낸다
    private final ObjectProvider<PublicPostService> publicPostServiceProvider;
    // 이동수단 변경 뒤 구간 다시 조회 (ScheduleService가 쓰는 쪽과 서로 물리지 않게 필요할 때 꺼냄)
    private final ObjectProvider<ScheduleService> scheduleServiceProvider;
    // D 경비 (TRP-03-01 인원 변경). BudgetService도 TripService를 써서 바로 주입하면 서로를 기다리게 되므로, 쓸 때 꺼낸다
    private final ObjectProvider<BudgetService> budgetServiceProvider;

    /**
     * TRP-01-01 '새 여행 만들기'를 누르면 생성 화면을 열기 전에 개수를 확인한다.
     * 3개 이상이면 TRIP_LIMIT_EXCEEDED(409).
     */
    @Transactional(readOnly = true)
    public TripCreationCheckResponse checkCreatable(Long memberId) {
        int activeCount = countActiveTrips(memberId);
        if (activeCount >= MAX_ACTIVE_TRIPS) {
            throw new BusinessException(ErrorCode.TRIP_LIMIT_EXCEEDED);
        }
        return new TripCreationCheckResponse(activeCount, MAX_ACTIVE_TRIPS);
    }

    /**
     * TRP-01-03 여행 생성 저장. 모든 단계가 한 트랜잭션이라 중간에 실패하면 전부 취소된다.
     */
    @Transactional
    public TripCreateResponse create(TripCreateRequest req, Long memberId) {
        // 화면에서 만드는 여행은 이동수단 TRANSIT_WALK로 시작 (RTE-01-01)
        return create(req, memberId, Trip.TravelMode.TRANSIT_WALK);
    }

    /**
     * 이동수단을 정해서 여행 생성 (서버 안에서만 사용, 화면 API에는 없음).
     * D 파트 공개 여행 복제(PUB-07)가 공개본 이동수단을 그대로 넘길 때 쓴다 (11/29 D와 정함).
     * 개수 제한·입력 검사·같은 요청 처리는 위 create와 같다.
     */
    @Transactional
    public TripCreateResponse create(TripCreateRequest req, Long memberId, Trip.TravelMode travelMode) {
        // 0) 회원 행을 잠근다: 같은 회원의 다른 생성·복원 요청은 이 트랜잭션이 끝날 때까지 기다린다.
        //  더블 클릭으로 온 두 번째 요청도 여기서 기다렸다가 1)에서 첫 요청의 기록을 보고 같은 여행을 받는다.
        //  회원이 없으면 LOGIN_REQUIRED, 탈퇴 처리 중이면 ACCOUNT_UNAVAILABLE
        participantService.lockForTripCount(memberId);

        // 1) 같은 요청을 이미 처리했으면 새로 만들지 않고 그때 만든 여행을 돌려준다 (더블 클릭 방지)
        Optional<RequestLog> done = duplicateRequestChecker.findProcessed(req.requestKey(), memberId);
        if (done.isPresent()) {
            return new TripCreateResponse(done.get().getTripId());
        }

        // 2) 입력값 검사 (칸 하나짜리 규칙은 DTO @Valid가 이미 검사함)
        String title = normalizeTitle(req.title());
        City city = cityService.getCity(req.cityId());
        validatePeriod(req.startDate(), req.endDate(), city.getTimezone(), true);

        // 3) 생성 개수 확인: 활성 여행이 이미 3개면 만들지 않는다 (0에서 잠가서 동시에 와도 4개가 되지 않음)
        if (countActiveTrips(memberId) >= MAX_ACTIVE_TRIPS) {
            throw new BusinessException(ErrorCode.TRIP_LIMIT_EXCEEDED);
        }

        // 4) 여행 + 일차 저장
        Trip trip = saveTripWithDays(title, city.getCityId(), req.startDate(), req.endDate(),
                req.peopleCount(), travelMode, memberId);

        // 5) 만든 사람을 소유자로 등록 (같은 트랜잭션. 실패하면 여행·일차 저장도 함께 취소)
        participantService.addOwner(trip.getTripId(), memberId);

        // 6) 처리 성공 기록 (같은 트랜잭션 안에서 불러야 함)
        duplicateRequestChecker.record(req.requestKey(), memberId, trip.getTripId());
        return new TripCreateResponse(trip.getTripId());
    }

    /**
     * 여행 기본 정보 (D 파트 경비·커뮤니티가 사용). 인원·날짜·나라 코드·도시·지도 제공자·이동수단.
     * 권한 검사는 부르는 쪽(D)에서 한다. 여행이 없으면 Optional.empty()
     */
    @Transactional(readOnly = true)
    public Optional<TripBasicInfo> findBasicInfo(Long tripId) {
        return tripRepository.findById(tripId)
                .map(trip -> {
                    City city = cityService.getCity(trip.getCityId());
                    return new TripBasicInfo(
                            trip.getPeopleCount(),
                            trip.getStartDate(),
                            trip.getEndDate(),
                            city.getCountryCode().trim(), // CHAR(2)
                            trip.getCityId(),
                            city.getNameKo(),
                            city.getMapProvider().name(), // "KAKAO" / "GOOGLE"
                            trip.getTravelMode().name()); // "TRANSIT_WALK" / "CAR"
                });
    }

    /**
     * 여행 제목 여러 개 (A 알림함 SUP-03-01 문구에 씀). 여행 ID -> 제목.
     * 휴지통 여행도 넣는다(여행 삭제 알림 문구). 영구 삭제된 여행은 줄이 없어서 빠진다.
     * 권한 검사는 부르는 쪽(A)에서 한다. 빈 목록이면 빈 Map
     */
    @Transactional(readOnly = true)
    public Map<Long, String> findTitles(Collection<Long> tripIds) {
        if (tripIds == null || tripIds.isEmpty()) return Map.of();
        Map<Long, String> titles = new HashMap<>();
        for (Trip trip : tripRepository.findAllById(new HashSet<>(tripIds))) {
            titles.put(trip.getTripId(), trip.getTitle());
        }
        return titles;
    }

    /**
     * TRP-02-01 내 여행 목록·검색. 내가 지금 참여 중인 활성 여행만, 10개씩.
     */
    @Transactional(readOnly = true)
    public PageResponse<TripListResponse> getMyTrips(TripSearchRequest req, Long memberId) {
        // 내가 참여 중인 여행 ID와 내 역할 (휴지통 여행도 들어 있음 -> listTrips가 활성만 거른다)
        Map<Long, TripMember.Role> myRoles = participantService.findMyTripRoles(memberId);
        return listTrips(req, myRoles);
    }

    /**
     * TRP-02-02 여행 상세 진입. 열 때마다 참여 관계·여행 상태를 다시 확인한다(목록을 받은 뒤 바뀌었을 수 있음).
     * - 참여 중이 아님(없는 여행·나가기·내보내기) -> RESOURCE_NOT_ACCESSIBLE "이 여행에 더 이상 접근할 수 없어요."
     *   (참여자가 아니면 휴지통인지도 알려 주지 않는다)
     * - 참여 중 + 휴지통 -> 소유자면 TRIP_IN_TRASH(화면은 바로 휴지통으로), 아니면 TRIP_DELETED_BY_OWNER "소유자가 삭제한 여행이에요."
     * - 참여 중 + 활성 -> 통과 (11/30 A와 정함)
     * 상세 안의 저장 같은 동작 권한은 지금처럼 TripAccessChecker로 검사한다.
     */
    @Transactional(readOnly = true)
    public TripDetailResponse getDetail(Long tripId, Long memberId) {
        TripMember.Role myRole = participantService.findRole(tripId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        if (trip.getStatus() == Trip.Status.TRASHED) {
            throw new BusinessException(myRole == TripMember.Role.OWNER
                    ? ErrorCode.TRIP_IN_TRASH
                    : ErrorCode.TRIP_DELETED_BY_OWNER);
        }
        return toDetail(trip, myRole);
    }

    // 여행 화면 위쪽·일차 탭에 쓰는 정보 (상세 진입·정보 수정 응답)
    private TripDetailResponse toDetail(Trip trip, TripMember.Role myRole) {
        City city = cityService.getCity(trip.getCityId());
        List<TripDay> days = tripDayRepository.findByTripIdOrderByDayNoAsc(trip.getTripId());
        // 소유자를 뺀 참여자 수 (A ParticipantService, 탈퇴 처리 중 회원은 빠짐). 삭제 확인 창 문구에 쓴다
        int others = (int) participantService.findParticipants(trip.getTripId()).stream()
                .filter(participant -> participant.role() != TripMember.Role.OWNER)
                .count();
        return TripDetailResponse.of(trip, city, myRole, days, others);
    }

    /**
     * TRP-03-01 여행 정보 수정 - 제목·인원 (기간은 TripPeriodService.changePeriod).
     * 소유자·편집 참여자만. 조회 참여자는 EDIT_PERMISSION_DENIED "편집 권한이 없어요."
     * 성공하면 바뀐 여행 정보를 돌려준다 (화면 위쪽 제목·인원을 바로 바꾸려고).
     */
    @Transactional
    public TripDetailResponse updateInfo(Long tripId, Long memberId, TripUpdateRequest req) {
        // 활성 여행 + 소유자·편집 참여자인지 (휴지통·참여 끝남이면 RESOURCE_NOT_ACCESSIBLE)
        tripAccessChecker.requireEditor(tripId, memberId);
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        boolean peopleChanged = !trip.getPeopleCount().equals(req.peopleCount());
        trip.updateInfo(normalizeTitle(req.title()), req.peopleCount(), memberId);

        if (peopleChanged) {
            // 인원이 바뀌면 D가 같은 트랜잭션에서 인원 곱하기 경비를 다시 계산하고 경비 탭에 알린다 (12/04 D, 계산은 D)
            BudgetService budgetService = budgetServiceProvider.getIfAvailable();
            if (budgetService != null) {
                budgetService.onPeopleCountChanged(tripId, req.peopleCount(), memberId);
            }
        }
        // 다른 참여자 화면의 제목·인원을 바꾸게 (COL-06-01)
        syncService.publishTripChange(tripId, ChangeType.TRIP_INFO, List.of(tripId), memberId);
        return toDetail(trip, tripAccessChecker.requireParticipant(tripId, memberId));
    }

    /**
     * RTE-01-01 기본 이동수단 변경 (C 파트가 서버 안에서 부름, 11/29 C와 정함).
     * 소유자·편집 참여자만. 바로 저장하고 다른 참여자 화면에 TRIP_INFO로 전파한다.
     */
    @Transactional
    public void changeTravelMode(Long tripId, Long memberId, Trip.TravelMode travelMode) {
        tripAccessChecker.requireEditor(tripId, memberId);
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        trip.changeTravelMode(travelMode, memberId);
        syncService.publishTripChange(tripId, ChangeType.TRIP_INFO, List.of(tripId), memberId);
        // 이동수단이 구간 캐시 기준이라 여행 전체 구간을 다시 넘긴다(C가 커밋 뒤 조회, 11/30 C와 정함)
        scheduleServiceProvider.getObject().requestAllSegments(tripId);
    }

    /*
     * TRP-02-01 목록 만들기 (참여 관계를 받은 뒤의 부분. 테스트에서 바로 부르려고 package-private).
     * 활성 여행은 한 회원당 최대 3개(TRP-01-01)라 내 여행을 모두 읽은 뒤 코드에서 거른다.
     * 탭의 '오늘'이 여행마다 도시 시간대에 따라 달라서 DB 쿼리보다 코드에서 거르는 편이 단순하다.
     */
    PageResponse<TripListResponse> listTrips(TripSearchRequest req, Map<Long, TripMember.Role> myRoles) {
        // 1) 조건 검사
        Tab tab = readTab(req.tab());
        String keyword = readKeyword(req.q());
        int page = readPage(req.page());
        // 이어 받기 기준 = 마지막 카드. 그사이 휴지통으로 갔어도 TRIP 행은 남아 있어 기준으로 쓸 수 있다
        Trip after = req.after() == null ? null
                : tripRepository.findById(req.after())
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INPUT));

        // 2) 내 활성 여행 중 탭·검색 조건에 맞는 여행 (만든 시각 최신순 -> 여행 ID 큰 순)
        List<Trip> matched = new ArrayList<>();
        Map<Long, City> cities = new HashMap<>();
        if (!myRoles.isEmpty()) {
            List<Trip> trips = tripRepository.findByTripIdInAndStatusOrderByCreatedAtDescTripIdDesc(
                    myRoles.keySet(), Trip.Status.ACTIVE);
            for (Trip trip : trips) {
                City city = cities.computeIfAbsent(trip.getCityId(), cityService::getCity);
                if (matchesTab(tab, trip, city) && matchesKeyword(keyword, trip, city)) {
                    matched.add(trip);
                }
            }
        }

        // 3) 마지막 카드 다음 것만 남긴다 (그사이 여행이 생기거나 빠져도 같은 카드가 두 번 나오지 않음)
        List<Trip> rest = after == null ? matched
                : matched.stream().filter(trip -> comesAfter(trip, after)).toList();

        // 4) 10개 + 다음이 있는지
        boolean hasNext = rest.size() > LIST_PAGE_SIZE;
        List<TripListResponse> content = rest.stream()
                .limit(LIST_PAGE_SIZE)
                .map(trip -> toListResponse(trip, cities.get(trip.getCityId()), myRoles.get(trip.getTripId())))
                .toList();

        // totalElements = 지금 탭·검색 조건에 맞는 전체 수 (검색 결과 개수 표시용)
        long total = matched.size();
        int totalPages = (int) ((total + LIST_PAGE_SIZE - 1) / LIST_PAGE_SIZE);
        return new PageResponse<>(content, page, LIST_PAGE_SIZE, total, totalPages, hasNext);
    }

    // TRP-02-01 탭 값. 없으면 ALL, 모르는 값이면 INVALID_INPUT
    private Tab readTab(String tab) {
        if (tab == null) {
            return Tab.ALL;
        }
        try {
            return Tab.valueOf(tab);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }

    // TRP-02-01 검색어: 앞뒤 공백 제거 후 1~50자(이모지 1자). 없거나 공백만이면 검색하지 않음(null)
    private String readKeyword(String q) {
        if (q == null || q.isBlank()) {
            return null;
        }
        String keyword = q.strip();
        if (keyword.codePointCount(0, keyword.length()) > KEYWORD_MAX) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return keyword.toLowerCase(Locale.ROOT); // 영문 대소문자 구분 없이 비교
    }

    // 몇 번째 요청인지. 없으면 0, 음수면 INVALID_INPUT
    private int readPage(Integer page) {
        if (page == null) {
            return 0;
        }
        if (page < 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return page;
    }

    /*
     * TRP-02-01 탭 구분. '오늘'은 여행 도시 현지 날짜.
     * 예) 종료일 11/29, 서울은 11/30이지만 호놀룰루는 아직 11/29 -> 호놀룰루 여행은 '다가오는 여행'
     */
    private boolean matchesTab(Tab tab, Trip trip, City city) {
        LocalDate localToday = DateTimeUtil.todayIn(city.getTimezone());
        boolean upcoming = !trip.getEndDate().isBefore(localToday); // 종료일 >= 오늘 (진행 중 포함)
        return switch (tab) {
            case ALL -> true;
            case UPCOMING -> upcoming;
            case PAST -> !upcoming;
        };
    }

    // TRP-02-01 검색: 제목·도시명 한글·영문 중 하나라도 부분 일치 (keyword는 이미 소문자)
    private boolean matchesKeyword(String keyword, Trip trip, City city) {
        if (keyword == null) {
            return true;
        }
        return contains(trip.getTitle(), keyword)
                || contains(city.getNameKo(), keyword)
                || contains(city.getNameEn(), keyword);
    }

    private boolean contains(String text, String lowerKeyword) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(lowerKeyword);
    }

    // 정렬(만든 시각 최신순 -> 여행 ID 큰 순)에서 trip이 마지막 카드(after)보다 뒤에 오는지
    private boolean comesAfter(Trip trip, Trip after) {
        int byTime = trip.getCreatedAt().compareTo(after.getCreatedAt());
        if (byTime != 0) {
            return byTime < 0; // 더 먼저 만든 여행이 뒤에 온다
        }
        return trip.getTripId() < after.getTripId();
    }

    private TripListResponse toListResponse(Trip trip, City city, TripMember.Role myRole) {
        LocalDate localToday = DateTimeUtil.todayIn(city.getTimezone());
        boolean traveling = !trip.getStartDate().isAfter(localToday) && !trip.getEndDate().isBefore(localToday);
        // PUB-02-03 공개 상태는 소유자 카드에만 (참여자에게는 보이지 않음)
        PostShareStatusResponse share = myRole == TripMember.Role.OWNER ? findShareStatus(trip.getTripId()) : null;
        PostShareStatusResponse.Status shareStatus = share == null ? null : share.status();
        Long publicPostId = shareStatus == PostShareStatusResponse.Status.PUBLIC ? share.postId() : null;
        CityResponse cityInfo = CityResponse.from(city); // 나라 코드 다듬기·UTC 차이 계산을 같이 쓴다
        return new TripListResponse(trip.getTripId(), trip.getTitle(), city.getNameKo(),
                trip.getStartDate(), trip.getEndDate(), trip.getPeopleCount(), myRole, traveling,
                shareStatus, publicPostId,
                cityInfo.nameEn(), cityInfo.countryCode(), cityInfo.timezone(), cityInfo.utcOffset());
    }

    // D의 게시 상태 (게시물이 없으면 NONE). D 서비스가 없으면(테스트 등) null
    private PostShareStatusResponse findShareStatus(Long tripId) {
        PublicPostService publicPostService = publicPostServiceProvider.getIfAvailable();
        return publicPostService == null ? null : publicPostService.findShareStatus(tripId);
    }

    /*
     * TRP-01-01 제목 정리: 제어문자(줄바꿈·탭 등) 묶음은 공백 1칸으로 바꾸고 앞뒤 공백을 지운다.
     * 예) "  도쿄\n\n여행 " -> "도쿄 여행"
     */
    static String normalizeTitle(String rawTitle) {
        String title = rawTitle.replaceAll("\\p{Cc}+", " ").strip();
        // 보이지 않는 제어문자만 있던 제목은 지우고 나면 비어 버린다
        if (title.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return title;
    }

    /*
     * TRP-01-01 기간 검사 (TRP-03-03 기간 변경도 같이 씀).
     * - 종료일 >= 시작일 (당일치기 허용)
     * - 일수(종료일 - 시작일 + 1) 1~7일
     * - 시작일: 여행지 현지 오늘 ~ 1년 후(다음 해 같은 날짜).
     *   checkStartRange가 false면 검사하지 않는다 (여행 정보 수정에서 시작일을 안 바꾼 경우, 기준값 '시작일 허용 범위')
     */
    static void validatePeriod(LocalDate startDate, LocalDate endDate, String cityTimezone, boolean checkStartRange) {
        if (endDate.isBefore(startDate)) {
            throw new BusinessException(ErrorCode.TRIP_END_DATE_BEFORE_START);
        }
        long days = ChronoUnit.DAYS.between(startDate, endDate) + 1;
        if (days > MAX_TRIP_DAYS) {
            throw new BusinessException(ErrorCode.TRIP_PERIOD_TOO_LONG);
        }
        if (!checkStartRange) {
            return;
        }
        LocalDate localToday = DateTimeUtil.todayIn(cityTimezone);
        if (startDate.isBefore(localToday) || startDate.isAfter(localToday.plusYears(1))) {
            throw new BusinessException(ErrorCode.TRIP_START_DATE_OUT_OF_RANGE);
        }
    }

    /*
     * TRP-01-01 내가 참여 중인 활성 여행 수 (소유·편집·조회 모두, 휴지통·참여 끝난 여행 제외).
     * TRIP_MEMBER는 A 테이블이라 내 여행 ID 목록은 A의 ParticipantService에서 받는다(휴지통 여행도 들어 있어 활성만 센다).
     * 생성·복원에서는 부르기 전에 participantService.lockForTripCount로 회원 행을 잠근다.
     */
    int countActiveTrips(Long memberId) { // TRP-05-03 복원도 같은 개수 규칙을 써서 package-private
        Set<Long> myTripIds = participantService.findMyTripRoles(memberId).keySet();
        if (myTripIds.isEmpty()) {
            return 0;
        }
        return (int) tripRepository.countByTripIdInAndStatus(myTripIds, Trip.Status.ACTIVE);
    }

    /*
     * TRP-01-03 TRIP 1행 + 일수만큼 TRIP_DAY 저장.
     * 예) 12/20~12/23 -> 1일차 12/20, 2일차 12/21, 3일차 12/22, 4일차 12/23
     * DB 저장이 실패하면 기능정의서 문구(TRIP_CREATE_FAILED)로 바꾼다.
     */
    private Trip saveTripWithDays(String title, Long cityId, LocalDate startDate, LocalDate endDate,
                                  Integer peopleCount, Trip.TravelMode travelMode, Long memberId) {
        try {
            Trip trip = tripRepository.saveAndFlush(
                    Trip.create(title, cityId, startDate, endDate, peopleCount, travelMode, memberId));

            List<TripDay> days = new ArrayList<>();
            int dayNo = 1;
            for (LocalDate date = startDate; !date.isAfter(endDate); date = date.plusDays(1)) {
                days.add(TripDay.of(trip.getTripId(), dayNo, date));
                dayNo++;
            }
            tripDayRepository.saveAllAndFlush(days);
            return trip;
        } catch (DataAccessException e) {
            throw new BusinessException(ErrorCode.TRIP_CREATE_FAILED);
        }
    }
}