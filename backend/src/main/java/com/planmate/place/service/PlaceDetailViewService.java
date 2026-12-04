package com.planmate.place.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.place.client.GoogleMapClient;
import com.planmate.place.client.GoogleMapClient.DetailCall;
import com.planmate.place.client.GoogleMapClient.GooglePlaceDetail;
import com.planmate.place.client.KakaoMapClient;
import com.planmate.place.client.KakaoMapClient.Document;
import com.planmate.place.client.KakaoMapClient.KeywordResult;
import com.planmate.place.client.ProviderCall;
import com.planmate.place.dto.PlaceDetailRequest;
import com.planmate.place.dto.PlaceDetailResponse;
import com.planmate.place.dto.PlaceDetailResponse.Status;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.place.entity.ApiCallLog;
import com.planmate.place.entity.ApiCallLog.CallType;
import com.planmate.place.entity.ApiCallLog.Result;
import com.planmate.place.repository.ApiCallLogRepository;
import com.planmate.trip.dto.CityResponse;
import com.planmate.trip.service.TripService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 장소 상세 화면 (PLC-02-01). 열 때마다 제공자에서 조회하고 저장하지 않는다(장소 상세 캐시 없앰, 11/23 결정).
 * - 국내(카카오): 장소 ID로 조회하는 API가 없어 이름 + 좌표로 키워드 검색을 다시 하고, 같은 장소 ID의 응답을 쓴다
 *   (기능정의서 "검색 응답 정보 + 카카오맵 상세 링크"). 영업시간은 응답에 없어 항상 '정보 없음'.
 * - 해외(구글): Place Details (New)로 이름·주소·좌표·영업시간·전화·웹사이트(사진 제외, 11/05 결정)
 *   + 구글 지도 장소 페이지 링크(googleMapsUri, 화면 [자세히 보기], 12/03 B 요청).
 * - 권장 체류시간은 카테고리 기준값(PlaceDetailService). 숙소·교통은 표시하지 않는다.
 *
 * 권한: 검색과 같이 이 여행의 참여자(B의 TripService.getDetail로 확인).
 * TODO(팀 확인): 기능정의서 권한 칸은 '모든 사용자'. 검색과 같은 이유로 지금은 여행 화면 안에서만 연다(contracts/place.yaml)
 */
@Service
@RequiredArgsConstructor
public class PlaceDetailViewService {

    /** 카카오에서 다시 찾을 때 반경(m). 좌표가 카카오에서 받은 값이라 거의 같은 자리에 있다 */
    static final int KAKAO_LOOKUP_RADIUS_METERS = 1_000;
    /** 카카오 장소 상세 페이지 (검색 응답 place_url과 같은 주소) */
    static final String KAKAO_PLACE_URL = "https://place.map.kakao.com/";

    private static final int PLACE_ID_MAX_LENGTH = 300;
    // 카카오 검색어 길이 (검색 PLC-01-01과 같은 50자)
    private static final int NAME_QUERY_MAX_LENGTH = PlaceSearchService.QUERY_MAX_LENGTH;
    private static final int URL_MAX_LENGTH = 2_000;
    private static final Pattern KAKAO_PLACE_ID = Pattern.compile("[0-9]{1,20}");
    // 구글 자동완성 세션 토큰 (PlaceSearchService와 같은 규칙)
    private static final Pattern SESSION_TOKEN = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final BigDecimal LAT_LIMIT = BigDecimal.valueOf(90);
    private static final BigDecimal LNG_LIMIT = BigDecimal.valueOf(180);

    private final TripService tripService;
    private final KakaoMapClient kakaoMapClient;
    private final GoogleMapClient googleMapClient;
    private final PlaceSearchService placeSearchService;
    private final PlaceDetailService placeDetailService;
    private final ApiCallLogRepository apiCallLogRepository;

