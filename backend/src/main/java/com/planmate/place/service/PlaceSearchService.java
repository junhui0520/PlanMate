package com.planmate.place.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.place.client.GoogleMapClient;
import com.planmate.place.client.GoogleMapClient.AutocompleteResult;
import com.planmate.place.client.GoogleMapClient.GooglePlace;
import com.planmate.place.client.GoogleMapClient.PlacePrediction;
import com.planmate.place.client.GoogleMapClient.Suggestion;
import com.planmate.place.client.GoogleMapClient.TextSearchResult;
import com.planmate.place.client.KakaoMapClient;
import com.planmate.place.client.KakaoMapClient.AddressDocument;
import com.planmate.place.client.KakaoMapClient.AddressResult;
import com.planmate.place.client.KakaoMapClient.Document;
import com.planmate.place.client.KakaoMapClient.KeywordResult;
import com.planmate.place.client.ProviderCall;
import com.planmate.place.dto.PlaceResponse;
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
import com.planmate.trip.service.TripService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 장소 키워드 검색·자동완성·정보 표준화 (PLC-01).
 *
 * 키워드 검색·자동완성 (PLC-01-01)
 * - 여행 도시의 지도 제공자를 그대로 쓴다(국내 카카오 / 해외 구글, 한 여행 안에서 섞지 않음).
 * - 여행 도시 중심 반경 20km 우선. 해외는 한국어로 요청(없으면 현지어 그대로).
 * - 검색 10개씩(nextCursor로 다음 10개), 자동완성 최대 5개. 국내 자동완성도 카카오 키워드 검색을 쓴다.
 * - 장소 ID·좌표가 없는 결과는 빼고 뺀 수만 API_CALL_LOG에 남긴다.
 * - 정상 응답 + 0건 = '결과 없음'(빈 목록), 오류·시간 초과 = PLACE_SEARCH_FAILED, 호출 한도 초과 = PLACE_SEARCH_RATE_LIMITED.
 *   실패를 빈 결과로 돌려주지 않는다.
 * - 여행 참여자인지와 여행 도시는 B의 TripService.getDetail로 확인한다(참여자가 아니면 그쪽에서 404).
 *
 * 표준화 규칙 (PLC-01-02)
 * - 카카오는 x = 경도, y = 위도(문자열)라 순서를 바꿔 숫자 lat·lng로 만든다.
 * - 좌표는 소수 7자리. 위도 -90~90, 경도 -180~180.
 * - 비었거나 (0, 0)이거나 범위를 벗어난 좌표는 lat·lng 둘 다 null = '위치 미확인' (임의 좌표를 넣지 않음).
 * - 주소는 도로명 우선.
 * - 조회 시각(fetchedAt)은 부르는 쪽이 DateTimeUtil.now()로 넘긴다.
 *
 * 주소 위치 확인 (PLC-01-02, A 가입·내 정보 집 주소 ACC-05-02가 부름): locateAddress
 */
@Service
@RequiredArgsConstructor
public class PlaceSearchService {

    /** PLC-01-02 도시 중심에서 이 거리를 넘으면 경고만 표시 (저장은 허용, 근교 포함 여행) */
    public static final long FAR_DISTANCE_METERS = 100_000L;

    private static final int COORDINATE_SCALE = 7;
    private static final BigDecimal LAT_LIMIT = BigDecimal.valueOf(90);
    private static final BigDecimal LNG_LIMIT = BigDecimal.valueOf(180);
    private static final double EARTH_RADIUS_METERS = 6_371_000d;

    /** PLC-01-01 검색어 최대 글자 수 (앞뒤 공백을 뺀 뒤) */
    public static final int QUERY_MAX_LENGTH = 50;
    /** PLC-01-01 검색 결과는 10개씩 */
    public static final int SEARCH_PAGE_SIZE = 10;
    /** PLC-01-01 자동완성 후보 최대 5개 */
    public static final int SUGGESTION_SIZE = 5;
    /** PLC-01-01 여행 도시 중심 반경 20km 우선 (카카오 검색 반경 최대값과 같음) */
    public static final int SEARCH_RADIUS_METERS = 20_000;

