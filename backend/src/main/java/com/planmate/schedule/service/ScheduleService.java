package com.planmate.schedule.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.member.service.MemberService;
import com.planmate.notification.entity.Notification;
import com.planmate.notification.service.NotificationService;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.route.dto.RouteSegmentResponse;
import com.planmate.route.service.RouteService;
import com.planmate.route.service.RouteService.SegmentPlace;
import com.planmate.route.service.RouteService.SegmentRequest;
import com.planmate.schedule.dto.ChangedMarksResponse;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.entity.TripCandidate;
import com.planmate.schedule.entity.Visit;
import com.planmate.schedule.entity.VisitMemo;
import com.planmate.schedule.repository.TripCandidateRepository;
import com.planmate.schedule.repository.VisitMemoRepository;
import com.planmate.schedule.repository.VisitRepository;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.entity.TripDay;
import com.planmate.trip.repository.CityRepository;
import com.planmate.trip.repository.TripDayRepository;
import com.planmate.trip.repository.TripRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * SCH-01-01 날짜별 시간표 조회 + 구간 이동시간(C RouteService 연결, RTE-02-01). 약속: contracts/schedule.yaml
 * 여행 전체 일차를 한 번에 준다(최대 7일 x 하루 25개). 날짜 탭을 바꿀 때 서버를 다시 부르지 않는다(해외 여행만 예외, 아래).
 *
 * 구간 = 같은 날 앞 방문 -> 바로 다음 방문 (시간표 순서). 11/30 C와 정한 순서
 * 1) 방문 목록으로 구간 목록을 만든다(장소 = 공동 후보의 제공자·장소 ID·좌표, 출발 일시 = 그날 날짜 + 방문시간 + 체류시간)
 * 2) requestSegments: 24시간 안의 결과가 없는 구간만 C가 따로 조회를 시작한다(트랜잭션 밖이면 바로, 안이면 커밋 뒤)
 * 3) getSegments: 저장된 결과와 '경로 확인 중' 여부. 조회가 끝나면 C가 ROUTE_SEGMENT로 알린다
 * - 24시간 지난 구간은 참여자가 일정 화면을 열 때 자동으로 다시 조회된다((가) 결정, v35 반영 요청함)
 * - 그래서 이 조회는 트랜잭션을 걸지 않는다(걸면 조회 시작이 응답 뒤로 밀려 '경로 확인 중' 대신 '미확인'으로 보임)
 * - 공개 화면(D)은 readStored: 구간 조회를 시작하지 않고 저장된 값만 읽는다(비회원이 열어도 외부 호출 없음, 12/01 D 요청)
 * - 해외(구글) 여행은 구간 결과를 저장할 수 없어서, 일정 화면이 보고 있는 날짜(viewDayNo)의 구간만
 *   C getSegmentsForView로 그때그때 받는다. 다른 날짜·일정 저장 응답·readStored는 getSegments('미확인') 그대로 (12/01 C와 정함)
 */
@Service
@RequiredArgsConstructor
public class ScheduleService {

    private final VisitRepository visitRepository;
    private final VisitMemoRepository visitMemoRepository;
    private final TripCandidateRepository tripCandidateRepository;
    private final TripDayRepository tripDayRepository;
    private final TripRepository tripRepository;
    private final CityRepository cityRepository;
    private final TripAccessChecker tripAccessChecker;
    private final NotificationService notificationService; // 바뀐 항목 점 (A, COL-06-01)
    private final RouteService routeService;
    private final MemberService memberService; // 메모 수정자 닉네임 (A, ACC-05-01)

    /**
     * COL-06-01 바뀐 항목 점: 내가 아직 읽지 않은 일정 변경 알림의 대상 (여행 참여자 모두).
     * 다른 참여자가 일정·메모를 바꾸면 그 방문, 후보를 추가하거나 필수 방문을 바꾸면 그 후보 (A NotificationService가 30일 보관)
     */
    public ChangedMarksResponse getChangedMarks(Long tripId, Long memberId) {
        tripAccessChecker.requireParticipant(tripId, memberId);
        List<Long> visitIds = new ArrayList<>();
        List<Long> candidateIds = new ArrayList<>();
        List<NotificationService.UnreadTarget> unread = notificationService.findUnreadScheduleChanges(memberId, tripId);
        for (NotificationService.UnreadTarget target : unread) {
            if (target.targetType() == Notification.TargetType.VISIT) {
                visitIds.add(target.targetId());
            } else if (target.targetType() == Notification.TargetType.CANDIDATE) {
                candidateIds.add(target.targetId());
            }
        }
        return new ChangedMarksResponse(visitIds.stream().distinct().toList(),
                candidateIds.stream().distinct().toList());
    }

