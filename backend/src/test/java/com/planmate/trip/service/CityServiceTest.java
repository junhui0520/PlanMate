package com.planmate.trip.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.trip.dto.CityResponse;
import com.planmate.trip.dto.CitySearchResponse;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.CityName;
import com.planmate.trip.repository.CityNameRepository;
import com.planmate.trip.repository.CityRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

/**
 * TRP-01-02 도시 검색·선택 (GeoNames 목록, 12/01 결정) 확인.
 */
@ExtendWith(MockitoExtension.class)
class CityServiceTest {

    @Mock
    private CityRepository cityRepository;
    @Mock
    private CityNameRepository cityNameRepository;

    @InjectMocks
    private CityService cityService;

    private final City seoul = city(1L, 1835848L, "서울", "Seoul", "KR", "대한민국", "Asia/Seoul");
    private final City nhaTrang = city(2L, 1572151L, "냐짱", "Nha Trang", "VN", "베트남", "Asia/Ho_Chi_Minh");
    private final City seosan = city(3L, 1835553L, "서산", "Seosan", "KR", "대한민국", "Asia/Seoul");

    @Test
    void 검색어로_시작하는_이름의_도시를_큰_도시부터_최대_3개() {
        given(cityNameRepository.findByPrefix(eq("서"), any(Pageable.class))).willReturn(List.of(
                name(1L, "서울특별시"), name(1L, "서울"), name(3L, "서산"), name(4L, "서귀포"), name(5L, "서천")));
        given(cityRepository.findAllById(List.of(1L, 3L, 4L))).willReturn(List.of(seoul, seosan,
                city(4L, 1, "서귀포", "Seogwipo", "KR", "대한민국", "Asia/Seoul")));

        List<CitySearchResponse> res = cityService.search(" 서 ");

        assertThat(res).extracting(CitySearchResponse::cityId).containsExactly(1L, 3L, 4L);
        assertThat(res.getFirst()).isEqualTo(new CitySearchResponse(1L, "서울", "대한민국"));
    }

    @Test
    void 다른_한국어_이름에_맞으면_괄호로_같이_보여_준다() {
        given(cityNameRepository.findByPrefix(eq("나트랑"), any(Pageable.class))).willReturn(List.of(name(2L, "나트랑")));
        given(cityRepository.findAllById(List.of(2L))).willReturn(List.of(nhaTrang));

        assertThat(cityService.search("나트랑")).containsExactly(new CitySearchResponse(2L, "냐짱(나트랑)", "베트남"));
    }

    @Test
    void 영어로_검색하면_보여_줄_이름_그대로_공백과_대소문자는_무시() {
        given(cityNameRepository.findByPrefix(eq("nhatr"), any(Pageable.class))).willReturn(List.of(name(2L, "Nha Trang")));
        given(cityRepository.findAllById(List.of(2L))).willReturn(List.of(nhaTrang));

        assertThat(cityService.search("Nha Tr")).containsExactly(new CitySearchResponse(2L, "냐짱", "베트남"));
    }

    @Test
    void 보여_줄_이름도_맞으면_괄호_없이() {
        given(cityNameRepository.findByPrefix(eq("서울"), any(Pageable.class)))
                .willReturn(List.of(name(1L, "서울특별시"), name(1L, "서울")));
        given(cityRepository.findAllById(List.of(1L))).willReturn(List.of(seoul));

        assertThat(cityService.search("서울")).containsExactly(new CitySearchResponse(1L, "서울", "대한민국"));
    }

    @Test
    void 나라_이름으로_검색하면_그_나라의_큰_도시를_채운다() {
        City tokyo = city(11L, 1850147L, "도쿄", "Tokyo", "JP", "일본", "Asia/Tokyo");
        City yokohama = city(12L, 1848354L, "요코하마", "Yokohama", "JP", "일본", "Asia/Tokyo");
        City osaka = city(13L, 1853909L, "오사카 시", "Osaka", "JP", "일본", "Asia/Tokyo");
        given(cityNameRepository.findByPrefix(eq("일본"), any(Pageable.class))).willReturn(List.of());
        given(cityRepository.findAllById(List.of())).willReturn(List.of());
        given(cityRepository.findByCountryPrefix(eq("일본"), any(Pageable.class)))
                .willReturn(List.of(tokyo, yokohama, osaka, city(14L, 1, "나고야", "Nagoya", "JP", "일본", "Asia/Tokyo")));

        List<CitySearchResponse> res = cityService.search("일본");

        assertThat(res).containsExactly(new CitySearchResponse(11L, "도쿄", "일본"),
                new CitySearchResponse(12L, "요코하마", "일본"), new CitySearchResponse(13L, "오사카 시", "일본"));
    }

