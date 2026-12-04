package com.planmate.route.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.member.service.HomeAddressService;
import com.planmate.place.client.KakaoMapClient;
import com.planmate.place.client.KakaoMapClient.AddressDocument;
import com.planmate.place.client.KakaoMapClient.AddressResult;
import com.planmate.place.client.KakaoMapClient.Document;
import com.planmate.place.client.KakaoMapClient.KeywordResult;
import com.planmate.place.client.ProviderCall;
import com.planmate.place.entity.ApiCallLog;
import com.planmate.place.entity.ApiCallLog.CallType;
import com.planmate.place.repository.ApiCallLogRepository;
import com.planmate.route.dto.PersonalTransferRequest;
import com.planmate.route.dto.PersonalTransferResponse;
import com.planmate.route.dto.PersonalTransferResponse.HomeAddress;
import com.planmate.route.dto.PersonalTransferResponse.Point;
import com.planmate.route.dto.PersonalTransferResponse.RoutePoints;
import com.planmate.route.entity.PersonalTransfer;
import com.planmate.route.entity.PersonalTransfer.Airport;
import com.planmate.route.repository.PersonalTransferRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.Optional;

/**
 * 나의 출발 안내 (RTE-04-01·04-02) + 카카오맵 길찾기 좌표 (RTE-05-01). 약속: contracts/route.yaml
 *
 * 공통 규칙
 * - 요청한 본인 것만 다룬다. 회원 ID는 로그인 정보에서만 받고(요청 값으로 받지 않음), 다른 회원 것을 읽는 길이 없다.
 * - 현재 여행 참여자면 역할과 상관없이 쓸 수 있다(조회 참여자 포함). 참여 종료·휴지통이면 RESOURCE_NOT_ACCESSIBLE.
 * - 출발 공항만 저장한다. 출발 장소(주소)는 저장하지 않고 로그에도 남기지 않는다.
 * - 출발 장소 처음 값은 A의 내 정보 집 주소(ACC-05-02)를 읽기만 한다(HomeAddressService.find, 로그인 회원 본인 ID만 넘김).
 *   집 주소를 바꾸면 다음 조회부터 모든 여행에 바로 반영된다. 없으면(옛 회원) null = "출발 장소 미정"
 *
 * 길찾기 좌표 (RTE-05-01)
 * - 출발 장소 주소 -> 카카오 '주소로 좌표 변환' 첫 결과, 출발 공항 -> 카카오 '키워드로 장소 검색'에서 이름이 정확히 같은 장소.
 *   (공항 좌표는 열 때마다 카카오에서 찾는다, 12/01 결정)
 * - 좌표만 돌려주고 링크는 화면이 만든다. 링크·좌표는 서버에 저장하지 않는다.
 * - 외부 호출마다 API_CALL_LOG에 종류(ROUTE)·결과·응답 시간만 남긴다(주소·공항 이름 없음).
 */
@Service
@RequiredArgsConstructor
public class PersonalTransferService {

    /** RTE-05-01 링크에 보이는 출발 이름. 개인정보 보호로 주소 대신 "집"으로 보인다(12/03 결정) */
    public static final String ORIGIN_NAME = "집";
    /** 출발 장소 주소 최대 글자 수 (MEMBER.ADDRESS 300자보다 작게, 기본 주소만 받음) */
    public static final int ADDRESS_MAX_LENGTH = 200;

    private static final int COORDINATE_SCALE = 7;
    private static final int AIRPORT_SEARCH_SIZE = 15;
    private static final BigDecimal LAT_LIMIT = BigDecimal.valueOf(90);
    private static final BigDecimal LNG_LIMIT = BigDecimal.valueOf(180);

    private final PersonalTransferRepository personalTransferRepository;
    private final TripAccessChecker tripAccessChecker;
    private final KakaoMapClient kakaoMapClient;
    private final ApiCallLogRepository apiCallLogRepository;
    private final HomeAddressService homeAddressService;