    /**
     * SCH-01-01 시간표 + 구간 이동시간 (여행 참여자 모두, 조회 참여자 포함).
     * viewDayNo = 일정 화면이 보고 있는 일차(해외 여행만 화면이 넘김, 없으면 null).
     * 해외 여행이면 그 일차 구간만 구글 이동시간을 받아 넣는다. 국내 여행은 viewDayNo가 있어도 결과가 같다.
     */
    public TimetableResponse getSchedule(Long tripId, Long memberId, Integer viewDayNo) {
        tripAccessChecker.requireParticipant(tripId, memberId);
        return read(tripId, viewDayNo);
    }

    /**
     * 시간표 + 구간 이동시간 (권한 확인 없음). 일정 저장(ScheduleSaveService)이 저장을 마친 뒤에도 부른다.
     * 바뀐 순서·시간으로 구간을 다시 만들기 때문에, 새로 생긴 구간만 실제 조회가 시작된다(나머지는 C 캐시).
     */
    public TimetableResponse read(Long tripId) {
        return read(tripId, null);
    }

    /**
     * read + 해외 여행이면 viewDayNo 일차 구간만 C getSegmentsForView로 바꿔 넣는다(구글을 그때 부름, 저장 안 함).
     * getSegmentsForView는 구글 응답을 기다리므로 이 메서드는 트랜잭션 밖에서 불러야 한다(지금도 트랜잭션 없음).
     */
    public TimetableResponse read(Long tripId, Integer viewDayNo) {
        Snapshot snapshot = load(tripId);
        List<SegmentRequest> requests = snapshot.segmentRequests();
        List<RouteSegmentResponse> segments = List.of();
        if (!requests.isEmpty()) {
            routeService.requestSegments(tripId, snapshot.travelMode(), requests);
            segments = routeService.getSegments(snapshot.travelMode(), requests);
            if (viewDayNo != null && snapshot.overseas()) {
                segments = withViewDay(snapshot, requests, segments, viewDayNo);
            }
        }
        return snapshot.toResponse(segments);
    }

    /** 보고 있는 일차의 구간 자리만 getSegmentsForView 결과로 바꾼다 (나머지 일차는 그대로) */
    private List<RouteSegmentResponse> withViewDay(Snapshot snapshot, List<SegmentRequest> requests,
                                                   List<RouteSegmentResponse> segments, int viewDayNo) {
        int start = 0;
        for (TripDay day : snapshot.tripDays()) {
            int count = Math.max(snapshot.visitsOf(day).size() - 1, 0);
            if (day.getDayNo() == viewDayNo) {
                if (count == 0) {
                    return segments;
                }
                List<RouteSegmentResponse> view = routeService.getSegmentsForView(snapshot.travelMode(),
                        List.copyOf(requests.subList(start, start + count)));
                List<RouteSegmentResponse> merged = new ArrayList<>(segments);
                for (int i = 0; i < count; i++) {
                    merged.set(start + i, view.get(i));
                }
                return List.copyOf(merged);
            }
            start += count;
        }
        return segments; // 없는 일차: 그대로
    }

    /**
     * 시간표 + 저장된 구간만 (권한 확인 없음, 구간 조회를 시작하지 않음). D 공개 미리보기·공개 상세용.
     * 24시간 지났거나 없는 구간은 그대로 '미확인'. 참여자가 일정 화면을 열면 그때 다시 조회된다.
     */
    public TimetableResponse readStored(Long tripId) {
        Snapshot snapshot = load(tripId);
        List<SegmentRequest> requests = snapshot.segmentRequests();
        List<RouteSegmentResponse> segments = requests.isEmpty() ? List.of()
                : routeService.getSegments(snapshot.travelMode(), requests);
        return snapshot.toResponse(segments);
    }