    // 구글 다음 페이지 토큰을 받을 때 막는 길이 (토큰 형식은 문서에 없어 넉넉히)
    private static final int CURSOR_MAX_LENGTH = 2048;
    // 화면이 검색 세션마다 만드는 구글 자동완성 세션 토큰 (crypto.randomUUID() = 36자)
    private static final Pattern SESSION_TOKEN = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    // ===== PLC-01-02 카테고리 대응표 (사용자 확정 11/28) =====
    // 카카오 코드값은 카카오맵 REST API '키워드로 장소 검색'의 CategoryGroupCode 표,
    // 구글 유형 이름은 Places API(New) '장소 유형' 표 A와 대조했다(11/28).
    // 단, 카카오 분류명 "교통,수송"은 문서에 없어 실제 응답으로 확인해야 한다.

    // 카카오 category_group_code -> 내부 코드. 표에 없는 코드(CS2 편의점 등)는 ETC
    private static final Map<String, Category> KAKAO_GROUP_CATEGORY = Map.of(
            "AT4", Category.ATTRACTION, // 관광명소
            "CT1", Category.ATTRACTION, // 문화시설
            "FD6", Category.FOOD,       // 음식점
            "CE7", Category.CAFE,       // 카페
            "MT1", Category.SHOPPING,   // 대형마트
            "AD5", Category.LODGING,    // 숙박
            "SW8", Category.TRANSPORT); // 지하철역

    // 공항·기차역은 카카오 그룹 코드가 없어 분류명(category_name) 앞부분으로 판단
    private final KakaoMapClient kakaoMapClient;
    private final GoogleMapClient googleMapClient;
    private final ApiCallLogRepository apiCallLogRepository;
    private final TripService tripService;

    private static final String KAKAO_TRANSPORT_NAME_PREFIX = "교통,수송";

    // 구글 Places API(New) 장소 유형 -> 내부 코드. primaryType을 먼저 보고, 해당 없으면 types를 앞에서부터 본다
    private static final Set<String> GOOGLE_TRANSPORT = Set.of(
            "airport", "international_airport", "train_station", "subway_station",
            "light_rail_station", "bus_station", "transit_station");
    private static final Set<String> GOOGLE_LODGING = Set.of(
            "lodging", "hotel", "motel", "hostel", "resort_hotel", "guest_house", "bed_and_breakfast",
            "inn", "japanese_inn", "budget_japanese_inn", "extended_stay_hotel", "private_guest_room");
    private static final Set<String> GOOGLE_CAFE = Set.of(
            "cafe", "coffee_shop", "tea_house", "cat_cafe", "dog_cafe", "coffee_roastery", "coffee_stand",
            "bakery", "dessert_shop", "cake_shop", "pastry_shop", "ice_cream_shop", "donut_shop");
    private static final Set<String> GOOGLE_FOOD = Set.of(
            "restaurant", "steak_house", "diner", "bistro", "food_court", "cafeteria", "deli",
            "gastropub", "noodle_shop", "sandwich_shop", "kebab_shop"); // + "_restaurant"로 끝나는 유형
    private static final Set<String> GOOGLE_SHOPPING = Set.of(
            "shopping_mall", "department_store", "market", "supermarket", "store",
            "gift_shop", "flea_market", "farmers_market", "hypermarket", "discount_supermarket"); // + "_store"로 끝나는 유형
    private static final Set<String> GOOGLE_ATTRACTION = Set.of(
            "tourist_attraction", "museum", "art_gallery", "park", "amusement_park",
            "aquarium", "zoo", "national_park", "historical_landmark",
            "historical_place", "cultural_landmark", "monument", "castle", "art_museum", "history_museum",
            "observation_deck", "botanical_garden", "garden", "plaza", "beach", "scenic_spot",
            "buddhist_temple", "shinto_shrine", "city_park", "state_park", "water_park", "wildlife_park");
    // 편의점은 카카오(CS2 -> ETC)와 맞춰 ETC. "_store" 규칙보다 먼저 확정하고, types의 뒤 유형(store 등)을 더 보지 않는다
    private static final Set<String> GOOGLE_ETC = Set.of("convenience_store");

