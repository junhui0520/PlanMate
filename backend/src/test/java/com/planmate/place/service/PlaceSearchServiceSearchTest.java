package com.planmate.place.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.place.client.GoogleMapClient;
import com.planmate.place.client.GoogleMapClient.AutocompleteResult;
import com.planmate.place.client.GoogleMapClient.FormattableText;
import com.planmate.place.client.GoogleMapClient.GooglePlace;
import com.planmate.place.client.GoogleMapClient.LatLng;
import com.planmate.place.client.GoogleMapClient.LocalizedText;
import com.planmate.place.client.GoogleMapClient.PlacePrediction;
import com.planmate.place.client.GoogleMapClient.StructuredFormat;
import com.planmate.place.client.GoogleMapClient.Suggestion;
import com.planmate.place.client.GoogleMapClient.TextSearchResult;
import com.planmate.place.client.KakaoMapClient;
import com.planmate.place.client.KakaoMapClient.Document;
import com.planmate.place.client.KakaoMapClient.KeywordResult;
import com.planmate.place.client.KakaoMapClient.Meta;
import com.planmate.place.client.ProviderCall;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.place.dto.PlaceSearchRequest;
import com.planmate.place.dto.PlaceSearchResponse;
import com.planmate.place.dto.PlaceSuggestion;
import com.planmate.place.entity.ApiCallLog;
import com.planmate.place.entity.ApiCallLog.CallType;
import com.planmate.place.entity.ApiCallLog.Result;
import com.planmate.place.repository.ApiCallLogRepository;
import com.planmate.trip.dto.CityResponse;
import com.planmate.trip.dto.TripDetailResponse;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.service.TripService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * PLC-01-01 장소 키워드 검색·자동완성: 제공자 분기, 검색어·cursor 검사, 제외 건수, 결과 없음·조회 실패·호출 한도 초과 구분,
 * 호출 기록. 외부 호출과 B의 여행 조회는 가짜(Mockito)로 대신한다.
 */
@ExtendWith(MockitoExtension.class)
class PlaceSearchServiceSearchTest {

    private static final Long MEMBER_ID = 7L;
    private static final Long TRIP_ID = 12L;
    private static final BigDecimal SEOUL_LAT = new BigDecimal("37.5665000");
    private static final BigDecimal SEOUL_LNG = new BigDecimal("126.9780000");
    private static final BigDecimal TOKYO_LAT = new BigDecimal("35.6764000");
    private static final BigDecimal TOKYO_LNG = new BigDecimal("139.6500000");

    @Mock
    private KakaoMapClient kakaoMapClient;

    @Mock
    private GoogleMapClient googleMapClient;

    @Mock
    private ApiCallLogRepository apiCallLogRepository;

    @Mock
    private TripService tripService;

    @InjectMocks
    private PlaceSearchService service;

    // ===== 준비 =====

    private void tripIn(City.MapProvider provider, BigDecimal lat, BigDecimal lng) {
        CityResponse city = new CityResponse(1L, "도시", "City", provider == City.MapProvider.KAKAO ? "KR" : "JP",
                "Asia/Seoul", "+09:00", provider, lat, lng);
        LocalDate start = LocalDate.of(2026, 12, 20);
        given(tripService.getDetail(TRIP_ID, MEMBER_ID)).willReturn(new TripDetailResponse(TRIP_ID, "여행", city,
                start, start, 2, Trip.TravelMode.TRANSIT_WALK, Role.EDITOR,
                List.of(new TripDetailResponse.Day(1, start))));
    }

    private void seoulTrip() {
        tripIn(City.MapProvider.KAKAO, SEOUL_LAT, SEOUL_LNG);
    }

    private void tokyoTrip() {
        tripIn(City.MapProvider.GOOGLE, TOKYO_LAT, TOKYO_LNG);
    }

    private static Document kakaoDoc(String id, String name, String x, String y) {
        return new Document(id, name, "CE7", "음식점 > 카페", "서울 중구 태평로1가 31", "서울 중구 세종대로 110", x, y);
    }

