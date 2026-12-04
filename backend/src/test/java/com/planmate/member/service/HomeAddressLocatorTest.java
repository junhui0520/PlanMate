package com.planmate.member.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.member.dto.HomeAddressRequest;
import com.planmate.place.service.PlaceSearchService;
import com.planmate.place.service.PlaceSearchService.AddressLocation;
import com.planmate.place.service.PlaceSearchService.AddressLocation.Status;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** ACC-05-02 집 주소 위치 확인 (C PlaceSearchService.locateAddress 연결) */
@ExtendWith(MockitoExtension.class)
class HomeAddressLocatorTest {

    // 시험용 값 (실제 회원 주소 아님)
    private static final String ZIP_CODE = "12345";
    private static final String ADDRESS = "시험시 시험구 시험로 1";
    private static final String ADDRESS_DETAIL = "101동 202호";

    @Mock
    private PlaceSearchService placeSearchService;

    @InjectMocks
    private HomeAddressLocator homeAddressLocator;

    private final HomeAddressRequest request = new HomeAddressRequest(ZIP_CODE, ADDRESS, ADDRESS_DETAIL);

    @Test
    void 찾으면_예외없이_돌아오고_기본주소만_넘긴다() {
        given(placeSearchService.locateAddress(anyString())).willReturn(new AddressLocation(Status.FOUND, null, false));

        assertThatCode(() -> homeAddressLocator.requireLocated(request)).doesNotThrowAnyException();

        ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
        verify(placeSearchService, times(1)).locateAddress(sent.capture());
        assertThat(sent.getValue()).isEqualTo(ADDRESS);
        assertThat(sent.getValue()).doesNotContain(ZIP_CODE).doesNotContain(ADDRESS_DETAIL);
    }

    @Test
    void 못찾으면_HOME_ADDRESS_NOT_LOCATED() {
        given(placeSearchService.locateAddress(anyString())).willReturn(new AddressLocation(Status.NOT_FOUND, null, false));

        assertThatThrownBy(() -> homeAddressLocator.requireLocated(request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.HOME_ADDRESS_NOT_LOCATED);
    }

    @Test
    void 호출실패면_HOME_ADDRESS_SAVE_FAILED() {
        given(placeSearchService.locateAddress(anyString())).willReturn(new AddressLocation(Status.FAILED, null, false));

        assertThatThrownBy(() -> homeAddressLocator.requireLocated(request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.HOME_ADDRESS_SAVE_FAILED);
    }

    @Test
    void 호출한도초과도_HOME_ADDRESS_SAVE_FAILED() {
        given(placeSearchService.locateAddress(anyString())).willReturn(new AddressLocation(Status.FAILED, null, true));

        assertThatThrownBy(() -> homeAddressLocator.requireLocated(request))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.HOME_ADDRESS_SAVE_FAILED);
    }
}