    // ===== PLC-01-01 키워드 검색 =====

    /**
     * 여행 도시에서 키워드로 장소를 찾는다. 처음 10개, cursor로 다음 10개.
     * 외부 호출 중에 DB 연결을 잡아 두지 않게 트랜잭션 밖에서 실행한다(호출 기록은 저장마다 따로 커밋).
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PlaceSearchResponse search(PlaceSearchRequest request, Long memberId) {
        String query = normalizeQuery(request.q());
        CityResponse city = searchCity(request.tripId(), memberId);
        Center center = searchCenter(request.lat(), request.lng(), city);
        return switch (city.mapProvider()) {
            case KAKAO -> searchKakao(query, center, request.cursor(), city);
            case GOOGLE -> searchGoogle(query, center, request.cursor(), city);
        };
    }

    private PlaceSearchResponse searchKakao(String query, Center center, String cursor, CityResponse city) {
        int page = kakaoPage(cursor);
        requireConfigured(kakaoMapClient.isConfigured());
        LocalDateTime calledAt = DateTimeUtil.now();
        long startNanos = System.nanoTime();
        ProviderCall<KeywordResult> call = kakaoMapClient.searchKeyword(
                query, center.lat(), center.lng(), SEARCH_RADIUS_METERS, page, SEARCH_PAGE_SIZE);
        long responseMs = elapsedMs(startNanos);
        if (!call.succeeded()) {
            recordCall(CallType.PLACE_SEARCH, ApiCallLog.Provider.KAKAO, Result.FAIL, null, responseMs, calledAt);
            throw searchFailure(call);
        }

        List<PlaceSearchResponse.Item> items = new ArrayList<>();
        int excluded = 0;
        for (Document doc : call.body().documentsOrEmpty()) {
            PlaceResponse place = standardizeKakao(doc.id(), doc.placeName(), doc.roadAddressName(),
                    doc.addressName(), doc.x(), doc.y(), doc.categoryGroupCode(), doc.categoryName(), calledAt);
            if (hasIdAndLocation(place)) {
                items.add(item(place, city));
            } else {
                excluded++;
            }
        }
        recordCall(CallType.PLACE_SEARCH, ApiCallLog.Provider.KAKAO,
                items.isEmpty() ? Result.EMPTY : Result.OK, excluded, responseMs, calledAt);
        String next = call.body().isLastPage() || page >= KakaoMapClient.MAX_PAGE ? null : String.valueOf(page + 1);
        return new PlaceSearchResponse(List.copyOf(items), next);
    }

    private PlaceSearchResponse searchGoogle(String query, Center center, String cursor, CityResponse city) {
        String pageToken = googlePageToken(cursor);
        requireConfigured(googleMapClient.isConfigured());
        LocalDateTime calledAt = DateTimeUtil.now();
        long startNanos = System.nanoTime();
        ProviderCall<TextSearchResult> call = googleMapClient.searchText(query,
                center.lat().doubleValue(), center.lng().doubleValue(), SEARCH_RADIUS_METERS, SEARCH_PAGE_SIZE,
                pageToken);
        long responseMs = elapsedMs(startNanos);
        if (!call.succeeded()) {
            recordCall(CallType.PLACE_SEARCH, ApiCallLog.Provider.GOOGLE, Result.FAIL, null, responseMs, calledAt);
            throw searchFailure(call);
        }

        List<PlaceSearchResponse.Item> items = new ArrayList<>();
        int excluded = 0;
        for (GooglePlace found : call.body().placesOrEmpty()) {
            PlaceResponse place = standardizeGoogle(found.id(), found.placeName(), found.formattedAddress(),
                    found.latitude(), found.longitude(), found.primaryType(), found.types(), calledAt);
            if (hasIdAndLocation(place)) {
                items.add(item(place, city));
            } else {
                excluded++;
            }
        }
        recordCall(CallType.PLACE_SEARCH, ApiCallLog.Provider.GOOGLE,
                items.isEmpty() ? Result.EMPTY : Result.OK, excluded, responseMs, calledAt);
        String next = blankToNull(call.body().nextPageToken());
        return new PlaceSearchResponse(List.copyOf(items), next);
    }

    // ===== PLC-01-01 자동완성 =====

    /**
     * 입력 중 장소 후보 최대 5개 (장소명·주소 일부).
     * 구글은 화면이 검색 세션마다 만든 sessionToken을 넘기면 자동완성 여러 번 + 장소 상세 1번이 한 세션으로 묶인다.
     * 카카오는 세션이 없어 sessionToken을 쓰지 않는다.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<PlaceSuggestion> autocomplete(Long tripId, String q, String sessionToken, Long memberId) {
        String query = normalizeQuery(q);
        String token = normalizeSessionToken(sessionToken);
        CityResponse city = searchCity(tripId, memberId);
        return switch (city.mapProvider()) {
            case KAKAO -> autocompleteKakao(query, city);
            case GOOGLE -> autocompleteGoogle(query, token, city);
        };
    }

    private List<PlaceSuggestion> autocompleteKakao(String query, CityResponse city) {
        requireConfigured(kakaoMapClient.isConfigured());
        LocalDateTime calledAt = DateTimeUtil.now();
        long startNanos = System.nanoTime();
        ProviderCall<KeywordResult> call = kakaoMapClient.searchKeyword(
                query, city.centerLat(), city.centerLng(), SEARCH_RADIUS_METERS, 1, SUGGESTION_SIZE);
        long responseMs = elapsedMs(startNanos);
        if (!call.succeeded()) {
            recordCall(CallType.AUTOCOMPLETE, ApiCallLog.Provider.KAKAO, Result.FAIL, null, responseMs, calledAt);
            throw searchFailure(call);
        }

        List<PlaceSuggestion> suggestions = new ArrayList<>();
        int excluded = 0;
        for (Document doc : call.body().documentsOrEmpty()) {
            PlaceResponse place = standardizeKakao(doc.id(), doc.placeName(), doc.roadAddressName(),
                    doc.addressName(), doc.x(), doc.y(), doc.categoryGroupCode(), doc.categoryName(), calledAt);
            if (hasIdAndLocation(place) && place.placeName() != null && suggestions.size() < SUGGESTION_SIZE) {
                suggestions.add(new PlaceSuggestion(Provider.KAKAO, place.placeId(), place.placeName(),
                        place.address()));
            } else {
                excluded++;
            }
        }
        recordCall(CallType.AUTOCOMPLETE, ApiCallLog.Provider.KAKAO,
                suggestions.isEmpty() ? Result.EMPTY : Result.OK, excluded, responseMs, calledAt);
        return List.copyOf(suggestions);
    }

    private List<PlaceSuggestion> autocompleteGoogle(String query, String sessionToken, CityResponse city) {
        requireConfigured(googleMapClient.isConfigured());
        LocalDateTime calledAt = DateTimeUtil.now();
        long startNanos = System.nanoTime();
        ProviderCall<AutocompleteResult> call = googleMapClient.autocomplete(query,
                city.centerLat().doubleValue(), city.centerLng().doubleValue(), SEARCH_RADIUS_METERS, sessionToken);
        long responseMs = elapsedMs(startNanos);
        if (!call.succeeded()) {
            recordCall(CallType.AUTOCOMPLETE, ApiCallLog.Provider.GOOGLE, Result.FAIL, null, responseMs, calledAt);
            throw searchFailure(call);
        }

        List<PlaceSuggestion> suggestions = new ArrayList<>();
        int excluded = 0;
        for (Suggestion suggestion : call.body().suggestionsOrEmpty()) {
            PlacePrediction prediction = suggestion.placePrediction();
            String mainText = prediction == null ? null : blankToNull(prediction.mainText());
            // 구글 후보에는 좌표가 없다. 장소 ID와 이름이 있어야 보여 준다(좌표는 검색·상세에서 받는다)
            if (prediction != null && GoogleMapClient.isValidPlaceId(prediction.placeId()) && mainText != null
                    && suggestions.size() < SUGGESTION_SIZE) {
                suggestions.add(new PlaceSuggestion(Provider.GOOGLE, prediction.placeId(), mainText,
                        blankToNull(prediction.secondaryText())));
            } else {
                excluded++;
            }
        }
        recordCall(CallType.AUTOCOMPLETE, ApiCallLog.Provider.GOOGLE,
                suggestions.isEmpty() ? Result.EMPTY : Result.OK, excluded, responseMs, calledAt);
        return List.copyOf(suggestions);
    }

    // ===== PLC-01-01 공통 검사 =====

    // 앞뒤 공백을 뺀 뒤 1~50자. 공백만이면 화면이 요청하지 않지만 서버도 막는다
    private static String normalizeQuery(String q) {
        if (q == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        String query = q.strip();
        int length = query.codePointCount(0, query.length());
        if (length < 1 || length > QUERY_MAX_LENGTH) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return query;
    }

    // 없으면 null(구글은 요청마다 청구), 있으면 형식 확인
    private static String normalizeSessionToken(String sessionToken) {
        if (sessionToken == null || sessionToken.isEmpty()) {
            return null;
        }
        if (!SESSION_TOKEN.matcher(sessionToken).matches()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return sessionToken;
    }

    // 여행 참여자 확인 + 여행 도시 (B). 지도 제공자나 중심 좌표가 없는 도시는 검색할 수 없다
    private CityResponse searchCity(Long tripId, Long memberId) {
        if (tripId == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        CityResponse city = tripService.getDetail(tripId, memberId).city();
        if (city == null || city.mapProvider() == null || city.centerLat() == null || city.centerLng() == null) {
            throw new BusinessException(ErrorCode.PLACE_SEARCH_UNSUPPORTED_CITY);
        }
        return city;
    }

    // '이 지역에서 다시 검색'이면 지도 중심, 아니면 여행 도시 중심. 위도·경도는 함께 보내야 한다
    private static Center searchCenter(BigDecimal lat, BigDecimal lng, CityResponse city) {
        if (lat == null && lng == null) {
            return new Center(city.centerLat(), city.centerLng());
        }
        if (lat == null || lng == null || !isValidCoordinate(lat, lng)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return new Center(lat, lng);
    }

    // 카카오 다음 페이지 = 페이지 번호(문서상 1~45)
    private static int kakaoPage(String cursor) {
        if (cursor == null) {
            return 1;
        }
        try {
            int page = Integer.parseInt(cursor);
            if (page >= 1 && page <= KakaoMapClient.MAX_PAGE) {
                return page;
            }
        } catch (NumberFormatException ignored) {
            // 아래에서 잘못된 입력으로 처리
        }
        throw new BusinessException(ErrorCode.INVALID_INPUT);
    }

    // 구글 다음 페이지 = 앞 응답의 nextPageToken 그대로
    private static String googlePageToken(String cursor) {
        if (cursor == null) {
            return null;
        }
        if (cursor.isBlank() || cursor.length() > CURSOR_MAX_LENGTH || cursor.chars().anyMatch(Character::isWhitespace)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return cursor;
    }

    // 키가 없으면 외부를 부르지 않고 '조회 실패' (호출이 없으니 기록도 없음)
    private static void requireConfigured(boolean configured) {
        if (!configured) {
            throw new BusinessException(ErrorCode.PLACE_SEARCH_FAILED);
        }
    }

    private static BusinessException searchFailure(ProviderCall<?> call) {
        return new BusinessException(call.rateLimited()
                ? ErrorCode.PLACE_SEARCH_RATE_LIMITED : ErrorCode.PLACE_SEARCH_FAILED);
    }

    private static boolean hasIdAndLocation(PlaceResponse place) {
        return place.placeId() != null && place.lat() != null && place.lng() != null;
    }

    private PlaceSearchResponse.Item item(PlaceResponse place, CityResponse city) {
        return new PlaceSearchResponse.Item(place,
                distanceMeters(place, city.centerLat(), city.centerLng()),
                isFarFromCenter(place, city.centerLat(), city.centerLng()));
    }

    private void recordCall(CallType callType, ApiCallLog.Provider provider, Result result, Integer excluded,
                            long responseMs, LocalDateTime calledAt) {
        apiCallLogRepository.save(ApiCallLog.record(callType, provider, result, excluded, 1, responseMs, calledAt));
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    private record Center(BigDecimal lat, BigDecimal lng) {
    }

    // ===== PLC-01-02 주소 위치 확인 (A 집 주소 저장 전 확인용) =====

    /**
     * 주소 위치 확인 결과. FOUND일 때만 place가 있다(provider ADDRESS, 장소 ID·이름 없음, lat·lng 소수 7자리).
     * - FOUND: 카카오 주소 검색 첫 결과에 올바른 좌표가 있음
     * - NOT_FOUND: 정상 응답인데 결과가 없거나 첫 결과 좌표가 비었거나 잘못됨 -> A "주소의 위치를 찾지 못했어요. 다시 입력해 주세요."
     * - FAILED: 키 없음·오류 응답·시간 초과·호출 한도 초과 (rateLimited = 한도 초과인지)
     */
    public record AddressLocation(Status status, PlaceResponse place, boolean rateLimited) {

