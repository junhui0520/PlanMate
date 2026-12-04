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
import com.planmate.savedplace.dto.SavedPlaceRequest;
import com.planmate.savedplace.dto.SavedPlaceResponse;
import com.planmate.savedplace.entity.SavedPlace;
import com.planmate.savedplace.repository.SavedPlaceRepository;
import com.planmate.trip.dto.TripBasicInfo;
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
        service = new SavedPlaceService(repo, account, tripAccess, tripService, placeDetail);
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

    // ===== 탈퇴 =====

    @Test
    void 탈퇴하면_그_회원_보관함을_모두_지운다() {
        List<SavedPlace> rows = List.of(kakao(1, "a"), google(2));
        when(repo.findByMemberId(5L)).thenReturn(rows);
        assertEquals(2, service.deleteAllByMember(5L));
        verify(repo).deleteAll(rows);
    }
}