    private static ProviderCall<KeywordResult> kakaoResult(boolean isEnd, Document... docs) {
        return ProviderCall.ok(new KeywordResult(new Meta(isEnd), List.of(docs)));
    }

    private static GooglePlace googlePlace(String id, String name, Double lat, Double lng) {
        return new GooglePlace(id, new LocalizedText(name, "ko"), "일본 도쿄도", lat == null ? null : new LatLng(lat, lng),
                List.of("ramen_restaurant", "restaurant"), "ramen_restaurant");
    }

    private static PlaceSearchRequest request(String q, String cursor) {
        return new PlaceSearchRequest(TRIP_ID, q, cursor, null, null);
    }

    private ApiCallLog savedLog() {
        ArgumentCaptor<ApiCallLog> captor = ArgumentCaptor.forClass(ApiCallLog.class);
        verify(apiCallLogRepository).save(captor.capture());
        return captor.getValue();
    }

    // ===== 국내(카카오) 검색 =====

    @Test
    void 국내는_카카오로_도시_중심_반경_20km에서_10개씩_검색한다() {
        seoulTrip();
        given(kakaoMapClient.isConfigured()).willReturn(true);
        given(kakaoMapClient.searchKeyword("카페", SEOUL_LAT, SEOUL_LNG, 20_000, 1, 10))
                .willReturn(kakaoResult(false, kakaoDoc("26338954", "스타벅스 서울시청점", "126.97794", "37.56653")));

        PlaceSearchResponse response = service.search(request("  카페  ", null), MEMBER_ID);

        assertThat(response.places()).hasSize(1);
        PlaceSearchResponse.Item item = response.places().get(0);
        assertThat(item.place().provider()).isEqualTo(Provider.KAKAO);
        assertThat(item.place().placeId()).isEqualTo("26338954");
        assertThat(item.place().address()).isEqualTo("서울 중구 세종대로 110"); // 도로명 우선
        assertThat(item.place().category()).isEqualTo(Category.CAFE);
        assertThat(item.distanceMeters()).isLessThan(100L); // 도시 중심 바로 옆
        assertThat(item.farFromCenter()).isFalse();
        assertThat(response.nextCursor()).isEqualTo("2");
        verifyNoInteractions(googleMapClient); // 한 여행 안에서 제공자를 섞지 않는다
    }

    @Test
    void 장소_ID나_좌표가_없는_결과는_빼고_뺀_수를_기록한다() {
        seoulTrip();
        given(kakaoMapClient.isConfigured()).willReturn(true);
        given(kakaoMapClient.searchKeyword(eq("카페"), any(), any(), anyInt(), anyInt(), anyInt()))
                .willReturn(kakaoResult(true,
                        kakaoDoc("26338954", "스타벅스 서울시청점", "126.97794", "37.56653"),
                        kakaoDoc("11111111", "좌표 없는 카페", "", ""),
                        kakaoDoc(null, "ID 없는 카페", "126.97", "37.56")));

        PlaceSearchResponse response = service.search(request("카페", null), MEMBER_ID);

        assertThat(response.places()).extracting(i -> i.place().placeId()).containsExactly("26338954");
        assertThat(response.nextCursor()).isNull(); // 마지막 페이지
        ApiCallLog log = savedLog();
        assertThat(log.getCallType()).isEqualTo(CallType.PLACE_SEARCH);
        assertThat(log.getProvider()).isEqualTo(ApiCallLog.Provider.KAKAO);
        assertThat(log.getResult()).isEqualTo(Result.OK);
        assertThat(log.getExcludedCount()).isEqualTo(2);
        assertThat(log.getCallCount()).isEqualTo(1);
    }

    @Test
    void 정상_응답에_0건이면_결과_없음이고_오류가_아니다() {
        seoulTrip();
        given(kakaoMapClient.isConfigured()).willReturn(true);
        given(kakaoMapClient.searchKeyword(eq("없는장소"), any(), any(), anyInt(), anyInt(), anyInt()))
                .willReturn(kakaoResult(true));

        PlaceSearchResponse response = service.search(request("없는장소", null), MEMBER_ID);

        assertThat(response.places()).isEmpty();
        assertThat(response.nextCursor()).isNull();
        assertThat(savedLog().getResult()).isEqualTo(Result.EMPTY);
    }

