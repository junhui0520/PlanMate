package com.planmate.trip.service;

import com.planmate.checklist.dto.ChecklistResponse;
import com.planmate.checklist.service.ChecklistService;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.service.ParticipantService;
import com.planmate.schedule.repository.TripCandidateRepository;
import com.planmate.schedule.repository.VisitRepository;
import com.planmate.trip.dto.MainResponse;
import com.planmate.trip.dto.MainResponse.UpcomingTrip;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.repository.TripRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;

/**
 * 메인 화면 데이터 (TRP-02-03). 회원의 다가오는 여행 1개를 고른다.
 * 커뮤니티 인기 여행 3개는 D의 공개 목록 API(좋아요순)를 화면이 직접 부른다(같은 카드 모양, PUB-03-01).
 */
@Service
@RequiredArgsConstructor
public class MainService {

    private final TripRepository tripRepository;
    private final CityService cityService;
    private final ParticipantService participantService; // TRIP_MEMBER(A 테이블)는 이 서비스로만 읽는다
    private final VisitRepository visitRepository;
    private final TripCandidateRepository tripCandidateRepository;
    private final ChecklistService checklistService; // 공동 체크리스트 완료 수 (D, SUP-02-01)

    /** TRP-02-03 회원 메인. 다가오는 여행이 없으면 upcomingTrip = null */
    @Transactional(readOnly = true)
    public MainResponse getMain(Long memberId) {
        // 내가 참여 중인 여행 ID와 내 역할 (휴지통 여행도 들어 있음 -> findUpcoming이 활성만 거른다)
        Map<Long, TripMember.Role> myRoles = participantService.findMyTripRoles(memberId);
        return new MainResponse(findUpcoming(myRoles));
    }

    /*
     * TRP-02-03 다가오는 여행: 참여 중인 활성 여행 중 종료일 >= 여행 도시 현지 오늘인 여행에서 시작일이 가장 가까운 1개
     * (TRP-02-01 '다가오는 여행' 탭 규칙과 같음). 시작일이 같을 때는 기능정의서에 없어서 여행 ID가 작은 쪽(먼저 만든 여행)으로 둔다.
     * 참여 관계를 받은 뒤의 부분이라 테스트에서 바로 부르려고 package-private.
     */
    UpcomingTrip findUpcoming(Map<Long, TripMember.Role> myRoles) {
        if (myRoles.isEmpty()) {
            return null;
        }
        Map<Long, City> cities = new HashMap<>();
        return tripRepository.findByTripIdInAndStatusOrderByCreatedAtDescTripIdDesc(myRoles.keySet(), Trip.Status.ACTIVE)
                .stream()
                .filter(trip -> {
                    City city = cities.computeIfAbsent(trip.getCityId(), cityService::getCity);
                    return !trip.getEndDate().isBefore(DateTimeUtil.todayIn(city.getTimezone())); // 종료일 >= 오늘
                })
                .min(Comparator.comparing(Trip::getStartDate).thenComparing(Trip::getTripId))
                .map(trip -> toUpcoming(trip, cities.get(trip.getCityId()), myRoles.get(trip.getTripId())))
                .orElse(null);
    }

    private UpcomingTrip toUpcoming(Trip trip, City city, TripMember.Role myRole) {
        LocalDate localToday = DateTimeUtil.todayIn(city.getTimezone());
        boolean traveling = !trip.getStartDate().isAfter(localToday); // 종료일 >= 오늘은 위에서 걸렀음
        Integer daysLeft = traveling ? null : (int) ChronoUnit.DAYS.between(localToday, trip.getStartDate());
        // 공동 체크리스트 "완료 n / 전체 n" (D countSharedProgress: 편집 참여자 모두 체크한 항목이 완료)
        ChecklistResponse.Progress progress = checklistService.countSharedProgress(trip.getTripId());
        return new UpcomingTrip(trip.getTripId(), trip.getTitle(), city.getNameKo(), city.getNameEn(),
                city.getCountryCode(), trip.getStartDate(),
                trip.getEndDate(), trip.getPeopleCount(), myRole, traveling, daysLeft,
                // "일정 n곳 · 후보 n곳". 일정은 방문 항목 수(같은 장소를 두 번 방문하면 2) - 기능정의서에 세는 법이 없어 행 수로 둠
                (int) visitRepository.countByTripId(trip.getTripId()),
                (int) tripCandidateRepository.countByTripId(trip.getTripId()),
                progress.done(), progress.total());
    }
}