    // ===== RTE-04-01·04-02 나의 출발 안내 =====

    /** 나의 출발 안내 (본인 것만). 저장한 공항이 없으면 공항 칸이 비어 있다 */
    @Transactional(readOnly = true)
    public PersonalTransferResponse get(Long tripId, Long memberId) {
        tripAccessChecker.requireParticipant(tripId, memberId);
        Airport airport = personalTransferRepository.findByTripIdAndMemberId(tripId, memberId)
                .map(PersonalTransfer::getAirport)
                .orElse(null);
        return PersonalTransferResponse.of(airport, homeAddressOf(memberId));
    }

    /** RTE-04-01 [저장]: 출발 공항만 본인 전용으로 저장한다(여행 + 회원마다 1행) */
    @Transactional
    public PersonalTransferResponse saveAirport(Long tripId, Long memberId, PersonalTransferRequest request) {
        Airport airport = requireAirport(request == null ? null : request.airportCode());
        tripAccessChecker.requireParticipant(tripId, memberId);
        Optional<PersonalTransfer> existing = personalTransferRepository.findByTripIdAndMemberId(tripId, memberId);
        try {
            if (existing.isPresent()) {
                existing.get().changeAirport(airport);
            } else {
                // 바로 넣어 봐야 같은 회원의 동시 저장(UQ_PERSONAL_TRANSFER_01)을 여기서 잡을 수 있다
                personalTransferRepository.saveAndFlush(PersonalTransfer.create(tripId, memberId, airport));
            }
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(ErrorCode.PERSONAL_TRANSFER_SAVE_FAILED);
        }
        return PersonalTransferResponse.of(airport, homeAddressOf(memberId));
    }

    /**
     * A: 나가기·내보내기(COL-04) 때 그 회원의 이 여행 개인 출발 정보를 지운다. 부르는 쪽 트랜잭션 안에서 지운다.
     * 여행·회원 삭제는 DB가 함께 지운다(ON DELETE CASCADE)라 부를 필요 없다.
     */
    @Transactional
    public void deleteForMember(Long tripId, Long memberId) {
        if (tripId == null || memberId == null) {
            return;
        }
        personalTransferRepository.deleteByTripIdAndMemberId(tripId, memberId);
    }

    // ===== RTE-05-01 카카오맵 길찾기 좌표 =====