        public enum Status { FOUND, NOT_FOUND, FAILED }

        static AddressLocation found(PlaceResponse place) {
            return new AddressLocation(Status.FOUND, place, false);
        }

        static AddressLocation notFound() {
            return new AddressLocation(Status.NOT_FOUND, null, false);
        }

        static AddressLocation failed(boolean rateLimited) {
            return new AddressLocation(Status.FAILED, null, rateLimited);
        }
    }

    /**
     * 기본 주소(우편번호 서비스에서 고른 주소) -> 위치 확인 (PLC-01-02). 국내 주소만(카카오 주소 검색, 첫 결과 1건).
     * - 좌표는 확인에만 쓰고 저장하지 않는다(ACC-05-02). 주소는 로그에 남기지 않는다.
     * - 호출마다 API_CALL_LOG에 종류(PLACE)·제공자(KAKAO)·결과(OK·EMPTY·FAIL)·응답 시간만 남긴다. 키가 없으면 호출이 없어 기록도 없다.
     * - 외부 호출 중에 부르는 쪽 트랜잭션의 DB 연결을 잡아 두지 않게 트랜잭션 밖에서 실행한다(호출 기록은 따로 커밋).
     * - 비었거나 공백뿐이면 INVALID_INPUT (부르는 쪽이 먼저 검사하는 값)
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public AddressLocation locateAddress(String address) {
        String query = blankToNull(address);
        if (query == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        if (!kakaoMapClient.isConfigured()) {
            return AddressLocation.failed(false);
        }
        LocalDateTime calledAt = DateTimeUtil.now();
        long startNanos = System.nanoTime();
        ProviderCall<AddressResult> call = kakaoMapClient.searchAddress(query, 1);
        long responseMs = elapsedMs(startNanos);
        if (!call.succeeded()) {
            recordCall(CallType.PLACE, ApiCallLog.Provider.KAKAO, Result.FAIL, null, responseMs, calledAt);
            return AddressLocation.failed(call.rateLimited());
        }
        List<AddressDocument> documents = call.body().documentsOrEmpty();
        PlaceResponse place = documents.isEmpty() ? null : standardizeKakaoAddress(null,
                documents.getFirst().addressName(), documents.getFirst().x(), documents.getFirst().y(), calledAt);
        boolean located = place != null && place.lat() != null && place.lng() != null;
        recordCall(CallType.PLACE, ApiCallLog.Provider.KAKAO, located ? Result.OK : Result.EMPTY, null,
                responseMs, calledAt);
        return located ? AddressLocation.found(place) : AddressLocation.notFound();
    }

    // ===== PLC-01-02 검색 결과 변환 =====

    /** 카카오 키워드 검색 결과 1건 -> 공통 장소 형식. lat = y, lng = x */
    public PlaceResponse standardizeKakao(String id, String placeName, String roadAddressName, String addressName,
                                          String x, String y, String categoryGroupCode, String categoryName,
                                          LocalDateTime fetchedAt) {
        return place(Provider.KAKAO, id, placeName,
                firstNonBlank(roadAddressName, addressName),
                parseCoordinate(y), parseCoordinate(x),
                kakaoCategory(categoryGroupCode, categoryName),
                fetchedAt);
    }

