package com.planmate.place.service;

import com.planmate.place.client.GoogleMapClient;
import com.planmate.place.client.GoogleMapClient.GooglePlace;
import com.planmate.place.client.GoogleMapClient.LatLng;
import com.planmate.place.client.GoogleMapClient.LocalizedText;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.place.entity.ApiCallLog;
import com.planmate.place.entity.ApiCallLog.CallType;
import com.planmate.place.entity.ApiCallLog.Result;
import com.planmate.place.repository.ApiCallLogRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** PlaceDetailService 구글 장소 다시 조회: 순서·중복·실패 장소·외부 호출 기록 */
@ExtendWith(MockitoExtension.class)
class PlaceDetailServiceTest {

    @Mock
    private GoogleMapClient googleMapClient;

    @Mock
    private ApiCallLogRepository apiCallLogRepository;

    @Spy
    // 진짜 표준화 규칙을 쓴다(검색 기능은 이 시험에서 부르지 않아 의존 객체는 비워 둔다)
    private PlaceSearchService placeSearchService = new PlaceSearchService(null, null, null, null);

    @InjectMocks
    private PlaceDetailService placeDetailService;

    private static GooglePlace tokyoTower() {
        return new GooglePlace("ChIJ-tokyo-tower", new LocalizedText("도쿄 타워", "ko"),
                "일본 도쿄도 미나토구 시바코엔 4초메 2-8", new LatLng(35.6585805, 139.7454329),
                List.of("tourist_attraction", "point_of_interest"), "tourist_attraction");
    }

    private static GooglePlace ichiran() {
        return new GooglePlace("ChIJ-ichiran", new LocalizedText("이치란 신주쿠", "ko"),
                "일본 도쿄도 신주쿠구", new LatLng(35.6909, 139.7003),
                List.of("ramen_restaurant", "restaurant", "food"), "ramen_restaurant");
    }

    @Test
    void 넘긴_순서대로_공통_장소_형식으로_돌려준다() {
        given(googleMapClient.isConfigured()).willReturn(true);
        given(googleMapClient.getPlace("ChIJ-ichiran")).willReturn(Optional.of(ichiran()));
        given(googleMapClient.getPlace("ChIJ-tokyo-tower")).willReturn(Optional.of(tokyoTower()));

        List<PlaceResponse> places = placeDetailService.getGooglePlaces(List.of("ChIJ-ichiran", "ChIJ-tokyo-tower"));

        assertThat(places).extracting(PlaceResponse::placeId).containsExactly("ChIJ-ichiran", "ChIJ-tokyo-tower");
        PlaceResponse ramen = places.get(0);
        assertThat(ramen.provider()).isEqualTo(Provider.GOOGLE);
        assertThat(ramen.placeName()).isEqualTo("이치란 신주쿠");
        assertThat(ramen.lat()).isEqualByComparingTo("35.6909000"); // 소수 7자리로 맞춤
        assertThat(ramen.category()).isEqualTo(Category.FOOD); // 저장하지 않고 유형에서 매번 만든다
        assertThat(ramen.fetchedAt()).isNotNull();
        assertThat(places.get(1).category()).isEqualTo(Category.ATTRACTION);
    }

    @Test
    void 같은_ID는_한_번만_조회하고_자리마다_채워_준다() {
        given(googleMapClient.isConfigured()).willReturn(true);
        given(googleMapClient.getPlace("ChIJ-tokyo-tower")).willReturn(Optional.of(tokyoTower()));

        List<PlaceResponse> places = placeDetailService.getGooglePlaces(
                List.of("ChIJ-tokyo-tower", "ChIJ-tokyo-tower"));

        assertThat(places).hasSize(2);
        assertThat(places.get(1).placeName()).isEqualTo("도쿄 타워");
        verify(googleMapClient, times(1)).getPlace("ChIJ-tokyo-tower");
        verify(apiCallLogRepository, times(1)).save(any(ApiCallLog.class));
    }