    /**
     * RTE-01-01 이동수단을 바꾼 뒤: 여행 전체 구간을 다시 넘긴다(이동수단이 캐시 기준이라 새로 조회됨, 11/30 C와 정함).
     * TripService.changeTravelMode가 같은 트랜잭션 안에서 부르고, 실제 조회는 C가 커밋 뒤에 시작한다.
     */
    public void requestAllSegments(Long tripId) {
        Snapshot snapshot = load(tripId);
        List<SegmentRequest> requests = snapshot.segmentRequests();
        if (!requests.isEmpty()) {
            routeService.requestSegments(tripId, snapshot.travelMode(), requests);
        }
    }

    /**
     * RTE-02-01 [다시 조회] (소유자·편집 참여자). 그 방문 -> 같은 날 바로 다음 방문 구간을 C가 다시 조회한다.
     * 바로 '경로 확인 중'을 돌려주고, 조회가 끝나면 C가 ROUTE_SEGMENT로 알린다.
     * 그사이 방문이 지워졌거나 순서가 바뀌어 그 구간이 없으면 RESOURCE_NOT_ACCESSIBLE (화면은 시간표를 다시 받음)
     */
    public RouteSegmentResponse refreshSegment(Long tripId, Long memberId, Long fromVisitId) {
        tripAccessChecker.requireEditor(tripId, memberId);
        Snapshot snapshot = load(tripId);
        SegmentRequest request = snapshot.segmentRequests().stream()
                .filter(segment -> segment.fromVisitId().equals(fromVisitId))
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        return routeService.refresh(tripId, memberId, snapshot.travelMode(), request);
    }

    // ===== 읽기 =====

