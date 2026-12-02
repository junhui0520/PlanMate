package com.planmate.route.dto;

import com.planmate.route.entity.PersonalTransfer.Airport;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

/**
 * 나의 출발 안내 (RTE-04-01·04-02). 요청한 본인 것만 담는다. 약속: contracts/route.yaml
 *
 * @param airportCode 저장된 출발 공항 코드. 아직 없으면 null
 * @param airportName 저장된 출발 공항 이름 (예: "인천공항"). 아직 없으면 null
 * @param homeAddress 내 정보 집 주소(A, ACC-05-02). 출발 장소 처음 값. 없으면 null -> 카드 "출발 장소 미정"
 * @param airports    고를 수 있는 공항 15곳 (가나다순)
 */
public record PersonalTransferResponse(
        String airportCode,
        String airportName,
        HomeAddress homeAddress,
        List<AirportOption> airports) {

    /** 공항 15곳 목록 (Airport 선언 순서 = 가나다순) */
    public static final List<AirportOption> AIRPORT_OPTIONS = Arrays.stream(Airport.values())
            .map(airport -> new AirportOption(airport.name(), airport.displayName()))
            .toList();

    public static PersonalTransferResponse of(Airport airport, HomeAddress homeAddress) {
        return new PersonalTransferResponse(
                airport == null ? null : airport.name(),
                airport == null ? null : airport.displayName(),
                homeAddress,
                AIRPORT_OPTIONS);
    }

    /** 공항 하나 (코드·화면 이름) */
    public record AirportOption(String code, String name) {
    }

    /**
     * 집 주소 (ACC-05-02와 같은 형식). 우편번호·기본 주소는 카카오 우편번호 서비스 값, 나머지 주소는 직접 입력(없으면 null).
     * PersonalTransferService가 A의 HomeAddressService.find로 채운다
     */
    public record HomeAddress(String zipCode, String address, String addressDetail) {
    }

    /**
     * 카카오맵 길찾기 좌표 (RTE-05-01). 화면이 https://map.kakao.com/link/from/이름,위도,경도/to/이름,위도,경도 를 만든다.
     * 서버·로그에 저장하지 않는다.
     */
    public record RoutePoints(Point origin, Point destination) {
    }

    /** 길찾기 한쪽 끝: 지도에 보일 이름과 좌표 (소수 7자리) */
    public record Point(String name, BigDecimal lat, BigDecimal lng) {
    }
}
