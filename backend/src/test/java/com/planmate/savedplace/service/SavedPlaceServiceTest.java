package com.planmate.savedplace.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.LongStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.test.util.ReflectionTestUtils;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.place.service.PlaceDetailService;
import com.planmate.place.service.PlaceSearchService;
import com.planmate.savedplace.dto.SavedPlaceRequest;
import com.planmate.savedplace.dto.SavedPlaceResponse;
import com.planmate.savedplace.entity.SavedPlace;
import com.planmate.savedplace.repository.SavedPlaceRepository;
import com.planmate.trip.dto.CityResponse;
import com.planmate.trip.dto.TripBasicInfo;
import com.planmate.trip.entity.City;
import com.planmate.trip.service.CityService;
import com.planmate.trip.service.TripService;

/**
 * PLC-04-01 즐겨찾기 저장·삭제, PLC-04-02 보관함 목록 서버 확인. DB·A 체커·B·C는 가짜(Mock).
 */
class SavedPlaceServiceTest {

    private static final Long ME = 1L;
    private static final Long TRIP = 7L;

    private SavedPlaceRepository repo;
    private AccountStatusChecker account;
    private TripAccessChecker tripAccess;
    private TripService tripService;
    private PlaceDetailService placeDetail;
    private CityService cityService;
    private SavedPlaceService service;

    @BeforeEach
    void setUp() {
        repo = mock(SavedPlaceRepository.class);
        account = mock(AccountStatusChecker.class);
        tripAccess = mock(TripAccessChecker.class);
        tripService = mock(TripService.class);
        placeDetail = mock(PlaceDetailService.class);
        when(account.requireLoginMemberId()).thenReturn(ME);
        when(repo.findByMemberIdAndProviderAndPlaceId(any(), any(), any())).thenReturn(Optional.empty());
        when(repo.saveAndFlush(any())).thenAnswer(inv -> {
            SavedPlace s = inv.getArgument(0);
            ReflectionTestUtils.setField(s, "savedId", 100L);
            return s;
        });
        cityService = mock(CityService.class);
        // C의 100km 계산은 진짜 함수 그대로 (외부 호출이 없어 다른 의존성은 쓰지 않음)
        PlaceSearchService placeSearch = new PlaceSearchService(null, null, null, null);
        service = new SavedPlaceService(repo, account, tripAccess, tripService, placeDetail, cityService, placeSearch);
    }

    private static SavedPlaceRequest kakaoReq(String placeId, String name) {
        return new SavedPlaceRequest(Provider.KAKAO, placeId, name, "서울 마포구", Category.CAFE,
                new BigDecimal("37.55"), new BigDecimal("126.92"));
    }

    private static SavedPlaceRequest googleReq(String placeId) {
        return new SavedPlaceRequest(Provider.GOOGLE, placeId, "Tokyo Tower", "Minato", Category.ATTRACTION,
                new BigDecimal("35.65"), new BigDecimal("139.74"));
    }

    // 보관 장소 한 개 (savedId가 클수록 늦게 담음)
    private static SavedPlace kakao(long savedId, String name) {
        SavedPlace s = SavedPlace.kakao(ME, "K" + savedId, name, "서울", "CAFE",
                new BigDecimal("37.5"), new BigDecimal("127.0"));
        ReflectionTestUtils.setField(s, "savedId", savedId);
        ReflectionTestUtils.setField(s, "savedAt", LocalDateTime.of(2026, 12, 1, 0, 0).plusMinutes(savedId));
        return s;
    }

    private static SavedPlace google(long savedId) {
        SavedPlace s = SavedPlace.google(ME, "G" + savedId, new BigDecimal("21.02"), new BigDecimal("105.85"));
        ReflectionTestUtils.setField(s, "savedId", savedId);
        ReflectionTestUtils.setField(s, "savedAt", LocalDateTime.of(2026, 12, 1, 0, 0).plusMinutes(savedId));
        return s;
    }