    /** 구글 Places API(New) 결과 1건 -> 공통 장소 형식. 좌표는 location.latitude·longitude (숫자) */
    public PlaceResponse standardizeGoogle(String id, String displayName, String formattedAddress,
                                           Double latitude, Double longitude,
                                           String primaryType, List<String> types,
                                           LocalDateTime fetchedAt) {
        return place(Provider.GOOGLE, id, displayName, formattedAddress,
                toDecimal(latitude), toDecimal(longitude),
                googleCategory(primaryType, types),
                fetchedAt);
    }

    // ===== PLC-01-02 주소 -> 좌표 변환 결과 (장소 ID 없음 = ADDRESS, 개인 출발 장소에만 사용) =====

    /** 국내: 카카오 주소 검색 결과 1건. 도로명 우선, lat = y, lng = x */
    public PlaceResponse standardizeKakaoAddress(String roadAddressName, String addressName,
                                                 String x, String y, LocalDateTime fetchedAt) {
        return place(Provider.ADDRESS, null, null,
                firstNonBlank(roadAddressName, addressName),
                parseCoordinate(y), parseCoordinate(x),
                null, fetchedAt);
    }

    /** 해외: 구글 Geocoding 결과 1건 */
    public PlaceResponse standardizeGoogleAddress(String formattedAddress, Double latitude, Double longitude,
                                                  LocalDateTime fetchedAt) {
        return place(Provider.ADDRESS, null, null, formattedAddress,
                toDecimal(latitude), toDecimal(longitude),
                null, fetchedAt);
    }