    @Test
    void 도시_이름으로_맞은_도시가_먼저고_나라로_찾은_같은_도시는_한_번만() {
        City hanoi = city(21L, 1581130L, "하노이", "Hanoi", "VN", "베트남", "Asia/Bangkok");
        given(cityNameRepository.findByPrefix(eq("베"), any(Pageable.class))).willReturn(List.of(name(2L, "냐짱")));
        given(cityRepository.findAllById(List.of(2L))).willReturn(List.of(nhaTrang));
        given(cityRepository.findByCountryPrefix(eq("베"), any(Pageable.class))).willReturn(List.of(hanoi, nhaTrang));

        List<CitySearchResponse> res = cityService.search("베");

        assertThat(res).extracting(CitySearchResponse::cityId).containsExactly(2L, 21L);
    }

    @Test
    void 도시_이름으로_3개가_차면_나라_이름은_찾지_않는다() {
        given(cityNameRepository.findByPrefix(eq("서"), any(Pageable.class))).willReturn(List.of(
                name(1L, "서울"), name(3L, "서산"), name(4L, "서귀포")));
        given(cityRepository.findAllById(List.of(1L, 3L, 4L))).willReturn(List.of(seoul, seosan,
                city(4L, 1, "서귀포", "Seogwipo", "KR", "대한민국", "Asia/Seoul")));

        cityService.search("서");

        then(cityRepository).should(never()).findByCountryPrefix(any(), any());
    }

    @Test
    void 퍼센트_밑줄만_있으면_찾지_않는다() {
        assertThat(cityService.search("%_")).isEmpty();
        then(cityNameRepository).should(never()).findByPrefix(anyString(), any());
    }

    @Test
    void DB_조회가_실패하면_검색_실패() {
        given(cityNameRepository.findByPrefix(eq("도쿄"), any(Pageable.class))).willThrow(new QueryTimeoutException("x"));

        assertThatThrownBy(() -> cityService.search("도쿄"))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.CITY_SEARCH_FAILED);
    }

    @Test
    void 도시를_고르면_시간대와_지도_제공자를_돌려준다() {
        given(cityRepository.findById(2L)).willReturn(Optional.of(nhaTrang));

        CityResponse res = cityService.select(2L);

        assertThat(res.timezone()).isEqualTo("Asia/Ho_Chi_Minh");
        assertThat(res.mapProvider()).isEqualTo(City.MapProvider.GOOGLE);
        assertThat(res.nameKo()).isEqualTo("냐짱");
    }

    @Test
    void 목록에_없는_도시_ID면_입력값_오류() {
        given(cityRepository.findById(99L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> cityService.select(99L))
                .extracting("errorCode").isEqualTo(ErrorCode.INVALID_INPUT);
    }

    @Test
    void 대한민국은_카카오_그_밖은_구글() {
        assertThat(seoul.getMapProvider()).isEqualTo(City.MapProvider.KAKAO);
        assertThat(nhaTrang.getMapProvider()).isEqualTo(City.MapProvider.GOOGLE);
    }

    private static City city(Long cityId, long geonameId, String nameKo, String nameEn, String countryCode,
                             String countryName, String timezone) {
        City city = City.of(geonameId, nameKo, nameEn, countryCode, countryName, timezone,
                new BigDecimal("37.5"), new BigDecimal("127.0"), 100_000L);
        ReflectionTestUtils.setField(city, "cityId", cityId);
        return city;
    }

    private static CityName name(Long cityId, String text) {
        return CityName.of(cityId, text);
    }
}