    @Test
    void 하나가_실패해도_나머지는_돌려주고_실패한_장소는_ID만_남긴다() {
        given(googleMapClient.isConfigured()).willReturn(true);
        given(googleMapClient.getPlace("ChIJ-ichiran")).willReturn(Optional.of(ichiran()));
        given(googleMapClient.getPlace("ChIJ-gone")).willReturn(Optional.empty());

        List<PlaceResponse> places = placeDetailService.getGooglePlaces(List.of("ChIJ-gone", "ChIJ-ichiran"));

        PlaceResponse failed = places.get(0);
        assertThat(failed.provider()).isEqualTo(Provider.GOOGLE);
        assertThat(failed.placeId()).isEqualTo("ChIJ-gone");
        assertThat(failed.placeName()).isNull();
        assertThat(failed.lat()).isNull();
        assertThat(failed.category()).isNull();
        assertThat(failed.fetchedAt()).isNull(); // 받아 오지 못함
        assertThat(places.get(1).placeName()).isEqualTo("이치란 신주쿠");
    }

    @Test
    void 호출마다_PLACE_GOOGLE로_결과를_기록한다() {
        given(googleMapClient.isConfigured()).willReturn(true);
        given(googleMapClient.getPlace("ChIJ-ichiran")).willReturn(Optional.of(ichiran()));
        given(googleMapClient.getPlace("ChIJ-gone")).willReturn(Optional.empty());

        placeDetailService.getGooglePlaces(List.of("ChIJ-ichiran", "ChIJ-gone"));

        ArgumentCaptor<ApiCallLog> captor = ArgumentCaptor.forClass(ApiCallLog.class);
        verify(apiCallLogRepository, times(2)).save(captor.capture());
        List<ApiCallLog> logs = captor.getAllValues();
        assertThat(logs).allMatch(log -> log.getCallType() == CallType.PLACE
                && log.getProvider() == ApiCallLog.Provider.GOOGLE
                && log.getCallCount() == 1
                && log.getExcludedCount() == null
                && log.getResponseMs() >= 0);
        assertThat(logs).extracting(ApiCallLog::getResult).containsExactly(Result.OK, Result.FAIL);
    }

    @Test
    void 키가_없으면_부르지_않고_기록도_없이_모두_ID만_돌려준다() {
        given(googleMapClient.isConfigured()).willReturn(false);

        List<PlaceResponse> places = placeDetailService.getGooglePlaces(List.of("ChIJ-a", "ChIJ-b"));

        assertThat(places).extracting(PlaceResponse::placeId).containsExactly("ChIJ-a", "ChIJ-b");
        assertThat(places).allMatch(p -> p.fetchedAt() == null);
        verify(googleMapClient, never()).getPlace(anyString());
        verify(apiCallLogRepository, never()).save(any());
    }

    @Test
    void 잘못된_ID는_부르지_않고_ID만_돌려준다() {
        given(googleMapClient.isConfigured()).willReturn(true);
        List<String> ids = new ArrayList<>(Collections.singletonList(null));
        ids.add("abc/def");

        List<PlaceResponse> places = placeDetailService.getGooglePlaces(ids);

        assertThat(places).hasSize(2).allMatch(p -> p.fetchedAt() == null);
        verify(googleMapClient, never()).getPlace(any());
        verify(apiCallLogRepository, never()).save(any());
    }

    @Test
    void 빈_목록이면_빈_목록() {
        assertThat(placeDetailService.getGooglePlaces(List.of())).isEmpty();
        assertThat(placeDetailService.getGooglePlaces(null)).isEmpty();
    }

    @Test
    void 한_번에_100개를_넘기면_막는다() {
        List<String> tooMany = Collections.nCopies(PlaceDetailService.MAX_GOOGLE_LOOKUP + 1, "ChIJ-a");

        assertThatThrownBy(() -> placeDetailService.getGooglePlaces(tooMany))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
