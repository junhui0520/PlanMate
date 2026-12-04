package com.planmate.place.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.place.client.KakaoMapClient;
import com.planmate.place.client.KakaoMapClient.AddressDocument;
import com.planmate.place.client.KakaoMapClient.AddressResult;
import com.planmate.place.client.ProviderCall;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.place.entity.ApiCallLog;
import com.planmate.place.entity.ApiCallLog.CallType;
import com.planmate.place.entity.ApiCallLog.Result;
import com.planmate.place.repository.ApiCallLogRepository;
import com.planmate.place.service.PlaceSearchService.AddressLocation;
import com.planmate.place.service.PlaceSearchService.AddressLocation.Status;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

/** PLC-01-02 주소 위치 확인 (A 가입·내 정보 집 주소 저장 전, ACC-05-02) */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PlaceSearchServiceAddressTest {

    private static final String HOME = "서울 강서구 하늘길 112";

    @Mock
    private KakaoMapClient kakaoMapClient;
    @Mock
    private ApiCallLogRepository apiCallLogRepository;

    @InjectMocks
    private PlaceSearchService service;

    private void configured() {
        given(kakaoMapClient.isConfigured()).willReturn(true);
    }

    private ApiCallLog savedLog() {
        ArgumentCaptor<ApiCallLog> saved = ArgumentCaptor.forClass(ApiCallLog.class);
        then(apiCallLogRepository).should().save(saved.capture());
        return saved.getValue();
    }

    @Test
    void 첫_결과의_좌표를_돌려주고_OK로_기록한다() {
        configured();
        given(kakaoMapClient.searchAddress(HOME, 1)).willReturn(ProviderCall.ok(new AddressResult(null,
                List.of(new AddressDocument(HOME, "126.8032", "37.5586")))));

        AddressLocation location = service.locateAddress("  " + HOME + "  ");

        assertThat(location.status()).isEqualTo(Status.FOUND);
        assertThat(location.place().provider()).isEqualTo(Provider.ADDRESS);
        assertThat(location.place().placeId()).isNull();
        assertThat(location.place().address()).isEqualTo(HOME);
        assertThat(location.place().lat()).isEqualTo(new BigDecimal("37.5586000"));
        assertThat(location.place().lng()).isEqualTo(new BigDecimal("126.8032000"));
        ApiCallLog log = savedLog();
        assertThat(log.getCallType()).isEqualTo(CallType.PLACE);
        assertThat(log.getProvider()).isEqualTo(ApiCallLog.Provider.KAKAO);
        assertThat(log.getResult()).isEqualTo(Result.OK);
    }

    @Test
    void 결과가_없으면_못_찾음_EMPTY로_기록한다() {
        configured();
        given(kakaoMapClient.searchAddress(anyString(), anyInt()))
                .willReturn(ProviderCall.ok(new AddressResult(null, null)));

        AddressLocation location = service.locateAddress(HOME);

        assertThat(location.status()).isEqualTo(Status.NOT_FOUND);
        assertThat(location.place()).isNull();
        assertThat(savedLog().getResult()).isEqualTo(Result.EMPTY);
    }

    @Test
    void 첫_결과_좌표가_비었거나_영영이면_못_찾음() {
        configured();
        given(kakaoMapClient.searchAddress(anyString(), anyInt())).willReturn(ProviderCall.ok(new AddressResult(null,
                List.of(new AddressDocument(HOME, "0", "0")))));

        assertThat(service.locateAddress(HOME).status()).isEqualTo(Status.NOT_FOUND);
        assertThat(savedLog().getResult()).isEqualTo(Result.EMPTY);
    }

    @Test
    void 호출이_실패하면_호출_실패_FAIL로_기록한다() {
        configured();
        given(kakaoMapClient.searchAddress(anyString(), anyInt())).willReturn(ProviderCall.failed());

        AddressLocation location = service.locateAddress(HOME);

        assertThat(location.status()).isEqualTo(Status.FAILED);
        assertThat(location.rateLimited()).isFalse();
        assertThat(savedLog().getResult()).isEqualTo(Result.FAIL);
    }

    @Test
    void 호출_한도_초과도_호출_실패이고_한도_초과로_표시한다() {
        configured();
        given(kakaoMapClient.searchAddress(anyString(), anyInt())).willReturn(ProviderCall.limited());

        AddressLocation location = service.locateAddress(HOME);

        assertThat(location.status()).isEqualTo(Status.FAILED);
        assertThat(location.rateLimited()).isTrue();
    }

    @Test
    void 키가_없으면_부르지_않고_호출_실패_기록도_없다() {
        given(kakaoMapClient.isConfigured()).willReturn(false);

        assertThat(service.locateAddress(HOME).status()).isEqualTo(Status.FAILED);
        then(kakaoMapClient).should(never()).searchAddress(anyString(), anyInt());
        then(apiCallLogRepository).should(never()).save(any());
    }

    @Test
    void 빈_주소는_입력값_오류() {
        assertThatThrownBy(() -> service.locateAddress("   "))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_INPUT);
        assertThatThrownBy(() -> service.locateAddress(null)).isInstanceOf(BusinessException.class);
    }
}