    // ===== PLC-01-02 도시 중심에서의 거리 =====

    /**
     * 도시 중심에서의 직선거리(m, 반올림). 위치 미확인이면 null.
     * 먼 장소 경고(PLC-01-02)와 검색 결과 카드의 거리 표시(PLC-01-01)에 쓴다.
     */
    public Long distanceMeters(PlaceResponse place, BigDecimal centerLat, BigDecimal centerLng) {
        if (place.lat() == null || place.lng() == null || centerLat == null || centerLng == null) {
            return null;
        }
        double lat1 = Math.toRadians(centerLat.doubleValue());
        double lat2 = Math.toRadians(place.lat().doubleValue());
        double dLat = lat2 - lat1;
        double dLng = Math.toRadians(place.lng().doubleValue() - centerLng.doubleValue());
        // 하버사인 공식 (지구를 반지름 6,371km 구로 보고 계산)
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        double meters = 2 * EARTH_RADIUS_METERS * Math.asin(Math.min(1d, Math.sqrt(h)));
        return Math.round(meters);
    }

    /** PLC-01-02 도시 중심에서 100km를 넘는 장소인지 (경고만, 저장은 허용). 위치 미확인이면 false */
    public boolean isFarFromCenter(PlaceResponse place, BigDecimal centerLat, BigDecimal centerLng) {
        Long meters = distanceMeters(place, centerLat, centerLng);
        return meters != null && meters > FAR_DISTANCE_METERS;
    }