    @Test
    void 제공자_실패는_조회_실패로_던지고_빈_결과로_돌려주지_않는다() {
        seoulTrip();
        given(kakaoMapClient.isConfigured()).willReturn(true);
        given(kakaoMapClient.searchKeyword(eq("카페"), any(), any(), anyInt(), anyInt(), anyInt()))
                .willReturn(ProviderCall.failed());

        assertThatThrownBy(() -> service.search(request("카페", null), MEMBER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.PLACE_SEARCH_FAILED);
        ApiCallLog log = savedLog();
        assertThat(log.getResult()).isEqualTo(Result.FAIL);
        assertThat(log.getExcludedCount()).isNull();
    }

    @Test
    void 제공자_호출_한도_초과는_따로_알린다() {
        seoulTrip();
        given(kakaoMapClient.isConfigured()).willReturn(true);
        given(kakaoMapClient.searchKeyword(eq("카페"), any(), any(), anyInt(), anyInt(), anyInt()))
                .willReturn(ProviderCall.limited());

        assertThatThrownBy(() -> service.search(request("카페", null), MEMBER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.PLACE_SEARCH_RATE_LIMITED);
    }

    @Test
    void 키가_없으면_부르지도_기록하지도_않고_조회_실패() {
        seoulTrip();
        given(kakaoMapClient.isConfigured()).willReturn(false);

        assertThatThrownBy(() -> service.search(request("카페", null), MEMBER_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.PLACE_SEARCH_FAILED);
        verify(kakaoMapClient, never()).searchKeyword(anyString(), any(), any(), anyInt(), anyInt(), anyInt());
        verifyNoInteractions(apiCallLogRepository);
    }

    @Test
    void 다음_페이지는_cursor의_페이지_번호로_부르고_45쪽이_끝이다() {
        seoulTrip();
        given(kakaoMapClient.isConfigured()).willReturn(true);
        given(kakaoMapClient.searchKeyword("카페", SEOUL_LAT, SEOUL_LNG, 20_000, 45, 10))
                .willReturn(kakaoResult(false, kakaoDoc("1", "카페", "126.97", "37.56")));

        PlaceSearchResponse response = service.search(request("카페", "45"), MEMBER_ID);

        assertThat(response.nextCursor()).isNull(); // 카카오는 45쪽까지
    }

    @Test
    void 이_지역에서_다시_검색은_지도_중심으로_찾고_거리는_도시_중심에서_잰다() {
        seoulTrip();
        BigDecimal busanLat = new BigDecimal("35.1796000");
        BigDecimal busanLng = new BigDecimal("129.0756000");
        given(kakaoMapClient.isConfigured()).willReturn(true);
        given(kakaoMapClient.searchKeyword("카페", busanLat, busanLng, 20_000, 1, 10))
                .willReturn(kakaoResult(true, kakaoDoc("2", "부산 카페", "129.0756", "35.1796")));

        PlaceSearchResponse response = service.search(
                new PlaceSearchRequest(TRIP_ID, "카페", null, busanLat, busanLng), MEMBER_ID);

        assertThat(response.places().get(0).farFromCenter()).isTrue(); // 서울 중심에서 100km 넘음 = 경고
    }

    // ===== 입력 검사 =====

    @Test
    void 검색어는_앞뒤_공백을_뺀_뒤_1에서_50자() {
        List<String> wrong = new ArrayList<>();
        wrong.add(null);
        wrong.add("");
        wrong.add("    ");
        wrong.add("가".repeat(51));
        for (String q : wrong) {
            assertThatThrownBy(() -> service.search(request(q, null), MEMBER_ID))
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.INVALID_INPUT);
        }
        verifyNoInteractions(tripService, kakaoMapClient, googleMapClient, apiCallLogRepository);
    }

    @Test
    void 검색어_50자는_검색한다() {
        seoulTrip();
        String q = "가".repeat(50);
        given(kakaoMapClient.isConfigured()).willReturn(true);
        given(kakaoMapClient.searchKeyword(eq(q), any(), any(), anyInt(), anyInt(), anyInt()))
                .willReturn(kakaoResult(true));

        assertThat(service.search(request(" " + q + " ", null), MEMBER_ID).places()).isEmpty();
    }

    @Test
    void 잘못된_cursor와_위도만_보낸_좌표는_입력_오류() {
        seoulTrip();
        for (String cursor : List.of("abc", "0", "46", "-1")) {
            assertThatThrownBy(() -> service.search(request("카페", cursor), MEMBER_ID))
                    .extracting(e -> ((BusinessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.INVALID_INPUT);
        }
        assertThatThrownBy(() -> service.search(
                new PlaceSearchRequest(TRIP_ID, "카페", null, SEOUL_LAT, null), MEMBER_ID))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_INPUT);
        assertThatThrownBy(() -> service.search(
                new PlaceSearchRequest(TRIP_ID, "카페", null, new BigDecimal("91"), SEOUL_LNG), MEMBER_ID))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_INPUT);
        verifyNoInteractions(kakaoMapClient, apiCallLogRepository);
    }

    @Test
    void 여행_ID가_없으면_입력_오류_참여하지_않은_여행이면_B의_404를_그대로() {
        assertThatThrownBy(() -> service.search(new PlaceSearchRequest(null, "카페", null, null, null), MEMBER_ID))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_INPUT);

        given(tripService.getDetail(TRIP_ID, MEMBER_ID))
                .willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        assertThatThrownBy(() -> service.search(request("카페", null), MEMBER_ID))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        verifyNoInteractions(kakaoMapClient, googleMapClient, apiCallLogRepository);
    }

    @Test
    void 지도_제공자나_중심_좌표가_없는_도시는_검색을_지원하지_않는다() {
        tripIn(City.MapProvider.KAKAO, null, null);

        assertThatThrownBy(() -> service.search(request("카페", null), MEMBER_ID))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.PLACE_SEARCH_UNSUPPORTED_CITY);
    }

