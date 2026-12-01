package com.planmate.community.service;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.planmate.common.util.DateTimeUtil;
import com.planmate.community.dto.PostDetailResponse.PublicDay;
import com.planmate.community.dto.PostDetailResponse.PublicPlace;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.place.service.PlaceDetailService;
import com.planmate.route.dto.RouteSegmentResponse;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.service.ScheduleService;

import lombok.RequiredArgsConstructor;

/**
 * 원래 여행의 현재 시간표(B ScheduleService.readStored)에서 공개 허용 값만 골라 담는다 (PUB-01-02·PUB-04-01).
 * 공개 일정은 따로 복사해 두지 않고 볼 때마다 원래 여행에서 읽는다(PUB-01-03).
 * - 담는 값: N일차·순서·장소명·카테고리·좌표·방문시간·종료시간·체류시간·숙소 여부·장소 키("provider:placeId"),
 *   다음 장소까지 구간(이동수단·이동시간·거리·대중교통 안내·출처·예상 여부)
 * - 빼는 값: 실제 날짜·메모·필수 방문·고정 상태·버전·후보 ID·구간 요금 (칸 자체가 없거나 비움)
 * 구글 장소는 이름·카테고리를 저장하지 않으므로(V05) C의 PlaceDetailService로 다시 받는다. 받지 못한 장소는 이름이 null.
 * 구간은 B 시간표의 segments를 C의 forPublic()으로 요금을 빼서 담는다(R11, RTE-02-02). 다시 조회 기능은 없다.
 * 공개 화면은 저장된 구간만 읽는다(readStored): 공개 화면을 열어도 경로 조회를 시작하지 않는다.
 * 24시간 지났거나 없는 구간은 '이동시간 미확인'으로 보이고, 참여자가 일정 화면을 열 때 다시 조회된다.
 */
@Service
@RequiredArgsConstructor
public class PublicScheduleReader {

    private static final int MINUTES_PER_DAY = 24 * 60;

    private final ScheduleService scheduleService; // B: 저장된 시간표 (권한 검사 없음)
    private final PlaceDetailService placeDetailService; // C: 구글 장소 다시 조회

    /**
     * 원래 여행의 시간표 + 저장된 구간 (B readStored, 경로 조회를 시작하지 않음).
     * 공개 미리보기·게시 확인·공개 상세·복제가 공통으로 읽는다. 권한 검사는 부르는 쪽에서 한다
     */
    public TimetableResponse readTimetable(Long tripId) {
        return scheduleService.readStored(tripId);
    }

    /** PUB-01-02 공개할 일정이 있는지: 방문 항목이 하나라도 있으면 true */
    public static boolean hasVisits(TimetableResponse timetable) {
        return timetable.days().stream().anyMatch(day -> !day.visits().isEmpty());
    }

    /** 원래 여행의 공개 일정 (N일차 순서, 방문 없는 날도 빈 목록으로 포함) */
    public List<PublicDay> read(Long tripId) {
        return toPublic(readTimetable(tripId));
    }

    /** 시간표 → 공개 일정. 구글 장소는 이름·카테고리를 C에서 한 번에 다시 받는다 */
    public List<PublicDay> toPublic(TimetableResponse timetable) {
        Map<String, PlaceResponse> googlePlaces = fetchGooglePlaces(timetable);
        List<PublicDay> days = new ArrayList<>(timetable.days().size());
        for (TimetableResponse.Day day : timetable.days()) {
            Map<Long, RouteSegmentResponse> segmentFrom = segmentsByFromVisit(day);
            List<PublicPlace> places = new ArrayList<>(day.visits().size());
            int order = 1;
            for (TimetableResponse.VisitItem visit : day.visits()) {
                places.add(toPlace(order++, visit, googlePlaces, segmentFrom.get(visit.visitId())));
            }
            days.add(new PublicDay(day.dayNo(), List.copyOf(places)));
        }
        return List.copyOf(days);
    }