    // ===== 카테고리 변환 (위 대응표) =====

    static Category kakaoCategory(String categoryGroupCode, String categoryName) {
        if (categoryGroupCode != null) {
            Category mapped = KAKAO_GROUP_CATEGORY.get(categoryGroupCode.strip());
            if (mapped != null) {
                return mapped;
            }
        }
        if (categoryName != null && categoryName.strip().startsWith(KAKAO_TRANSPORT_NAME_PREFIX)) {
            return Category.TRANSPORT;
        }
        return Category.ETC;
    }

    static Category googleCategory(String primaryType, List<String> types) {
        Category mapped = googleCategoryOf(primaryType);
        if (mapped != null) {
            return mapped;
        }
        if (types != null) {
            for (String type : types) {
                mapped = googleCategoryOf(type);
                if (mapped != null) {
                    return mapped;
                }
            }
        }
        return Category.ETC;
    }

    // 유형 하나 -> 내부 코드. 해당 없으면 null (다음 유형을 본다)
    private static Category googleCategoryOf(String type) {
        if (type == null || type.isBlank()) {
            return null;
        }
        String t = type.strip();
        if (GOOGLE_ETC.contains(t)) {
            return Category.ETC;
        }
        if (GOOGLE_TRANSPORT.contains(t)) {
            return Category.TRANSPORT;
        }
        if (GOOGLE_LODGING.contains(t)) {
            return Category.LODGING;
        }
        if (GOOGLE_CAFE.contains(t)) {
            return Category.CAFE;
        }
        if (GOOGLE_FOOD.contains(t) || t.endsWith("_restaurant")) {
            return Category.FOOD;
        }
        if (GOOGLE_SHOPPING.contains(t) || t.endsWith("_store")) {
            return Category.SHOPPING;
        }
        if (GOOGLE_ATTRACTION.contains(t)) {
            return Category.ATTRACTION;
        }
        return null;
    }