    // ===== 해외(구글) 검색 =====

    @Test
    void 해외는_구글_텍스트_검색으로_찾고_다음_페이지_토큰을_cursor로_준다() {
        tokyoTrip();
        given(googleMapClient.isConfigured()).willReturn(true);
        given(googleMapClient.searchText("라멘", 35.6764, 139.65, 20_000, 10, null))
                .willReturn(ProviderCall.ok(new TextSearchResult(List.of(
                        googlePlace("ChIJ8T1GpMGOGGARDYGSgpooDWw", "이치란 시부야", 35.6614, 139.7003),
                        googlePlace("ChIJnoLocation000000000000", "좌표 없는 곳", null, null)),
                        "AeCrKXsZWzNVbPzO-MRWPu52")));

        PlaceSearchResponse response = service.search(request("라멘", null), MEMBER_ID);

        assertThat(response.places()).hasSize(1);
        assertThat(response.places().get(0).place().provider()).isEqualTo(Provider.GOOGLE);
        assertThat(response.places().get(0).place().category()).isEqualTo(Category.FOOD);
        assertThat(response.nextCursor()).isEqualTo("AeCrKXsZWzNVbPzO-MRWPu52");
        ApiCallLog log = savedLog();
        assertThat(log.getProvider()).isEqualTo(ApiCallLog.Provider.GOOGLE);
        assertThat(log.getExcludedCount()).isEqualTo(1);
        verifyNoInteractions(kakaoMapClient);
    }

    @Test
    void 구글_다음_페이지는_받은_토큰을_그대로_보낸다() {
        tokyoTrip();
        given(googleMapClient.isConfigured()).willReturn(true);
        given(googleMapClient.searchText("라멘", 35.6764, 139.65, 20_000, 10, "AeCrKX-next_1"))
                .willReturn(ProviderCall.ok(new TextSearchResult(null, null)));

        PlaceSearchResponse response = service.search(request("라멘", "AeCrKX-next_1"), MEMBER_ID);

        assertThat(response.places()).isEmpty();
        assertThat(response.nextCursor()).isNull();
    }