    /**
     * 출발 장소 -> 출발 공항 좌표. 외부 호출 중에 DB 연결을 잡아 두지 않게 트랜잭션 밖에서 실행한다.
     * 실패(키 없음·조회 실패·한도 초과·주소나 공항을 못 찾음)는 모두 ROUTE_LINK_FAILED
     * ("지도 서비스를 열지 못했어요. 잠시 후 다시 시도해 주세요.").
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public RoutePoints routePoints(Long tripId, Long memberId, PersonalTransferRequest.RoutePoints request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        String address = requireAddress(request.originAddress());
        Airport airport = requireAirport(request.airportCode());
        tripAccessChecker.requireParticipant(tripId, memberId);
        if (!kakaoMapClient.isConfigured()) {
            throw new BusinessException(ErrorCode.ROUTE_LINK_FAILED); // 호출이 없으니 기록도 없음
        }
        Point origin = findOrigin(address);
        Point destination = findAirport(airport);
        return new RoutePoints(origin, destination);
    }

    // 주소 -> 첫 결과의 좌표
    private Point findOrigin(String address) {
        LocalDateTime calledAt = DateTimeUtil.now();
        long startNanos = System.nanoTime();
        ProviderCall<AddressResult> call = kakaoMapClient.searchAddress(address, 1);
        long responseMs = elapsedMs(startNanos);
        if (!call.succeeded()) {
            recordCall(ApiCallLog.Result.FAIL, responseMs, calledAt);
            throw new BusinessException(ErrorCode.ROUTE_LINK_FAILED);
        }
        Point point = call.body().documentsOrEmpty().stream()
                .map(doc -> toPoint(ORIGIN_NAME, doc))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
        recordCall(point == null ? ApiCallLog.Result.EMPTY : ApiCallLog.Result.OK, responseMs, calledAt);
        if (point == null) {
            throw new BusinessException(ErrorCode.ROUTE_LINK_FAILED);
        }
        return point;
    }

    // 공항 -> 카카오 장소명이 정확히 같은 결과의 좌표 (비슷한 이름의 주차장·정류장을 고르지 않음)
    private Point findAirport(Airport airport) {
        LocalDateTime calledAt = DateTimeUtil.now();
        long startNanos = System.nanoTime();
        ProviderCall<KeywordResult> call = kakaoMapClient.searchKeywordAnywhere(airport.kakaoPlaceName(),
                AIRPORT_SEARCH_SIZE);
        long responseMs = elapsedMs(startNanos);
        if (!call.succeeded()) {
            recordCall(ApiCallLog.Result.FAIL, responseMs, calledAt);
            throw new BusinessException(ErrorCode.ROUTE_LINK_FAILED);
        }
        Point point = call.body().documentsOrEmpty().stream()
                .filter(doc -> doc.placeName() != null && doc.placeName().strip().equals(airport.kakaoPlaceName()))
                .map(doc -> toPoint(airport.kakaoPlaceName(), doc))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
        recordCall(point == null ? ApiCallLog.Result.EMPTY : ApiCallLog.Result.OK, responseMs, calledAt);
        if (point == null) {
            throw new BusinessException(ErrorCode.ROUTE_LINK_FAILED);
        }
        return point;
    }

    // ===== 검사·도우미 =====

    // 앞뒤 공백을 뺀 뒤 1~200자
    private static String requireAddress(String address) {
        if (address == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        String stripped = address.strip();
        int length = stripped.codePointCount(0, stripped.length());
        if (length < 1 || length > ADDRESS_MAX_LENGTH) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return stripped;
    }

    // 공항 15곳 중 하나
    private static Airport requireAirport(String code) {
        return Airport.fromCode(code).orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INPUT));
    }

    // 내 정보 집 주소(A, ACC-05-02). 우편번호·기본 주소가 없거나 탈퇴 처리 중이면 A가 empty -> null = "출발 장소 미정"
    // 참여 확인 뒤에만 부른다(참여자가 아니면 집 주소를 읽지 않음)
    private HomeAddress homeAddressOf(Long memberId) {
        return homeAddressService.find(memberId)
                .map(home -> new HomeAddress(home.zipCode(), home.address(), home.addressDetail()))
                .orElse(null);
    }

    private static Point toPoint(String name, AddressDocument doc) {
        return toPoint(name, doc.y(), doc.x());
    }

    private static Point toPoint(String name, Document doc) {
        return toPoint(name, doc.y(), doc.x());
    }

    // 카카오는 x = 경도, y = 위도(문자열). 비었거나 범위 밖이거나 (0, 0)이면 null
    private static Point toPoint(String name, String y, String x) {
        BigDecimal lat = parse(y);
        BigDecimal lng = parse(x);
        if (lat == null || lng == null
                || lat.abs().compareTo(LAT_LIMIT) > 0 || lng.abs().compareTo(LNG_LIMIT) > 0
                || (lat.signum() == 0 && lng.signum() == 0)) {
            return null;
        }
        return new Point(name, lat.setScale(COORDINATE_SCALE, RoundingMode.HALF_UP),
                lng.setScale(COORDINATE_SCALE, RoundingMode.HALF_UP));
    }

    private static BigDecimal parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void recordCall(ApiCallLog.Result result, long responseMs, LocalDateTime calledAt) {
        apiCallLogRepository.save(ApiCallLog.record(CallType.ROUTE, ApiCallLog.Provider.KAKAO, result, null, 1,
                responseMs, calledAt));
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }
}
