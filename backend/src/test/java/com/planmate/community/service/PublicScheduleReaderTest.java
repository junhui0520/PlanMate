package com.planmate.community.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.planmate.community.dto.PostDetailResponse.PublicDay;
import com.planmate.community.dto.PostDetailResponse.PublicPlace;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.place.service.PlaceDetailService;
import com.planmate.route.dto.RouteSegmentResponse;
import com.planmate.route.entity.RouteSegment;
import com.planmate.schedule.dto.TimetableResponse;
import com.planmate.schedule.entity.Visit;
import com.planmate.schedule.service.ScheduleService;

/**
 * PUB-01-02·PUB-04-01·02 공개 일정: B 시간표에서 공개 허용 값만 고르는지. B 시간표·C 장소 다시 조회는 가짜(Mock).
 */
class PublicScheduleReaderTest {

    private static final Long TRIP = 50L;

    private ScheduleService scheduleService;
    private PlaceDetailService placeDetail;
    private PublicScheduleReader reader;

    @BeforeEach
    void setUp() {
        scheduleService = mock(ScheduleService.class);
        placeDetail = mock(PlaceDetailService.class);
        reader = new PublicScheduleReader(scheduleService, placeDetail);
    }

    private static TimetableResponse.VisitItem visit(Long id, String start, int stay, TimetableResponse.Place place) {
        // 메모·고정·필수 방문이 있는 방문 (공개 일정에 나오면 안 됨)
        return new TimetableResponse.VisitItem(id, id + 100, start, stay, Visit.PinType.TIME, 2, place,
                new TimetableResponse.Memo("비밀 메모", 9L, LocalDateTime.of(2026, 11, 1, 9, 0), 1));
    }

    private static TimetableResponse.Place kakao(String id, String name, PlaceResponse.Category category) {
        return new TimetableResponse.Place(PlaceResponse.Provider.KAKAO, id, name, "서울 어딘가",
                new BigDecimal("37.5"), new BigDecimal("127.0"), category, true);
    }

    private static TimetableResponse.Place google(String id) {
        return new TimetableResponse.Place(PlaceResponse.Provider.GOOGLE, id, null, null,
                new BigDecimal("35.6"), new BigDecimal("139.7"), null, false);
    }

    private static PlaceResponse fetched(String id, String name, PlaceResponse.Category category) {
        return new PlaceResponse(PlaceResponse.Provider.GOOGLE, id, name, null, null, null, category,
                LocalDateTime.of(2026, 11, 30, 9, 0));
    }

    @Test
    void 공개_값만_담고_순서는_그날_1부터() {
        when(scheduleService.readStored(TRIP)).thenReturn(new TimetableResponse(TRIP, List.of(
                new TimetableResponse.Day(1, LocalDate.of(2026, 11, 20), List.of(
                        visit(1L, "09:00", 60, kakao("k1", "경복궁", PlaceResponse.Category.ATTRACTION)),
                        visit(2L, "21:00", 720, kakao("k2", "호텔", PlaceResponse.Category.LODGING)))),
                new TimetableResponse.Day(2, LocalDate.of(2026, 11, 21), List.of()))));

        List<PublicDay> days = reader.read(TRIP);

        assertEquals(2, days.size());
        assertEquals(2, days.get(1).dayNo());
        assertTrue(days.get(1).places().isEmpty()); // 방문 없는 날도 빈 목록으로
        PublicPlace first = days.get(0).places().get(0);
        assertEquals(1, first.order());
        assertEquals("경복궁", first.name());
        assertEquals("ATTRACTION", first.category());
        assertEquals("09:00", first.startTime());
        assertEquals("10:00", first.endTime());
        assertEquals(60, first.stayMinutes());
        assertFalse(first.lodging());
        assertEquals(new BigDecimal("37.5"), first.lat());
        assertEquals("KAKAO:k1", first.placeKey());
        assertNull(first.segmentToNext()); // 가짜 B 시간표에 구간이 없음
        PublicPlace hotel = days.get(0).places().get(1);
        assertEquals(2, hotel.order());
        assertTrue(hotel.lodging()); // 숙소도 공개
        assertEquals("09:00", hotel.endTime()); // 자정을 넘으면 다음 날 시각 그대로
        verify(placeDetail, never()).getGooglePlaces(any()); // 국내 여행은 구글을 부르지 않음
    }