    @Test
    void 구글_토큰에_공백이_있으면_입력_오류() {
        tokyoTrip();
        assertThatThrownBy(() -> service.search(request("라멘", "abc def"), MEMBER_ID))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_INPUT);
        verifyNoInteractions(googleMapClient);
    }

    // ===== 자동완성 =====

    @Test
    void 국내_자동완성은_카카오_키워드_검색_5개로_장소명과_주소를_준다() {
        seoulTrip();
        given(kakaoMapClient.isConfigured()).willReturn(true);
        given(kakaoMapClient.searchKeyword("스타", SEOUL_LAT, SEOUL_LNG, 20_000, 1, 5))
                .willReturn(kakaoResult(false,
                        kakaoDoc("26338954", "스타벅스 서울시청점", "126.97794", "37.56653"),
                        kakaoDoc("22222222", "좌표 없는 스타", "", "")));

        List<PlaceSuggestion> suggestions = service.autocomplete(TRIP_ID, "스타", "ignored-token", MEMBER_ID);

        assertThat(suggestions).containsExactly(new PlaceSuggestion(Provider.KAKAO, "26338954",
                "스타벅스 서울시청점", "서울 중구 세종대로 110"));
        ApiCallLog log = savedLog();
        assertThat(log.getCallType()).isEqualTo(CallType.AUTOCOMPLETE);
        assertThat(log.getExcludedCount()).isEqualTo(1);
    }

    @Test
    void 해외_자동완성은_구글에_세션_토큰을_넘기고_최대_5개() {
        tokyoTrip();
        given(googleMapClient.isConfigured()).willReturn(true);
        List<Suggestion> many = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            many.add(new Suggestion(new PlacePrediction("ChIJplace" + i, new FormattableText("장소" + i),
                    new StructuredFormat(new FormattableText("장소" + i), new FormattableText("도쿄도")))));
        }
        many.add(new Suggestion(new PlacePrediction("bad/id", new FormattableText("잘못된 ID"), null)));
        given(googleMapClient.autocomplete("도쿄", 35.6764, 139.65, 20_000, "3f2b8c1e-aaaa-bbbb-cccc-1234567890ab"))
                .willReturn(ProviderCall.ok(new AutocompleteResult(many)));

        List<PlaceSuggestion> suggestions = service.autocomplete(TRIP_ID, "도쿄",
                "3f2b8c1e-aaaa-bbbb-cccc-1234567890ab", MEMBER_ID);

        assertThat(suggestions).hasSize(5);
        assertThat(suggestions.get(0)).isEqualTo(new PlaceSuggestion(Provider.GOOGLE, "ChIJplace0", "장소0", "도쿄도"));
        assertThat(savedLog().getExcludedCount()).isEqualTo(2); // 6번째(5개 넘음) + 잘못된 ID
    }

    @Test
    void 자동완성_세션_토큰_형식이_틀리면_입력_오류() {
        assertThatThrownBy(() -> service.autocomplete(TRIP_ID, "도쿄", "bad token!", MEMBER_ID))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_INPUT);
        assertThatThrownBy(() -> service.autocomplete(TRIP_ID, "도쿄", "a".repeat(65), MEMBER_ID))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_INPUT);
        verifyNoInteractions(tripService, googleMapClient, kakaoMapClient);
    }

    @Test
    void 자동완성_실패도_조회_실패로_던진다() {
        tokyoTrip();
        given(googleMapClient.isConfigured()).willReturn(true);
        given(googleMapClient.autocomplete(eq("도쿄"), anyDouble(), anyDouble(), anyDouble(), isNull()))
                .willReturn(ProviderCall.failed());

        assertThatThrownBy(() -> service.autocomplete(TRIP_ID, "도쿄", null, MEMBER_ID))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.PLACE_SEARCH_FAILED);
        assertThat(savedLog().getResult()).isEqualTo(Result.FAIL);
    }
}