    /**
     * 장소 상세 1건. 외부 호출 중에 DB 연결을 잡아 두지 않게 트랜잭션 밖에서 실행한다.
     * - 잘못된 입력: 400 INVALID_INPUT (여행 도시의 지도 제공자와 다른 제공자 포함)
     * - 조회 실패·키 없음: 502 PLACE_SEARCH_FAILED, 한도 초과: 429 PLACE_SEARCH_RATE_LIMITED
     *   (화면은 서버 문구 대신 "장소 정보를 불러오지 못했어요." [다시 시도])
     * - 사라진 장소(구글 NOT_FOUND): 오류가 아니라 status = GONE
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PlaceDetailResponse getDetail(PlaceDetailRequest request, Long memberId) {
        if (request == null || request.tripId() == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        Provider provider = providerOf(request.provider());
        String placeId = placeIdOf(request.placeId());
        String sessionToken = sessionTokenOf(request.sessionToken());

        CityResponse city = tripService.getDetail(request.tripId(), memberId).city();
        if (city == null || city.mapProvider() == null || !city.mapProvider().name().equals(provider.name())) {
            // 한 여행 안에서 제공자를 섞지 않는다(국내 여행에서 구글 장소 상세를 부르지 않음)
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return provider == Provider.KAKAO
                ? kakao(placeId, request)
                : google(placeId, sessionToken);
    }

    // ===== 국내: 카카오 검색 응답 + 카카오맵 상세 링크 =====

    private PlaceDetailResponse kakao(String placeId, PlaceDetailRequest request) {
        if (!kakaoMapClient.isConfigured()) {
            throw new BusinessException(ErrorCode.PLACE_SEARCH_FAILED); // 검색과 같이 키가 없으면 조회 실패
        }
        String link = KAKAO_PLACE_ID.matcher(placeId).matches() ? KAKAO_PLACE_URL + placeId : null;
        String query = nameQueryOf(request.name());
        Category requestCategory = categoryOf(request.category());
        if (query == null || !isValidCoordinate(request.lat(), request.lng())) {
            // 이름·좌표가 없으면 다시 찾을 수 없다. 화면은 누른 장소 값 + 카카오맵 링크
            return new PlaceDetailResponse(Status.OK, null, null, null, null, null, link,
                    stayOf(requestCategory), Provider.KAKAO);
        }

        LocalDateTime calledAt = DateTimeUtil.now();
        long startNanos = System.nanoTime();
        ProviderCall<KeywordResult> call = kakaoMapClient.searchKeyword(query, request.lat(), request.lng(),
                KAKAO_LOOKUP_RADIUS_METERS, 1, KakaoMapClient.MAX_SIZE);
        long responseMs = elapsedMs(startNanos);
        if (!call.succeeded()) {
            recordCall(ApiCallLog.Provider.KAKAO, Result.FAIL, responseMs, calledAt);
            throw failure(call.rateLimited());
        }
        Document found = call.body().documentsOrEmpty().stream()
                .filter(doc -> placeId.equals(doc.id()))
                .findFirst()
                .orElse(null);
        recordCall(ApiCallLog.Provider.KAKAO, found == null ? Result.EMPTY : Result.OK, responseMs, calledAt);
        if (found == null) {
            // 이름이 바뀌었거나 검색 결과에서 밀려난 경우. 카카오에는 장소 ID 조회가 없어 사라졌다고 단정하지 않는다
            return new PlaceDetailResponse(Status.OK, null, null, null, null, null, link,
                    stayOf(requestCategory), Provider.KAKAO);
        }
        PlaceResponse place = placeSearchService.standardizeKakao(found.id(), found.placeName(),
                found.roadAddressName(), found.addressName(), found.x(), found.y(),
                found.categoryGroupCode(), found.categoryName(), calledAt);
        return new PlaceDetailResponse(Status.OK, place, blankToNull(found.phone()), null, null, null,
                link != null ? link : kakaoUrlOf(found.placeUrl()),
                stayOf(place.category()), Provider.KAKAO);
    }

    // ===== 해외: 구글 Place Details (New) =====

    private PlaceDetailResponse google(String placeId, String sessionToken) {
        if (!googleMapClient.isConfigured()) {
            throw new BusinessException(ErrorCode.PLACE_SEARCH_FAILED);
        }
        if (!GoogleMapClient.isValidPlaceId(placeId)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        LocalDateTime calledAt = DateTimeUtil.now();
        long startNanos = System.nanoTime();
        DetailCall call = googleMapClient.getPlaceDetail(placeId, sessionToken);
        long responseMs = elapsedMs(startNanos);
        if (call.notFound()) {
            recordCall(ApiCallLog.Provider.GOOGLE, Result.EMPTY, responseMs, calledAt);
            return new PlaceDetailResponse(Status.GONE, null, null, null, null, null, null, null, Provider.GOOGLE);
        }
        if (!call.succeeded()) {
            recordCall(ApiCallLog.Provider.GOOGLE, Result.FAIL, responseMs, calledAt);
            throw failure(call.rateLimited());
        }
        recordCall(ApiCallLog.Provider.GOOGLE, Result.OK, responseMs, calledAt);
        GooglePlaceDetail detail = call.place();
        // 상세의 지도 이동·즐겨찾기·후보 추가가 같은 장소 ID를 쓰도록 누른 장소 ID 그대로 (기능정의서 완료 기준)
        PlaceResponse place = placeSearchService.standardizeGoogle(placeId, detail.placeName(),
                detail.formattedAddress(), detail.latitude(), detail.longitude(),
                detail.primaryType(), detail.types(), calledAt);
        return new PlaceDetailResponse(Status.OK, place, blankToNull(detail.internationalPhoneNumber()),
                OpeningHoursText.format(detail.regularOpeningHours()), OpeningHoursText.closedDays(detail.regularOpeningHours()),
                webUrlOf(detail.websiteUri()), webUrlOf(detail.googleMapsUri()),
                stayOf(place.category()), Provider.GOOGLE);
    }

    // ===== 입력 확인 =====

    private static Provider providerOf(String value) {
        if (value != null) {
            String code = value.strip().toUpperCase(Locale.ROOT);
            if (code.equals(Provider.KAKAO.name())) {
                return Provider.KAKAO;
            }
            if (code.equals(Provider.GOOGLE.name())) {
                return Provider.GOOGLE;
            }
        }
        throw new BusinessException(ErrorCode.INVALID_INPUT); // ADDRESS·빈 값·모르는 값
    }

    private static String placeIdOf(String value) {
        if (value == null || value.isBlank() || value.length() > PLACE_ID_MAX_LENGTH
                || value.chars().anyMatch(Character::isWhitespace)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return value;
    }

    private static String sessionTokenOf(String value) {
        if (value == null) {
            return null;
        }
        if (!SESSION_TOKEN.matcher(value).matches()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return value;
    }

    // 카카오 검색어: 앞뒤 공백 뺀 이름, 50자까지
    private static String nameQueryOf(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String query = name.strip();
        return query.length() > NAME_QUERY_MAX_LENGTH ? query.substring(0, NAME_QUERY_MAX_LENGTH) : query;
    }

    // 카테고리 코드. 비었거나 모르는 값이면 null(권장 체류시간을 보여 주지 않음)
    private static Category categoryOf(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        for (Category category : Category.values()) {
            if (category.name().equals(value.strip())) {
                return category;
            }
        }
        return null;
    }

    private static boolean isValidCoordinate(BigDecimal lat, BigDecimal lng) {
        return lat != null && lng != null
                && lat.abs().compareTo(LAT_LIMIT) <= 0 && lng.abs().compareTo(LNG_LIMIT) <= 0
                && !(lat.signum() == 0 && lng.signum() == 0); // (0, 0) = 위치 미확인
    }

    // ===== 도우미 =====

    // 권장 체류시간. 카테고리를 모르면 보여 주지 않는다(기타 60분으로 짐작하지 않음). 숙소·교통은 기준값이 없어 null
    private Integer stayOf(Category category) {
        return category == null ? null : placeDetailService.getRecommendedStayMinutes(category);
    }

    // 웹사이트는 http·https 주소만 연다(다른 방식의 링크를 화면에 넣지 않음)
    static String webUrlOf(String url) {
        if (url == null || url.isBlank() || url.length() > URL_MAX_LENGTH) {
            return null;
        }
        String value = url.strip();
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://") ? value : null;
    }

    // 카카오 place_url은 카카오맵 장소 페이지 주소일 때만 쓴다
    private static String kakaoUrlOf(String url) {
        String value = webUrlOf(url);
        if (value == null) {
            return null;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.startsWith("https://place.map.kakao.com/") || lower.startsWith("http://place.map.kakao.com/")
                ? value : null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static BusinessException failure(boolean rateLimited) {
        return new BusinessException(rateLimited ? ErrorCode.PLACE_SEARCH_RATE_LIMITED : ErrorCode.PLACE_SEARCH_FAILED);
    }

    private void recordCall(ApiCallLog.Provider provider, Result result, long responseMs, LocalDateTime calledAt) {
        apiCallLogRepository.save(ApiCallLog.record(CallType.PLACE, provider, result, null, 1, responseMs, calledAt));
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }
}