    private Snapshot load(Long tripId) {
        Trip trip = tripRepository.findById(tripId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        List<TripDay> tripDays = tripDayRepository.findByTripIdOrderByDayNoAsc(tripId);
        List<Visit> visits = visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(tripId);
        Map<Long, TripCandidate> candidates = tripCandidateRepository.findByTripIdOrderByCandidateIdDesc(tripId).stream()
                .collect(Collectors.toMap(TripCandidate::getCandidateId, Function.identity()));
        Map<Long, VisitMemo> memos = visits.isEmpty() ? Map.of()
                : visitMemoRepository.findByVisitIdIn(visits.stream().map(Visit::getVisitId).toList()).stream()
                        .collect(Collectors.toMap(VisitMemo::getVisitId, Function.identity()));
        // 방문 항목은 일차 -> 방문시간 -> 방문 항목 ID 순서 (목록 순서 유지)
        Map<Integer, List<Visit>> byDay = visits.stream().collect(Collectors.groupingBy(Visit::getDayNo));
        // 메모 수정자 닉네임 (없는 키 = 탈퇴 처리 중 등 -> 화면 "탈퇴한 회원")
        Map<Long, String> nicknames = memos.isEmpty() ? Map.of()
                : memberService.findNicknames(memos.values().stream().map(VisitMemo::getUpdatedBy).toList());
        // 도시 시간대(해외 대중교통 출발 시각용)·국내/해외 구분. 도시가 없으면 시간대 없음·국내처럼 둔다
        City city = trip.getCityId() == null ? null : cityRepository.findById(trip.getCityId()).orElse(null);
        String timezone = city == null ? null : city.getTimezone();
        boolean overseas = city != null && city.getMapProvider() == City.MapProvider.GOOGLE;
        return new Snapshot(tripId, trip.getTravelMode(), timezone, overseas, tripDays, byDay, candidates, memos,
                nicknames);
    }

    /** 한 번 읽은 시간표 재료 */
    private record Snapshot(Long tripId, Trip.TravelMode travelMode, String timezone, boolean overseas,
                            List<TripDay> tripDays, Map<Integer, List<Visit>> byDay,
                            Map<Long, TripCandidate> candidates, Map<Long, VisitMemo> memos,
                            Map<Long, String> nicknames) {

        List<Visit> visitsOf(TripDay day) {
            return byDay.getOrDefault(day.getDayNo(), List.of());
        }

        /** 여행 전체 구간 (일차 순서 -> 그날 방문 순서). 같은 날 앞 방문 -> 바로 다음 방문 */
        List<SegmentRequest> segmentRequests() {
            List<SegmentRequest> requests = new ArrayList<>();
            for (TripDay day : tripDays) {
                List<Visit> visits = visitsOf(day);
                for (int i = 0; i + 1 < visits.size(); i++) {
                    requests.add(segmentOf(day.getDayDate(), visits.get(i), visits.get(i + 1)));
                }
            }
            return requests;
        }

        private SegmentRequest segmentOf(LocalDate date, Visit from, Visit to) {
            // 출발 일시 = 그날 날짜 + 앞 방문의 종료시각 (자정을 넘으면 다음 날), 도시 시간대 기준
            LocalDateTime departAt = date.atTime(DateTimeUtil.parseHhMm(from.getStartTime()))
                    .plusMinutes(from.getStayMinutes());
            return new SegmentRequest(from.getVisitId(), to.getVisitId(),
                    placeOf(candidates.get(from.getCandidateId())), placeOf(candidates.get(to.getCandidateId())), departAt,
                    timezone);
        }

        private static SegmentPlace placeOf(TripCandidate candidate) {
            if (candidate == null) {
                return null; // C가 '미확인'으로 돌려줌
            }
            return new SegmentPlace(PlaceResponse.Provider.valueOf(candidate.getProvider()), candidate.getPlaceId(),
                    candidate.getLat(), candidate.getLng());
        }

        /** segments는 segmentRequests() 순서 그대로 (일차별로 방문 수 - 1개씩 나눠 담는다) */
        TimetableResponse toResponse(List<RouteSegmentResponse> segments) {
            List<TimetableResponse.Day> days = new ArrayList<>(tripDays.size());
            int next = 0;
            for (TripDay day : tripDays) {
                List<Visit> visits = visitsOf(day);
                int count = Math.max(visits.size() - 1, 0);
                List<RouteSegmentResponse> daySegments = segments.isEmpty() ? List.of()
                        : List.copyOf(segments.subList(next, next + count));
                next += count;
                List<TimetableResponse.VisitItem> items = visits.stream()
                        .map(visit -> toItem(visit, candidates.get(visit.getCandidateId()),
                                memos.get(visit.getVisitId()), nicknames))
                        .toList();
                days.add(new TimetableResponse.Day(day.getDayNo(), day.getDayDate(), items, daySegments));
            }
            return new TimetableResponse(tripId, List.copyOf(days));
        }
    }

    private static TimetableResponse.VisitItem toItem(Visit visit, TripCandidate candidate, VisitMemo memo,
                                                      Map<Long, String> nicknames) {
        return new TimetableResponse.VisitItem(visit.getVisitId(), visit.getCandidateId(), visit.getStartTime(),
                visit.getStayMinutes(), visit.getPinType(), visit.getVersion(), toPlace(candidate),
                toMemo(memo, nicknames));
    }

    // 방문 항목은 후보가 있어야 만들 수 있고 후보를 지우면 방문도 지워지므로(CASCADE) 후보는 항상 있다
    private static TimetableResponse.Place toPlace(TripCandidate candidate) {
        if (candidate == null) {
            return null;
        }
        return new TimetableResponse.Place(
                PlaceResponse.Provider.valueOf(candidate.getProvider()), candidate.getPlaceId(),
                candidate.getPlaceName(), candidate.getAddress(), candidate.getLat(), candidate.getLng(),
                candidate.getCategory() == null ? null : PlaceResponse.Category.valueOf(candidate.getCategory()),
                candidate.getRequired());
    }

    private static TimetableResponse.Memo toMemo(VisitMemo memo, Map<Long, String> nicknames) {
        if (memo == null) {
            return null;
        }
        String nickname = memo.getUpdatedBy() == null ? null : nicknames.get(memo.getUpdatedBy());
        return new TimetableResponse.Memo(memo.getContent(), memo.getUpdatedBy(), nickname, memo.getUpdatedAt(),
                memo.getVersion());
    }
}
