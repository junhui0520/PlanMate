package com.planmate.route.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.member.dto.HomeAddressResponse;
import com.planmate.member.service.HomeAddressService;
import com.planmate.place.client.KakaoMapClient;
import com.planmate.place.client.KakaoMapClient.AddressDocument;
import com.planmate.place.client.KakaoMapClient.AddressResult;
import com.planmate.place.client.KakaoMapClient.Document;
import com.planmate.place.client.KakaoMapClient.KeywordResult;
import com.planmate.place.client.ProviderCall;
import com.planmate.place.repository.ApiCallLogRepository;
import com.planmate.route.dto.PersonalTransferRequest;
import com.planmate.route.dto.PersonalTransferResponse;
import com.planmate.route.dto.PersonalTransferResponse.HomeAddress;
import com.planmate.route.entity.PersonalTransfer;
import com.planmate.route.entity.PersonalTransfer.Airport;
import com.planmate.route.repository.PersonalTransferRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

/** RTE-04-01·04-02 나의 출발 안내, RTE-05-01 카카오맵 길찾기 좌표 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PersonalTransferServiceTest {

    private static final Long TRIP_ID = 12L;
    private static final Long MEMBER_ID = 1L;
    private static final String HOME = "서울 강서구 하늘길 112";

    @Mock
    private PersonalTransferRepository personalTransferRepository;
    @Mock
    private TripAccessChecker tripAccessChecker;
    @Mock
    private KakaoMapClient kakaoMapClient;
    @Mock
    private ApiCallLogRepository apiCallLogRepository;
    @Mock
    private HomeAddressService homeAddressService;

    @InjectMocks
    private PersonalTransferService service;

    // ===== 나의 출발 안내 =====

    @Test
    void 저장한_공항이_없으면_공항_칸이_비어_있고_공항_15곳_목록이_온다() {
        given(personalTransferRepository.findByTripIdAndMemberId(TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());

        PersonalTransferResponse response = service.get(TRIP_ID, MEMBER_ID);

        then(tripAccessChecker).should().requireParticipant(TRIP_ID, MEMBER_ID);
        assertThat(response.airportCode()).isNull();
        assertThat(response.airportName()).isNull();
        assertThat(response.airports()).hasSize(15);
        // 가나다순: 광주 ... 포항경주
        assertThat(response.airports().getFirst().name()).isEqualTo("광주공항");
        assertThat(response.airports().getLast().name()).isEqualTo("포항경주공항");
    }

    @Test
    void 참여자가_아니면_읽을_수_없다() {
        willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE))
                .given(tripAccessChecker).requireParticipant(TRIP_ID, MEMBER_ID);

        assertThatThrownBy(() -> service.get(TRIP_ID, MEMBER_ID))
                .isInstanceOf(BusinessException.class);
        then(personalTransferRepository).should(never()).findByTripIdAndMemberId(any(), any());
        then(homeAddressService).should(never()).find(any()); // 집 주소도 읽지 않는다
    }

    @Test
    void 내_정보_집_주소가_있으면_출발_장소_처음_값으로_온다() {
        given(personalTransferRepository.findByTripIdAndMemberId(TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());
        given(homeAddressService.find(MEMBER_ID))
                .willReturn(Optional.of(new HomeAddressResponse("07505", HOME, "101동 1001호")));

        PersonalTransferResponse response = service.get(TRIP_ID, MEMBER_ID);

        assertThat(response.homeAddress()).isEqualTo(new HomeAddress("07505", HOME, "101동 1001호"));
        then(homeAddressService).should().find(MEMBER_ID); // 로그인 회원 본인 것만
    }

    @Test
    void 집_주소가_없으면_null이라_출발_장소_미정() {
        given(personalTransferRepository.findByTripIdAndMemberId(TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());
        given(homeAddressService.find(MEMBER_ID)).willReturn(Optional.empty());

        assertThat(service.get(TRIP_ID, MEMBER_ID).homeAddress()).isNull();
    }

    @Test
    void 나머지_주소가_없어도_우편번호와_기본_주소는_온다() {
        given(personalTransferRepository.findByTripIdAndMemberId(TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());
        given(homeAddressService.find(MEMBER_ID)).willReturn(Optional.of(new HomeAddressResponse("07505", HOME, null)));

        assertThat(service.get(TRIP_ID, MEMBER_ID).homeAddress()).isEqualTo(new HomeAddress("07505", HOME, null));
    }

    @Test
    void 처음_저장하면_새로_넣고_다시_저장하면_공항만_바꾼다() {
        given(personalTransferRepository.findByTripIdAndMemberId(TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());

        PersonalTransferResponse created = service.saveAirport(TRIP_ID, MEMBER_ID, new PersonalTransferRequest("GMP"));

        ArgumentCaptor<PersonalTransfer> saved = ArgumentCaptor.forClass(PersonalTransfer.class);
        then(personalTransferRepository).should().saveAndFlush(saved.capture());
        assertThat(saved.getValue().getAirport()).isEqualTo(Airport.GMP);
        assertThat(saved.getValue().getMemberId()).isEqualTo(MEMBER_ID);
        assertThat(created.airportName()).isEqualTo("김포공항");

        PersonalTransfer existing = PersonalTransfer.create(TRIP_ID, MEMBER_ID, Airport.GMP);
        given(personalTransferRepository.findByTripIdAndMemberId(TRIP_ID, MEMBER_ID)).willReturn(Optional.of(existing));

        given(homeAddressService.find(MEMBER_ID)).willReturn(Optional.of(new HomeAddressResponse("07505", HOME, null)));
        PersonalTransferResponse changed = service.saveAirport(TRIP_ID, MEMBER_ID, new PersonalTransferRequest("ICN"));

        assertThat(existing.getAirport()).isEqualTo(Airport.ICN);
        assertThat(changed.airportCode()).isEqualTo("ICN");
        assertThat(changed.airportName()).isEqualTo("인천공항");
        assertThat(changed.homeAddress()).isEqualTo(new HomeAddress("07505", HOME, null)); // 저장 응답에도 집 주소
    }

    @Test
    void 목록에_없는_공항은_저장하지_않는다() {
        assertThatThrownBy(() -> service.saveAirport(TRIP_ID, MEMBER_ID, new PersonalTransferRequest("NRT")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        assertThatThrownBy(() -> service.saveAirport(TRIP_ID, MEMBER_ID, new PersonalTransferRequest(null)))
                .isInstanceOf(BusinessException.class);
        then(personalTransferRepository).should(never()).saveAndFlush(any());
    }

    @Test
    void 같은_회원이_동시에_처음_저장해_겹치면_저장_실패_문구() {
        given(personalTransferRepository.findByTripIdAndMemberId(TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());
        given(personalTransferRepository.saveAndFlush(any())).willThrow(new DataIntegrityViolationException("UQ"));

        assertThatThrownBy(() -> service.saveAirport(TRIP_ID, MEMBER_ID, new PersonalTransferRequest("GMP")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PERSONAL_TRANSFER_SAVE_FAILED));
    }

    // ===== 카카오맵 길찾기 좌표 =====

    @Test
    void 주소와_공항을_좌표로_바꾸고_공항은_이름이_정확히_같은_장소를_고른다() {
        given(kakaoMapClient.isConfigured()).willReturn(true);
        given(kakaoMapClient.searchAddress(eq(HOME), anyInt())).willReturn(ProviderCall.ok(new AddressResult(null,
                List.of(new AddressDocument(HOME, "126.8032", "37.5586")))));
        given(kakaoMapClient.searchKeywordAnywhere(eq("김포국제공항 국내선"), anyInt())).willReturn(ProviderCall.ok(
                new KeywordResult(null, List.of(
                        document("김포국제공항 국내선 제1주차장", "126.80", "37.56"),
                        document("김포국제공항 국내선", "126.8019", "37.5587")))));

        PersonalTransferResponse.RoutePoints points = service.routePoints(TRIP_ID, MEMBER_ID,
                new PersonalTransferRequest.RoutePoints("  " + HOME + "  ", "GMP"));

        then(tripAccessChecker).should().requireParticipant(TRIP_ID, MEMBER_ID);
        assertThat(points.origin().name()).isEqualTo(PersonalTransferService.ORIGIN_NAME); // 주소는 링크에 넣지 않음
        assertThat(points.origin().lat()).isEqualByComparingTo(new BigDecimal("37.5586"));
        assertThat(points.origin().lng()).isEqualByComparingTo(new BigDecimal("126.8032"));
        assertThat(points.destination().name()).isEqualTo("김포국제공항 국내선");
        assertThat(points.destination().lat()).isEqualByComparingTo(new BigDecimal("37.5587"));
        assertThat(points.destination().lat().scale()).isEqualTo(7);
    }

    @Test
    void 주소를_못_찾거나_공항이_정확히_없거나_조회에_실패하면_지도_연결_실패() {
        given(kakaoMapClient.isConfigured()).willReturn(true);
        PersonalTransferRequest.RoutePoints request = new PersonalTransferRequest.RoutePoints(HOME, "GMP");

        // 주소 결과 없음
        given(kakaoMapClient.searchAddress(anyString(), anyInt()))
                .willReturn(ProviderCall.ok(new AddressResult(null, List.of())));
        assertRouteLinkFailed(request);

        // 공항: 이름이 정확히 같은 장소가 없음 (주차장만)
        given(kakaoMapClient.searchAddress(anyString(), anyInt())).willReturn(ProviderCall.ok(new AddressResult(null,
                List.of(new AddressDocument(HOME, "126.8032", "37.5586")))));
        given(kakaoMapClient.searchKeywordAnywhere(anyString(), anyInt())).willReturn(ProviderCall.ok(
                new KeywordResult(null, List.of(document("김포국제공항 국내선 제1주차장", "126.80", "37.56")))));
        assertRouteLinkFailed(request);

        // 조회 실패·한도 초과
        given(kakaoMapClient.searchKeywordAnywhere(anyString(), anyInt())).willReturn(ProviderCall.limited());
        assertRouteLinkFailed(request);

        // 키 없음: 부르지 않음
        given(kakaoMapClient.isConfigured()).willReturn(false);
        assertRouteLinkFailed(request);
    }

    @Test
    void 주소나_공항이_비었거나_틀리면_입력값_오류() {
        assertThatThrownBy(() -> service.routePoints(TRIP_ID, MEMBER_ID,
                new PersonalTransferRequest.RoutePoints("   ", "GMP")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        assertThatThrownBy(() -> service.routePoints(TRIP_ID, MEMBER_ID,
                new PersonalTransferRequest.RoutePoints(HOME, "XXX")))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        then(kakaoMapClient).should(never()).searchAddress(anyString(), anyInt());
    }

    @Test
    void 나가기_내보내기_때_그_여행의_그_회원_것만_지운다() {
        service.deleteForMember(TRIP_ID, MEMBER_ID);

        then(personalTransferRepository).should().deleteByTripIdAndMemberId(TRIP_ID, MEMBER_ID);
    }

    private void assertRouteLinkFailed(PersonalTransferRequest.RoutePoints request) {
        assertThatThrownBy(() -> service.routePoints(TRIP_ID, MEMBER_ID, request))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ROUTE_LINK_FAILED));
    }

    private static Document document(String placeName, String x, String y) {
        return new Document("1", placeName, null, "교통,수송 > 교통시설 > 공항", null, null, x, y);
    }
}