    // ===== 좌표·문자열 도우미 =====

    // 공통 장소 형식 만들기. 좌표가 잘못됐으면 둘 다 비우고(위치 미확인), 맞으면 소수 7자리로 맞춘다
    private static PlaceResponse place(Provider provider, String placeId, String placeName, String address,
                                       BigDecimal lat, BigDecimal lng, Category category,
                                       LocalDateTime fetchedAt) {
        boolean valid = isValidCoordinate(lat, lng);
        return new PlaceResponse(
                provider,
                blankToNull(placeId),
                blankToNull(placeName),
                blankToNull(address),
                valid ? lat.setScale(COORDINATE_SCALE, RoundingMode.HALF_UP) : null,
                valid ? lng.setScale(COORDINATE_SCALE, RoundingMode.HALF_UP) : null,
                category,
                fetchedAt);
    }

    // 위도 -90~90, 경도 -180~180, 둘 다 있어야 하고 (0, 0)은 위치 미확인
    private static boolean isValidCoordinate(BigDecimal lat, BigDecimal lng) {
        if (lat == null || lng == null) {
            return false;
        }
        if (lat.abs().compareTo(LAT_LIMIT) > 0 || lng.abs().compareTo(LNG_LIMIT) > 0) {
            return false;
        }
        return !(lat.signum() == 0 && lng.signum() == 0);
    }

    // 문자열 좌표 -> 숫자. 비었거나 숫자가 아니면 null (임의 값으로 바꾸지 않고 '위치 미확인'으로 둔다)
    private static BigDecimal parseCoordinate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal toDecimal(Double value) {
        if (value == null || value.isNaN() || value.isInfinite()) {
            return null;
        }
        return BigDecimal.valueOf(value);
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.strip();
    }

    private static String firstNonBlank(String first, String second) {
        String picked = blankToNull(first);
        return picked != null ? picked : blankToNull(second);
    }
}
