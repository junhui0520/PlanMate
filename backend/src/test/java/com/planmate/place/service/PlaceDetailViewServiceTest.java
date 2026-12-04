package com.planmate.place.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.place.client.GoogleMapClient;
import com.planmate.place.client.GoogleMapClient.DetailCall;
import com.planmate.place.client.GoogleMapClient.GooglePlaceDetail;
import com.planmate.place.client.GoogleMapClient.LatLng;
import com.planmate.place.client.GoogleMapClient.LocalizedText;
import com.planmate.place.client.GoogleMapClient.OpeningHours;
import com.planmate.place.client.GoogleMapClient.Period;
import com.planmate.place.client.GoogleMapClient.Point;
import com.planmate.place.client.KakaoMapClient;
import com.planmate.place.client.KakaoMapClient.Document;
import com.planmate.place.client.KakaoMapClient.KeywordResult;
import com.planmate.place.client.KakaoMapClient.Meta;
import com.planmate.place.client.ProviderCall;
import com.planmate.place.dto.PlaceDetailRequest;
import com.planmate.place.dto.PlaceDetailResponse;
import com.planmate.place.dto.PlaceDetailResponse.Status;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.place.entity.ApiCallLog;
import com.planmate.place.entity.ApiCallLog.Result;
import com.planmate.place.repository.ApiCallLogRepository;
import com.planmate.trip.dto.CityResponse;
import com.planmate.trip.dto.TripDetailResponse;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.service.TripService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * PLC-02-01 장소 상세: 국내 카카오(검색 응답 + 카카오맵 링크, 영업시간 없음) / 해외 구글(Place Details) /
 * 사라진 장소 / 실패 / 입력 확인. 외부 호출은 가짜(mock), 공통 장소 형식 변환은 PlaceSearchService 그대로.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PlaceDetailViewServiceTest {

    private static final Long TRIP_ID = 12L;
    private static final Long MEMBER_ID = 1L;
    private static final BigDecimal SEOUL_LAT = new BigDecimal("37.5665300");
    private static final BigDecimal SEOUL_LNG = new BigDecimal("126.9779400");

    @Mock
    private TripService tripService;
    @Mock
    private KakaoMapClient kakaoMapClient;
    @Mock
    private GoogleMapClient googleMapClient;
    @Mock
    private PlaceDetailService placeDetailService;
    @Mock
    private ApiCallLogRepository apiCallLogRepository;

    private PlaceDetailViewService service;

    @BeforeEach
    void setUp() {
        PlaceSearchService placeSearchService = new PlaceSearchService(kakaoMapClient, googleMapClient,
                apiCallLogRepository, tripService);
        service = new PlaceDetailViewService(tripService, kakaoMapClient, googleMapClient, placeSearchService,
                placeDetailService, apiCallLogRepository);
        given(kakaoMapClient.isConfigured()).willReturn(true);
        given(googleMapClient.isConfigured()).willReturn(true);
        given(placeDetailService.getRecommendedStayMinutes(Category.CAFE)).willReturn(60);
        given(placeDetailService.getRecommendedStayMinutes(Category.ATTRACTION)).willReturn(180);
    }

    private void tripIn(City.MapProvider provider) {
        CityResponse city = new CityResponse(1L, "도시", "City", provider == City.MapProvider.KAKAO ? "KR" : "JP",
                "Asia/Seoul", "+09:00", provider, SEOUL_LAT, SEOUL_LNG);
        LocalDate start = LocalDate.of(2026, 12, 20);
        given(tripService.getDetail(TRIP_ID, MEMBER_ID)).willReturn(new TripDetailResponse(TRIP_ID, "여행", city,
                start, start, 2, Trip.TravelMode.TRANSIT_WALK, Role.EDITOR,
                List.of(new TripDetailResponse.Day(1, start))));
    }

    private static PlaceDetailRequest kakaoRequest(String name, String category) {
        return new PlaceDetailRequest(TRIP_ID, "KAKAO", "26338954", name, SEOUL_LAT, SEOUL_LNG, category, null);
    }

    private static Document starbucks(String id) {
        return new Document(id, "스타벅스 서울시청점", "CE7", "음식점 > 카페", "서울 중구 태평로1가 31",
                "서울 중구 세종대로 110", "126.97794", "37.56653", "1522-3232", "http://place.map.kakao.com/" + id);
    }

    private ApiCallLog.Result loggedResult() {
        ArgumentCaptor<ApiCallLog> log = ArgumentCaptor.forClass(ApiCallLog.class);
        verify(apiCallLogRepository).save(log.capture());
        return log.getValue().getResult();
    }

    // ===== 국내 (카카오) =====

    @Test
    void 카카오는_이름_좌표로_다시_찾아_같은_ID의_전화번호와_카카오맵_링크를_준다() {
        tripIn(City.MapProvider.KAKAO);
        given(kakaoMapClient.searchKeyword("스타벅스 서울시청점", SEOUL_LAT, SEOUL_LNG, 1000, 1, 15))
                .willReturn(ProviderCall.ok(new KeywordResult(new Meta(true),
                        List.of(starbucks("99999999"), starbucks("26338954")))));

        PlaceDetailResponse detail = service.getDetail(kakaoRequest(" 스타벅스 서울시청점 ", "CAFE"), MEMBER_ID);

        assertThat(detail.status()).isEqualTo(Status.OK);
        assertThat(detail.place().placeId()).isEqualTo("26338954");
        assertThat(detail.place().address()).isEqualTo("서울 중구 세종대로 110");
        assertThat(detail.place().category()).isEqualTo(Category.CAFE);
        assertThat(detail.phone()).isEqualTo("1522-3232");
        assertThat(detail.providerUrl()).isEqualTo("https://place.map.kakao.com/26338954");
        assertThat(detail.openingHours()).isNull(); // 카카오 검색 응답에는 영업시간이 없다 -> 정보 없음
        assertThat(detail.closedDays()).isNull(); // 휴무일도 정보 없음
        assertThat(detail.websiteUrl()).isNull();
        assertThat(detail.recommendedStayMinutes()).isEqualTo(60);
        assertThat(detail.source()).isEqualTo(Provider.KAKAO);
        assertThat(loggedResult()).isEqualTo(Result.OK);
    }

    @Test
    void 카카오에서_다시_찾지_못하면_사라졌다고_하지_않고_링크와_누른_장소의_카테고리로() {
        tripIn(City.MapProvider.KAKAO);
        given(kakaoMapClient.searchKeyword(anyString(), any(), any(), anyInt(), anyInt(), anyInt()))
                .willReturn(ProviderCall.ok(new KeywordResult(new Meta(true), List.of(starbucks("11111111")))));

        PlaceDetailResponse detail = service.getDetail(kakaoRequest("스타벅스 서울시청점", "CAFE"), MEMBER_ID);

        assertThat(detail.status()).isEqualTo(Status.OK);
        assertThat(detail.place()).isNull();
        assertThat(detail.phone()).isNull();
        assertThat(detail.providerUrl()).isEqualTo("https://place.map.kakao.com/26338954");
        assertThat(detail.recommendedStayMinutes()).isEqualTo(60);
        assertThat(loggedResult()).isEqualTo(Result.EMPTY);
    }

    @Test
    void 카카오_이름이_없으면_부르지_않고_카테고리를_모르면_권장_체류시간을_짐작하지_않는다() {
        tripIn(City.MapProvider.KAKAO);

        PlaceDetailResponse detail = service.getDetail(kakaoRequest(null, null), MEMBER_ID);

        assertThat(detail.providerUrl()).isEqualTo("https://place.map.kakao.com/26338954");
        assertThat(detail.recommendedStayMinutes()).isNull();
        verify(kakaoMapClient, never()).searchKeyword(anyString(), any(), any(), anyInt(), anyInt(), anyInt());
        verify(apiCallLogRepository, never()).save(any());
    }

    @Test
    void 카카오_조회_실패와_한도_초과() {
        tripIn(City.MapProvider.KAKAO);
        given(kakaoMapClient.searchKeyword(anyString(), any(), any(), anyInt(), anyInt(), anyInt()))
                .willReturn(ProviderCall.failed(), ProviderCall.limited());

        assertThatThrownBy(() -> service.getDetail(kakaoRequest("스타벅스", "CAFE"), MEMBER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.PLACE_SEARCH_FAILED);
        assertThatThrownBy(() -> service.getDetail(kakaoRequest("스타벅스", "CAFE"), MEMBER_ID))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.PLACE_SEARCH_RATE_LIMITED);
    }

    // ===== 해외 (구글) =====

    private static PlaceDetailRequest googleRequest(String sessionToken) {
        return new PlaceDetailRequest(TRIP_ID, "GOOGLE", "ChIJ-tokyo-tower", null, null, null, null, sessionToken);
    }

    private static GooglePlaceDetail tokyoTower(String website) {
        return tokyoTower(website, "https://maps.google.com/?cid=1234567890");
    }

    private static GooglePlaceDetail tokyoTower(String website, String googleMapsUri) {
        List<Period> periods = List.of(
                new Period(new Point(1, 9, 0), new Point(1, 23, 0)),
                new Period(new Point(2, 9, 0), new Point(2, 23, 0)));
        return new GooglePlaceDetail("ChIJ-tokyo-tower", new LocalizedText("도쿄 타워", "ko"),
                "일본 도쿄도 미나토구 시바코엔 4-2-8", new LatLng(35.6585805, 139.7454329),
                List.of("tourist_attraction"), "tourist_attraction", new OpeningHours(periods),
                "+81 3-3433-5111", website, googleMapsUri);
    }

    @Test
    void 구글은_영업시간_전화_웹사이트_구글_지도_링크를_보여_주고_세션_토큰을_넘긴다() {
        tripIn(City.MapProvider.GOOGLE);
        given(googleMapClient.getPlaceDetail("ChIJ-tokyo-tower", "abc-123"))
                .willReturn(DetailCall.ok(tokyoTower("https://www.tokyotower.co.jp/")));

        PlaceDetailResponse detail = service.getDetail(googleRequest("abc-123"), MEMBER_ID);

        assertThat(detail.status()).isEqualTo(Status.OK);
        assertThat(detail.place().placeId()).isEqualTo("ChIJ-tokyo-tower");
        assertThat(detail.place().placeName()).isEqualTo("도쿄 타워");
        assertThat(detail.place().category()).isEqualTo(Category.ATTRACTION);
        assertThat(detail.phone()).isEqualTo("+81 3-3433-5111");
        assertThat(detail.openingHours()).isEqualTo("월~화 오전 09:00~오후 11:00 / 수~일 휴무");
        assertThat(detail.closedDays()).containsExactly("수", "목", "금", "토", "일");
        assertThat(detail.websiteUrl()).isEqualTo("https://www.tokyotower.co.jp/");
        assertThat(detail.providerUrl()).isEqualTo("https://maps.google.com/?cid=1234567890"); // [자세히 보기]
        assertThat(detail.recommendedStayMinutes()).isEqualTo(180);
        assertThat(detail.source()).isEqualTo(Provider.GOOGLE);
        assertThat(loggedResult()).isEqualTo(Result.OK);
    }

    @Test
    void 구글에서_사라진_장소는_오류가_아니라_GONE() {
        tripIn(City.MapProvider.GOOGLE);
        given(googleMapClient.getPlaceDetail("ChIJ-tokyo-tower", null)).willReturn(DetailCall.gone());

        PlaceDetailResponse detail = service.getDetail(googleRequest(null), MEMBER_ID);

        assertThat(detail.status()).isEqualTo(Status.GONE);
        assertThat(detail.place()).isNull();
        assertThat(detail.recommendedStayMinutes()).isNull();
        assertThat(loggedResult()).isEqualTo(Result.EMPTY);
    }

    @Test
    void 구글_웹사이트와_구글_지도_링크는_http_https_주소만() {
        tripIn(City.MapProvider.GOOGLE);
        given(googleMapClient.getPlaceDetail("ChIJ-tokyo-tower", null))
                .willReturn(DetailCall.ok(tokyoTower("javascript:alert(1)", "javascript:alert(2)")));

        PlaceDetailResponse detail = service.getDetail(googleRequest(null), MEMBER_ID);

        assertThat(detail.websiteUrl()).isNull();
        assertThat(detail.providerUrl()).isNull();
    }

    @Test
    void 구글_조회_실패와_한도_초과() {
        tripIn(City.MapProvider.GOOGLE);
        given(googleMapClient.getPlaceDetail("ChIJ-tokyo-tower", null))
                .willReturn(DetailCall.failed(), DetailCall.limited());

        assertThatThrownBy(() -> service.getDetail(googleRequest(null), MEMBER_ID))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.PLACE_SEARCH_FAILED);
        assertThatThrownBy(() -> service.getDetail(googleRequest(null), MEMBER_ID))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.PLACE_SEARCH_RATE_LIMITED);
    }

    // ===== 입력 확인 =====

    @Test
    void 여행_도시와_다른_제공자_주소_장소_잘못된_세션_토큰은_INVALID_INPUT() {
        tripIn(City.MapProvider.KAKAO);

        assertThatThrownBy(() -> service.getDetail(googleRequest(null), MEMBER_ID))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
        assertThatThrownBy(() -> service.getDetail(new PlaceDetailRequest(TRIP_ID, "ADDRESS", "x", null, null, null,
                null, null), MEMBER_ID))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
        assertThatThrownBy(() -> service.getDetail(new PlaceDetailRequest(TRIP_ID, "KAKAO", "26338954", "카페",
                SEOUL_LAT, SEOUL_LNG, null, "토큰 공백"), MEMBER_ID))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
        assertThatThrownBy(() -> service.getDetail(new PlaceDetailRequest(null, "KAKAO", "26338954", null, null, null,
                null, null), MEMBER_ID))
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
        verify(googleMapClient, never()).getPlaceDetail(any(), any());
    }
}