    private static void assertCode(ErrorCode code, Runnable r) {
        BusinessException e = assertThrows(BusinessException.class, r::run);
        assertEquals(code, e.getErrorCode());
    }

    // ===== PLC-04-01 담기 =====

    @Test
    void 카카오_장소는_이름_주소_좌표까지_저장한다() {
        SavedPlaceResponse res = service.save(kakaoReq("123", "연남 카페"));
        assertEquals(100L, res.savedId());
        assertEquals("연남 카페", res.place().placeName());
        assertEquals(Category.CAFE, res.place().category());
        verify(repo).saveAndFlush(any());
    }

    @Test
    void 구글_장소는_장소_ID와_위경도만_저장하고_응답은_보낸_값을_돌려준다() {
        doAnswer(inv -> {
            SavedPlace s = inv.getArgument(0);
            assertNull(s.getPlaceName()); // V05: 이름·주소·카테고리는 저장하지 않음
            assertNull(s.getAddress());
            assertEquals(new BigDecimal("35.65"), s.getLat()); // 위경도는 저장 (30일 뒤 매일 작업이 지움)
            assertEquals(new BigDecimal("139.74"), s.getLng());
            return s;
        }).when(repo).saveAndFlush(any());
        SavedPlaceResponse res = service.save(googleReq("ChIJ1"));
        assertEquals("Tokyo Tower", res.place().placeName());
        assertEquals(Provider.GOOGLE, res.place().provider());
    }