    // 방문 하나 → 공개 장소 카드 (메모·필수 방문·고정은 담지 않음)
    private static PublicPlace toPlace(int order, TimetableResponse.VisitItem visit, Map<String, PlaceResponse> googlePlaces,
            RouteSegmentResponse segmentToNext) {
        TimetableResponse.Place place = visit.place();
        String name = null;
        PlaceResponse.Category category = null;
        String placeKey = null;
        if (place != null) {
            placeKey = placeKey(place.provider(), place.placeId());
            name = place.placeName();
            category = place.category();
            if (place.provider() == PlaceResponse.Provider.GOOGLE) {
                PlaceResponse fetched = googlePlaces.get(place.placeId());
                name = fetched == null ? null : fetched.placeName();
                category = fetched == null ? null : fetched.category();
            }
        }
        return new PublicPlace(order, name, category == null ? null : category.name(), visit.startTime(),
                endTime(visit.startTime(), visit.stayMinutes()), visit.stayMinutes(),
                category == PlaceResponse.Category.LODGING,
                place == null ? null : place.lat(), place == null ? null : place.lng(), segmentToNext, placeKey);
    }

    /**
     * 그날 구간을 출발 방문 ID로 찾게 정리한다. 요금은 이 자리에서 뺀다(forPublic, R11).
     * B는 segments[i] = visits[i] -> visits[i+1]로 주지만, 순서에 기대지 않고 fromVisitId로 맞춘다.
     */
    private static Map<Long, RouteSegmentResponse> segmentsByFromVisit(TimetableResponse.Day day) {
        Map<Long, RouteSegmentResponse> result = new HashMap<>();
        if (day.segments() == null) {
            return result;
        }
        for (RouteSegmentResponse segment : day.segments()) {
            if (segment != null && segment.fromVisitId() != null) {
                result.put(segment.fromVisitId(), segment.forPublic());
            }
        }
        return result;
    }

    /** PUB-04-02 지도 핀 장소 키 "provider:placeId" (예: "GOOGLE:장소ID"). 같은 장소를 핀 하나로 묶을 때 쓴다 */
    static String placeKey(PlaceResponse.Provider provider, String placeId) {
        return provider == null || placeId == null ? null : provider.name() + ":" + placeId;
    }

    // 종료시간 = 방문시간 + 체류시간 ("HH:mm", 자정을 넘으면 다음 날 시각 그대로 예: 23:30 + 60분 → 00:30)
    static String endTime(String startTime, Integer stayMinutes) {
        if (startTime == null || stayMinutes == null || !DateTimeUtil.isValidHhMm(startTime)) {
            return null;
        }
        LocalTime start = DateTimeUtil.parseHhMm(startTime);
        int end = (start.getHour() * 60 + start.getMinute() + stayMinutes) % MINUTES_PER_DAY;
        return DateTimeUtil.formatHhMm(LocalTime.of(end / 60, end % 60));
    }

    // 시간표 안 구글 장소 ID (같은 장소는 한 번만, 최대 C 한도까지) → C에서 다시 받은 장소
    private Map<String, PlaceResponse> fetchGooglePlaces(TimetableResponse timetable) {
        Set<String> ids = new LinkedHashSet<>();
        timetable.days().forEach(day -> day.visits().forEach(visit -> {
            TimetableResponse.Place place = visit.place();
            if (place != null && place.provider() == PlaceResponse.Provider.GOOGLE && place.placeId() != null) {
                ids.add(place.placeId());
            }
        }));
        if (ids.isEmpty()) {
            return Map.of(); // 국내(카카오) 여행은 구글을 부르지 않음
        }
        // 공동 후보가 여행당 최대 100개라 넘지 않지만, 넘으면 앞에서부터 한도까지만(나머지는 이름 없음)
        List<String> lookup = ids.stream().limit(PlaceDetailService.MAX_GOOGLE_LOOKUP).toList();
        List<PlaceResponse> places = placeDetailService.getGooglePlaces(lookup);
        Map<String, PlaceResponse> byId = new HashMap<>();
        for (int i = 0; i < lookup.size() && i < places.size(); i++) {
            byId.put(lookup.get(i), places.get(i));
        }
        return byId;
    }
}