    @Test
    void 구글_장소는_C에서_이름_카테고리를_다시_받고_같은_장소는_한_번만() {
        when(scheduleService.readStored(TRIP)).thenReturn(new TimetableResponse(TRIP, List.of(
                new TimetableResponse.Day(1, LocalDate.of(2026, 11, 20), List.of(
                        visit(1L, "09:00", 60, google("g1")), visit(2L, "11:00", 60, google("g2")))),
                new TimetableResponse.Day(2, LocalDate.of(2026, 11, 21), List.of(visit(3L, "10:00", 30, google("g1")))))));
        when(placeDetail.getGooglePlaces(List.of("g1", "g2"))).thenReturn(List.of(
                fetched("g1", "센소지", PlaceResponse.Category.ATTRACTION),
                new PlaceResponse(PlaceResponse.Provider.GOOGLE, "g2", null, null, null, null, null, null))); // 못 받음

        List<PublicDay> days = reader.read(TRIP);

        verify(placeDetail).getGooglePlaces(List.of("g1", "g2"));
        assertEquals("센소지", days.get(0).places().get(0).name());
        assertEquals("ATTRACTION", days.get(0).places().get(0).category());
        assertEquals("GOOGLE:g1", days.get(0).places().get(0).placeKey());
        assertNull(days.get(0).places().get(1).name()); // 받지 못한 장소는 이름 없음 (화면이 안내)
        assertEquals(new BigDecimal("35.6"), days.get(0).places().get(1).lat()); // 좌표는 저장값
        assertEquals("센소지", days.get(1).places().get(0).name());
    }

    @Test
    void 방문이_하나라도_있어야_공개할_일정이_있다() {
        TimetableResponse empty = new TimetableResponse(TRIP, List.of(
                new TimetableResponse.Day(1, LocalDate.of(2026, 11, 20), List.of())));
        TimetableResponse one = new TimetableResponse(TRIP, List.of(
                new TimetableResponse.Day(1, LocalDate.of(2026, 11, 20), List.of()),
                new TimetableResponse.Day(2, LocalDate.of(2026, 11, 21), List.of(visit(1L, "09:00", 60, google("g1"))))));

        assertFalse(PublicScheduleReader.hasVisits(empty));
        assertTrue(PublicScheduleReader.hasVisits(one));
    }

    @Test
    void 종료시간_계산() {
        assertEquals("12:30", PublicScheduleReader.endTime("11:45", 45));
        assertEquals("00:30", PublicScheduleReader.endTime("23:30", 60));
        assertNull(PublicScheduleReader.endTime(null, 60));
        assertNull(PublicScheduleReader.endTime("09:00", null));
    }

    @Test
    void 구간은_다음_장소_카드에_붙고_요금은_뺀다() {
        RouteSegmentResponse segment = new RouteSegmentResponse(1L, 2L, RouteSegment.Provider.KAKAO, "k1", "k2",
                RouteSegment.TravelMode.TRANSIT_WALK, RouteSegmentResponse.Status.CONFIRMED, 25, 3200L,
                List.of(new RouteSegmentResponse.LatLng(new BigDecimal("37.5"), new BigDecimal("127.0"))),
                "버스 76 → 지하철 신분당선 · 환승 1회", new BigDecimal("1500"), "KRW", RouteSegment.FareBasis.PER_PERSON,
                RouteSegment.Source.KAKAO, LocalDateTime.of(2026, 12, 1, 9, 0), false);
        when(scheduleService.readStored(TRIP)).thenReturn(new TimetableResponse(TRIP, List.of(
                new TimetableResponse.Day(1, LocalDate.of(2026, 11, 20), List.of(
                        visit(1L, "09:00", 60, kakao("k1", "경복궁", PlaceResponse.Category.ATTRACTION)),
                        visit(2L, "11:00", 60, kakao("k2", "광화문", PlaceResponse.Category.ATTRACTION))),
                        List.of(segment)))));

        List<PublicPlace> places = reader.read(TRIP).get(0).places();

        RouteSegmentResponse first = places.get(0).segmentToNext();
        assertEquals(25, first.durationMin());
        assertEquals(3200L, first.distanceM());
        assertEquals("버스 76 → 지하철 신분당선 · 환승 1회", first.transitSummary());
        assertEquals(RouteSegment.Source.KAKAO, first.source()); // 출처 표시용
        assertNull(first.fareAmount()); // 요금 칸은 비움 (R11)
        assertNull(first.fareCurrency());
        assertNull(first.fareBasis());
        assertNull(places.get(1).segmentToNext()); // 그날 마지막 장소
    }

    @Test
    void 공개_화면은_저장된_구간만_읽고_경로_조회를_시작하지_않는다() {
        when(scheduleService.readStored(TRIP)).thenReturn(new TimetableResponse(TRIP, List.of()));

        reader.read(TRIP);
        reader.readTimetable(TRIP);

        verify(scheduleService, times(2)).readStored(TRIP);
        verify(scheduleService, never()).read(any()); // read는 24시간 지난 구간 조회를 시작함
    }
}