    @Test
    void 이미_담은_장소면_새로_저장하지_않고_그대로_성공() {
        SavedPlace existing = kakao(5, "연남 카페");
        when(repo.findByMemberIdAndProviderAndPlaceId(ME, "KAKAO", "K5")).thenReturn(Optional.of(existing));
        SavedPlaceResponse res = service.save(kakaoReq("K5", "연남 카페"));
        assertEquals(5L, res.savedId());
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void 오백개가_차면_보관함_한도_오류() {
        when(repo.countByMemberId(ME)).thenReturn(500L);
        assertCode(ErrorCode.SAVED_PLACE_LIMIT, () -> service.save(kakaoReq("1", "a")));
        assertEquals("보관함에는 최대 500개까지 담을 수 있어요.", ErrorCode.SAVED_PLACE_LIMIT.getMessage());
    }

    @Test
    void 주소_장소나_이름_좌표가_없는_장소는_담을_수_없다() {
        assertCode(ErrorCode.INVALID_INPUT, () -> service.save(new SavedPlaceRequest(Provider.ADDRESS, "x", "주소",
                null, null, BigDecimal.ONE, BigDecimal.ONE)));
        assertCode(ErrorCode.INVALID_INPUT, () -> service.save(kakaoReq("1", " ")));
        assertCode(ErrorCode.INVALID_INPUT, () -> service.save(new SavedPlaceRequest(Provider.GOOGLE, "G1", "",
                null, null, BigDecimal.ONE, BigDecimal.ONE)));
        assertCode(ErrorCode.INVALID_INPUT, () -> service.save(new SavedPlaceRequest(Provider.GOOGLE, "G1", "탑",
                null, null, null, BigDecimal.ONE)));
        assertCode(ErrorCode.INVALID_INPUT, () -> service.save(new SavedPlaceRequest(Provider.KAKAO, "K1", "카페",
                null, null, BigDecimal.ONE, null)));
        verify(repo, never()).saveAndFlush(any());
    }

    @Test
    void 동시에_두번_눌러_유일_조건에_걸리면_이미_담긴_것을_돌려준다() {
        SavedPlace existing = kakao(9, "연남 카페");
        when(repo.findByMemberIdAndProviderAndPlaceId(ME, "KAKAO", "K9"))
                .thenReturn(Optional.empty(), Optional.of(existing));
        doThrow(new DataIntegrityViolationException("UQ")).when(repo).saveAndFlush(any());
        assertEquals(9L, service.save(kakaoReq("K9", "연남 카페")).savedId());
    }

    // ===== 삭제·키 =====

    @Test
    void 삭제는_있으면_지우고_없으면_그대로_성공() {
        SavedPlace existing = kakao(3, "a");
        when(repo.findByMemberIdAndProviderAndPlaceId(ME, "KAKAO", "K3")).thenReturn(Optional.of(existing));
        service.delete(Provider.KAKAO, "K3");
        verify(repo).delete(existing);
        service.delete(Provider.GOOGLE, "없음"); // 오류 없음
    }

    @Test
    void 키는_제공자와_장소ID를_붙인_값() {
        when(repo.findByMemberId(ME)).thenReturn(List.of(kakao(1, "a"), google(2)));
        assertEquals(List.of("KAKAO:K1", "GOOGLE:G2"), service.getKeys().keys());
    }

    // ===== PLC-04-02 목록 =====

    @Test
    void 목록은_10개씩이고_11번째가_있으면_다음_있음() {
        List<SavedPlace> rows = new ArrayList<>(LongStream.rangeClosed(1, 11).mapToObj(i -> kakao(20 - i, "p" + i))
                .toList());
        when(repo.findMine(eq(ME), eq("ALL"), eq("ALL"), eq("%"), any(Limit.class))).thenReturn(rows);
        when(repo.countMine(ME, "ALL", "ALL", "%")).thenReturn(25L);
        PageResponse<SavedPlaceResponse> page = service.getMyList(null, null, null, null, null);
        assertEquals(10, page.content().size());
        assertTrue(page.hasNext());
        assertEquals(25, page.totalElements());
        assertEquals(3, page.totalPages());
        verify(placeDetail, never()).getGooglePlaces(anyList());
    }

    @Test
    void 구글_장소는_C에서_다시_받아_채우고_실패하면_이름이_비어_있다() {
        when(repo.findMine(eq(ME), eq("GOOGLE"), eq("ALL"), eq("%"), any(Limit.class)))
                .thenReturn(List.of(google(3), google(2)));
        PlaceResponse tower = new PlaceResponse(Provider.GOOGLE, "G3", "Tokyo Tower", "Minato",
                new BigDecimal("35.6"), new BigDecimal("139.7"), Category.ATTRACTION, LocalDateTime.now());
        PlaceResponse failed = new PlaceResponse(Provider.GOOGLE, "G2", null, null, null, null, null, null);
        when(placeDetail.getGooglePlaces(List.of("G3", "G2"))).thenReturn(List.of(tower, failed));
        PageResponse<SavedPlaceResponse> page = service.getMyList(SavedPlaceService.Region.ABROAD, null, null,
                null, null);
        assertEquals("Tokyo Tower", page.content().get(0).place().placeName());
        assertNull(page.content().get(1).place().placeName());
        assertEquals("G2", page.content().get(1).place().placeId());
        assertEquals(new BigDecimal("21.02"), page.content().get(1).place().lat()); // 못 받은 줄은 저장된 위경도
        assertFalse(page.hasNext());
    }

    @Test
    void 지역_카테고리_검색어를_조건으로_넘긴다() {
        when(repo.findMine(any(), any(), any(), any(), any(Limit.class))).thenReturn(List.of());
        service.getMyList(SavedPlaceService.Region.DOMESTIC, Category.CAFE, " 50%_카페 ", null, null);
        verify(repo).findMine(eq(ME), eq("KAKAO"), eq("CAFE"), eq("%50\\%\\_카페%"), any(Limit.class));
    }

    @Test
    void 검색어가_50자를_넘으면_입력_오류() {
        assertCode(ErrorCode.INVALID_INPUT, () -> service.getMyList(null, null, "가".repeat(51), null, null));
    }

    @Test
    void 이어받기_기준이_내_것이_아니면_입력_오류() {
        SavedPlace others = kakao(4, "a");
        ReflectionTestUtils.setField(others, "memberId", 2L);
        when(repo.findById(4L)).thenReturn(Optional.of(others));
        assertCode(ErrorCode.INVALID_INPUT, () -> service.getMyList(null, null, null, 4L, 1));
    }

    @Test
    void 이어받기는_마지막_카드의_시각과_ID_다음부터() {
        SavedPlace last = kakao(4, "a");
        when(repo.findById(4L)).thenReturn(Optional.of(last));
        when(repo.findMineAfter(any(), any(), any(), any(), any(), any(), any(Limit.class))).thenReturn(List.of());
        service.getMyList(null, null, null, 4L, 1);
        verify(repo).findMineAfter(eq(ME), eq("ALL"), eq("ALL"), eq("%"), eq(last.getSavedAt()), eq(4L),
                any(Limit.class));
    }

    // ===== PLC-04-02 [다시 시도] =====

    @Test
    void 다시_시도는_그_구글_장소_하나만_C에서_다시_받는다() {
        SavedPlace g = google(3);
        when(repo.findById(3L)).thenReturn(Optional.of(g));
        PlaceResponse tower = new PlaceResponse(Provider.GOOGLE, "G3", "Tokyo Tower", "Minato",
                new BigDecimal("35.6"), new BigDecimal("139.7"), Category.ATTRACTION, LocalDateTime.now());
        when(placeDetail.getGooglePlaces(List.of("G3"))).thenReturn(List.of(tower));
        assertEquals("Tokyo Tower", service.refreshOne(3L).place().placeName());
    }

    @Test
    void 다시_시도는_내_보관함_장소만() {
        SavedPlace others = google(3);
        ReflectionTestUtils.setField(others, "memberId", 2L);
        when(repo.findById(3L)).thenReturn(Optional.of(others));
        assertCode(ErrorCode.RESOURCE_NOT_ACCESSIBLE, () -> service.refreshOne(3L));
        assertCode(ErrorCode.RESOURCE_NOT_ACCESSIBLE, () -> service.refreshOne(99L));
        verify(placeDetail, never()).getGooglePlaces(anyList());
    }

    // ===== V05 30일 정리 =====

    @Test
    void 매일_작업은_담은_지_30일_지난_구글_위경도를_비운다() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 4, 5, 0);
        when(repo.clearGoogleLocationsSavedBefore(now.minusDays(30))).thenReturn(4);
        assertEquals(4, service.clearOldGoogleLocations(now));
    }

    // ===== PLC-05-01 불러오기용 =====

    @Test
    void 여행용_목록은_참여자만이고_여행_도시의_지도_제공자_장소만() {
        when(tripService.findBasicInfo(TRIP)).thenReturn(Optional.of(new TripBasicInfo(2, null, null, "JP", 1L,
                "도쿄", "GOOGLE", "TRANSIT_WALK")));
        when(repo.findMine(any(), any(), any(), any(), any(Limit.class))).thenReturn(List.of());
        service.getForTrip(TRIP, null, null);
        verify(tripAccess).requireParticipant(TRIP, ME);
        verify(repo).findMine(eq(ME), eq("GOOGLE"), eq("ALL"), eq("%"), any(Limit.class));
    }

    @Test
    void 여행_참여자가_아니면_목록을_읽지_않는다() {
        doThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE)).when(tripAccess)
                .requireParticipant(TRIP, ME);
        assertCode(ErrorCode.RESOURCE_NOT_ACCESSIBLE, () -> service.getForTrip(TRIP, null, null));
        verify(repo, never()).findMine(any(), any(), any(), any(), any(Limit.class));
    }

    // ===== PLC-05-01 불러오기: 도시 중심 100km 안만 =====

    // 도쿄 여행 (도시 중심 35.6812, 139.7671, 구글 지도)
    private void tokyoTrip() {
        when(tripService.findBasicInfo(TRIP)).thenReturn(Optional.of(new TripBasicInfo(2, null, null, "JP", 1L,
                "도쿄", "GOOGLE", "TRANSIT_WALK")));
        when(cityService.select(1L)).thenReturn(new CityResponse(1L, "도쿄", "Tokyo", "JP", "Asia/Tokyo", "+09:00",
                City.MapProvider.GOOGLE, new BigDecimal("35.6812"), new BigDecimal("139.7671")));
        when(placeDetail.getGooglePlaces(anyList())).thenReturn(List.of());
    }

    // 구글 보관 장소 (lat·lng가 null이면 30일 지나 비워진 장소)
    private static SavedPlace googleAt(long savedId, String lat, String lng) {
        SavedPlace s = SavedPlace.google(ME, "G" + savedId, lat == null ? null : new BigDecimal(lat),
                lng == null ? null : new BigDecimal(lng));
        ReflectionTestUtils.setField(s, "savedId", savedId);
        ReflectionTestUtils.setField(s, "savedAt", LocalDateTime.of(2026, 12, 1, 0, 0).plusMinutes(savedId));
        return s;
    }

    private static final String[] NEAR = { "35.6586", "139.7454" }; // 도쿄 타워, 중심에서 약 3km
    private static final String[] FAR = { "34.6937", "135.5023" }; // 오사카, 약 400km
    private static final String[] EDGE_IN = { "36.5800", "139.7671" }; // 중심에서 북쪽 약 99.9km
    private static final String[] EDGE_OUT = { "36.5830", "139.7671" }; // 약 100.3km

    private List<Long> ids(PageResponse<SavedPlaceResponse> page) {
        return page.content().stream().map(SavedPlaceResponse::savedId).toList();
    }

    @Test
    void 불러오기는_도시_중심_100km_안_장소와_위경도가_비워진_구글_장소만_준다() {
        tokyoTrip();
        when(repo.findMine(eq(ME), eq("GOOGLE"), eq("ALL"), eq("%"), any(Limit.class))).thenReturn(List.of(
                googleAt(5, NEAR[0], NEAR[1]), googleAt(4, FAR[0], FAR[1]), googleAt(3, null, null),
                googleAt(2, EDGE_IN[0], EDGE_IN[1]), googleAt(1, EDGE_OUT[0], EDGE_OUT[1])));

        PageResponse<SavedPlaceResponse> page = service.getForTrip(TRIP, null, null);
        assertEquals(List.of(5L, 3L, 2L), ids(page));
        assertEquals(3, page.totalElements());
        assertEquals(1, page.totalPages());
        assertFalse(page.hasNext());
        // 거리는 저장된 위경도로만 재고, 남은 장소만 C에서 다시 받는다
        verify(placeDetail).getGooglePlaces(List.of("G5", "G3", "G2"));
        verify(repo).findMine(eq(ME), eq("GOOGLE"), eq("ALL"), eq("%"), eq(Limit.of(500)));
    }

    @Test
    void 먼_장소가_섞여도_한_번에_10개를_채우고_after로_이어_받는다() {
        tokyoTrip();
        // 30개 중 짝수 ID만 가까움 → 가까운 장소 15개 (최신순: 30, 28, ..., 2)
        List<SavedPlace> rows = LongStream.iterate(30, i -> i >= 1, i -> i - 1)
                .mapToObj(i -> i % 2 == 0 ? googleAt(i, NEAR[0], NEAR[1]) : googleAt(i, FAR[0], FAR[1]))
                .toList();
        when(repo.findMine(eq(ME), eq("GOOGLE"), eq("ALL"), eq("%"), any(Limit.class))).thenReturn(rows);

        PageResponse<SavedPlaceResponse> first = service.getForTrip(TRIP, null, 0);
        assertEquals(List.of(30L, 28L, 26L, 24L, 22L, 20L, 18L, 16L, 14L, 12L), ids(first));
        assertTrue(first.hasNext());
        assertEquals(15, first.totalElements());
        assertEquals(2, first.totalPages());

        when(repo.findById(12L)).thenReturn(rows.stream().filter(s -> s.getSavedId() == 12L).findFirst());
        PageResponse<SavedPlaceResponse> second = service.getForTrip(TRIP, 12L, 1);
        assertEquals(List.of(10L, 8L, 6L, 4L, 2L), ids(second));
        assertFalse(second.hasNext());
        assertEquals(15, second.totalElements());
    }

    @Test
    void 이어_받기_기준이_걸러진_먼_장소여도_그_뒤부터_준다() {
        tokyoTrip();
        List<SavedPlace> rows = List.of(googleAt(3, NEAR[0], NEAR[1]), googleAt(2, FAR[0], FAR[1]),
                googleAt(1, NEAR[0], NEAR[1]));
        when(repo.findMine(eq(ME), eq("GOOGLE"), eq("ALL"), eq("%"), any(Limit.class))).thenReturn(rows);
        when(repo.findById(2L)).thenReturn(Optional.of(rows.get(1)));
        assertEquals(List.of(1L), ids(service.getForTrip(TRIP, 2L, 1)));
    }

    @Test
    void 이어_받기_기준이_남의_장소면_입력값_오류() {
        tokyoTrip();
        SavedPlace others = googleAt(9, NEAR[0], NEAR[1]);
        ReflectionTestUtils.setField(others, "memberId", 2L);
        when(repo.findById(9L)).thenReturn(Optional.of(others));
        assertCode(ErrorCode.INVALID_INPUT, () -> service.getForTrip(TRIP, 9L, 1));
    }

    @Test
    void 카카오_도시는_카카오_장소를_같은_기준으로_거른다() {
        when(tripService.findBasicInfo(TRIP)).thenReturn(Optional.of(new TripBasicInfo(2, null, null, "KR", 2L,
                "서울", "KAKAO", "TRANSIT_WALK")));
        when(cityService.select(2L)).thenReturn(new CityResponse(2L, "서울", "Seoul", "KR", "Asia/Seoul", "+09:00",
                City.MapProvider.KAKAO, new BigDecimal("37.5665"), new BigDecimal("126.9780")));
        SavedPlace seoul = kakao(2, "연남 카페"); // 37.5, 127.0
        SavedPlace busan = SavedPlace.kakao(ME, "K1", "해운대", "부산", "ATTRACTION",
                new BigDecimal("35.1587"), new BigDecimal("129.1604"));
        ReflectionTestUtils.setField(busan, "savedId", 1L);
        ReflectionTestUtils.setField(busan, "savedAt", LocalDateTime.of(2026, 12, 1, 0, 0));
        when(repo.findMine(eq(ME), eq("KAKAO"), eq("ALL"), eq("%"), any(Limit.class))).thenReturn(List.of(seoul, busan));

        PageResponse<SavedPlaceResponse> page = service.getForTrip(TRIP, null, null);
        assertEquals(List.of(2L), ids(page));
        verify(placeDetail, never()).getGooglePlaces(anyList());
    }

    @Test
    void 도시_중심_좌표가_없으면_거리로_거르지_않는다() {
        when(tripService.findBasicInfo(TRIP)).thenReturn(Optional.of(new TripBasicInfo(2, null, null, "JP", null,
                "도쿄", "GOOGLE", "TRANSIT_WALK")));
        when(placeDetail.getGooglePlaces(anyList())).thenReturn(List.of());
        when(repo.findMine(eq(ME), eq("GOOGLE"), eq("ALL"), eq("%"), any(Limit.class))).thenReturn(List.of(
                googleAt(2, NEAR[0], NEAR[1]), googleAt(1, FAR[0], FAR[1])));
        assertEquals(List.of(2L, 1L), ids(service.getForTrip(TRIP, null, null)));
        verify(cityService, never()).select(any());
    }

    // ===== 탈퇴 =====

    @Test
    void 탈퇴하면_그_회원_보관함을_모두_지운다() {
        List<SavedPlace> rows = List.of(kakao(1, "a"), google(2));
        when(repo.findByMemberId(5L)).thenReturn(rows);
        assertEquals(2, service.deleteAllByMember(5L));
        verify(repo).deleteAll(rows);
    }
}
