package com.planmate.schedule.service;

import com.planmate.common.security.TripAccessChecker;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.entity.TripCandidate;
import com.planmate.schedule.entity.Visit;
import com.planmate.schedule.entity.VisitMemo;
import com.planmate.schedule.repository.TripCandidateRepository;
import com.planmate.schedule.repository.VisitMemoRepository;
import com.planmate.schedule.repository.VisitRepository;
import com.planmate.trip.entity.TripDay;
import com.planmate.trip.repository.TripDayRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * SCH-01-01 날짜별 시간표 조회. 약속: contracts/schedule.yaml
 * 여행 전체 일차를 한 번에 준다(최대 7일 x 하루 25개). 날짜 탭을 바꿀 때 서버를 다시 부르지 않는다.
 *
 * TODO(B, C RouteService 합친 뒤): 구간 이동시간 넣기. 11/30 C와 정한 순서
 *   - 이 조회는 트랜잭션 밖에서: 참여자 확인 -> 방문 목록 -> requestSegments(만료·없는 구간만 조회 시작) -> getSegments('경로 확인 중' 포함)
 *   - 24시간 지난 구간은 참여자가 일정 화면을 열 때 자동으로 다시 조회한다((가) 결정, v35 반영 요청함)
 * TODO(D에 제공): 공개 화면·복제용 시간표 읽기(메모 제외)는 D와 모양을 맞춘 뒤 더한다
 */
@Service
@RequiredArgsConstructor
public class ScheduleService {

    private final VisitRepository visitRepository;
    private final VisitMemoRepository visitMemoRepository;
    private final TripCandidateRepository tripCandidateRepository;
    private final TripDayRepository tripDayRepository;
    private final TripAccessChecker tripAccessChecker;

    /** SCH-01-01 시간표 (여행 참여자 모두, 조회 참여자 포함) */
    @Transactional(readOnly = true)
    public TimetableResponse getSchedule(Long tripId, Long memberId) {
        tripAccessChecker.requireParticipant(tripId, memberId);
        return read(tripId);
    }

    /**
     * 시간표 만들기 (권한 확인 없음). 일정 저장(ScheduleSaveService)이 저장한 뒤 최신 시간표를 돌려줄 때 같은 트랜잭션에서 부른다.
     * 방문 항목은 일차 -> 방문시간 -> 방문 항목 ID 순서(같은 방문시간이면 먼저 추가된 것이 앞).
     */
    public TimetableResponse read(Long tripId) {
        List<TripDay> tripDays = tripDayRepository.findByTripIdOrderByDayNoAsc(tripId);
        List<Visit> visits = visitRepository.findByTripIdOrderByDayNoAscStartTimeAscVisitIdAsc(tripId);
        Map<Long, TripCandidate> candidates = tripCandidateRepository.findByTripIdOrderByCandidateIdDesc(tripId).stream()
                .collect(Collectors.toMap(TripCandidate::getCandidateId, Function.identity()));
        Map<Long, VisitMemo> memos = visits.isEmpty() ? Map.of()
                : visitMemoRepository.findByVisitIdIn(visits.stream().map(Visit::getVisitId).toList()).stream()
                        .collect(Collectors.toMap(VisitMemo::getVisitId, Function.identity()));

        Map<Integer, List<Visit>> byDay = visits.stream()
                .collect(Collectors.groupingBy(Visit::getDayNo, Collectors.toList())); // 목록 순서 유지
        List<TimetableResponse.Day> days = new ArrayList<>(tripDays.size());
        for (TripDay day : tripDays) {
            List<TimetableResponse.VisitItem> items = byDay.getOrDefault(day.getDayNo(), List.of()).stream()
                    .map(visit -> toItem(visit, candidates.get(visit.getCandidateId()), memos.get(visit.getVisitId())))
                    .toList();
            days.add(new TimetableResponse.Day(day.getDayNo(), day.getDayDate(), items));
        }
        return new TimetableResponse(tripId, List.copyOf(days));
    }

    private static TimetableResponse.VisitItem toItem(Visit visit, TripCandidate candidate, VisitMemo memo) {
        return new TimetableResponse.VisitItem(visit.getVisitId(), visit.getCandidateId(), visit.getStartTime(),
                visit.getStayMinutes(), visit.getPinType(), visit.getVersion(), toPlace(candidate), toMemo(memo));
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

    private static TimetableResponse.Memo toMemo(VisitMemo memo) {
        if (memo == null) {
            return null;
        }
        return new TimetableResponse.Memo(memo.getContent(), memo.getUpdatedBy(), memo.getUpdatedAt(), memo.getVersion());
    }
}
