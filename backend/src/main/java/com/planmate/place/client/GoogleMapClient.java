package com.planmate.place.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 해외 장소 (구글 Places API (New)). 키는 서버에서만 쓴다(GOOGLE_MAPS_API_KEY).
 * - 장소 하나 다시 조회: Place Details (New) (PlaceDetailService가 사용)
 * - 장소 상세 화면: Place Details (New), 영업시간·전화·웹사이트까지 (PlaceDetailViewService가 사용, PLC-02-01)
 * - 키워드 검색: Text Search (New), 자동완성: Autocomplete (New) (PlaceSearchService가 사용, PLC-01-01)
 *
 * Place Details (New) 문서 기준 (2026-11-09 수정본, 12/01 다시 확인)
 * - GET https://places.googleapis.com/v1/places/{PLACE_ID}
 * - 헤더 X-Goog-Api-Key, X-Goog-FieldMask(필수, 빠지면 오류, 공백 없이 쉼표로)
 * - languageCode: 없으면 en. 그 언어 이름이 없으면 가장 가까운 언어로 준다
 * - sessionToken: 자동완성(New) 뒤의 상세 1번을 같은 세션으로 묶는다(요금)
 * - 없어진 장소 ID는 NOT_FOUND(HTTP 404). 장소가 문을 닫거나 옮기면 ID가 쓸 수 없게 될 수 있다(장소 ID 문서)
 * - regularOpeningHours.periods[]: open·close = { day(0 = 일요일 ~ 6), hour(0~23), minute }, 현지 시각.
 *   24시간 영업은 close 없는 open(day·hour·minute 모두 0) 하나
 *
 * Text Search (New) 문서 기준 (Web Service, 2026-11-09 수정본)
 * - POST https://places.googleapis.com/v1/places:searchText, 값은 JSON 본문, FieldMask 필수
 * - textQuery, languageCode, pageSize(1~20), pageToken, locationBias.circle(반경 0~50000m)
 * - 위치를 주지 않으면 접속 IP 기준으로 검색하므로 도시 중심을 꼭 넣는다. 전체 페이지 합쳐 최대 60개
 * - 다음 페이지는 pageSize·pageToken 말고는 앞 요청과 같은 값이어야 한다(다르면 INVALID_ARGUMENT)
 *
 * Autocomplete (New) 문서 기준 (Web Service, 2026-11-09 수정본)
 * - POST https://places.googleapis.com/v1/places:autocomplete, input(필수), languageCode, locationBias.circle, sessionToken
 * - 장소 후보는 최대 5개. 후보에는 좌표가 없고 placeId·이름·주소 글자만 있다(secondaryText는 없을 수 있음)
 */
@Slf4j
@Component
public class GoogleMapClient {

    static final String PLACE_DETAILS_URL = "https://places.googleapis.com/v1/places/{placeId}?languageCode={languageCode}";
    // 자동완성 세션을 마무리하는 상세 (PLC-02-01)
    static final String PLACE_DETAILS_SESSION_URL = PLACE_DETAILS_URL + "&sessionToken={sessionToken}";

    /*
     * 목록 표시·다시 조회에 필요한 최소 필드 (v34 PLC-02-01: 필요한 필드만 요청).
     * displayName·primaryType이 Pro 등급이라 이 요청은 Place Details Pro 요금이 된다(문서의 필드별 SKU 표).
     * 영업시간·전화·웹사이트(Enterprise 등급)는 장소 상세 화면(PLC-02-01)용 DETAIL_FIELD_MASK로 따로 요청한다.
     */
    static final String LOOKUP_FIELD_MASK = "id,displayName,formattedAddress,location,types,primaryType";

    /*
     * 장소 상세 화면 필드 (v34 PLC-02-01, 11/05 결정: 이름·주소·좌표·영업시간·전화·웹사이트만, 사진 제외).
     * 카테고리(내부 코드)를 만들려고 types·primaryType도 받는다(목록과 같은 대응표).
     * regularOpeningHours·internationalPhoneNumber·websiteUri가 Enterprise 등급이라 Place Details Enterprise 요금이 된다.
     * 전화번호는 해외 장소라 국가 번호가 붙은 국제 형식으로 받는다.
     * googleMapsUri(구글 지도 장소 페이지, [자세히 보기] 링크)는 Pro 등급이라 Enterprise 요청에 더해도 요금 등급은 그대로다.
     */
    static final String DETAIL_FIELD_MASK = "id,displayName,formattedAddress,location,types,primaryType,"
            + "regularOpeningHours,internationalPhoneNumber,websiteUri,googleMapsUri";

    // v34 PLC-01-01: 해외는 한국어 결과 요청, 한국어 이름이 없으면 현지어 그대로
    static final String LANGUAGE_KO = "ko";

    static final String SEARCH_TEXT_URL = "https://places.googleapis.com/v1/places:searchText";
    /*
     * 검색 결과 카드·지도 핀에 필요한 필드만 (Text Search 문서의 필드별 SKU).
     * places.id는 ID Only, displayName·formattedAddress·location·types·primaryType은 Pro 등급이라
     * 이 요청은 Text Search Pro 요금이 된다. 대표 사진(photos)은 따로 사진 요청이 필요해 지금은 넣지 않는다.
     */
    static final String SEARCH_FIELD_MASK = "places.id,places.displayName,places.formattedAddress,places.location,"
            + "places.types,places.primaryType,nextPageToken";

    static final String AUTOCOMPLETE_URL = "https://places.googleapis.com/v1/places:autocomplete";
    // 자동완성 목록에 보여 줄 칸만 (장소 ID, 장소명, 주소 일부, 전체 글자)
    static final String AUTOCOMPLETE_FIELD_MASK = "suggestions.placePrediction.placeId,"
            + "suggestions.placePrediction.text.text,"
            + "suggestions.placePrediction.structuredFormat.mainText.text,"
            + "suggestions.placePrediction.structuredFormat.secondaryText.text";

    /** Text Search·Autocomplete locationBias.circle 반경의 최대값 (문서) */
    public static final double MAX_BIAS_RADIUS_METERS = 50_000d;
    /** Text Search pageSize 범위 (문서) */
    public static final int MAX_PAGE_SIZE = 20;

    // DB의 PLACE_ID 칸 길이 (TRIP_CANDIDATE·SAVED_PLACE VARCHAR2(300))
    private static final int PLACE_ID_MAX_LENGTH = 300;
    private static final int TOO_MANY_REQUESTS = 429;
    private static final int NOT_FOUND = 404;

    private final RestClient restClient;
    private final String apiKey;

    /** 스프링이 쓰는 생성자. 키가 없는 컴퓨터에서도 서버가 켜지게 기본값은 빈 값(구글 호출만 실패) */
    @Autowired
    public GoogleMapClient(@Value("${planmate.place.google-api-key:}") String apiKey) {
        this(defaultRestClientBuilder(), apiKey);
    }

    /** 테스트용 (MockRestServiceServer.bindTo(builder)로 묶은 builder를 받는다) */
    GoogleMapClient(RestClient.Builder restClientBuilder, String apiKey) {
        this.restClient = restClientBuilder.build();
        this.apiKey = apiKey == null ? "" : apiKey.strip();
    }

    // OAuthClient·KoreaEximClient와 같은 방식: 연결 5초·읽기 10초
    private static RestClient.Builder defaultRestClientBuilder() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().requestFactory(requestFactory);
    }

    /** 키가 설정돼 있는지. 없으면 구글을 부르지 않는다 */
    public boolean isConfigured() {
        return !apiKey.isEmpty();
    }

    /**
     * 구글 장소 하나를 다시 조회한다 (이름·주소·좌표·유형).
     * 실패(키 없음·잘못된 ID·오류 응답·시간 초과·빈 응답)하면 빈 값을 돌려주고 실패 종류만 로그에 남긴다.
     */
    public Optional<GooglePlace> getPlace(String placeId) {
        if (!isConfigured()) {
            log.warn("구글 장소 조회 실패: reason=KEY_MISSING");
            return Optional.empty();
        }
        if (!isValidPlaceId(placeId)) {
            log.warn("구글 장소 조회 실패: reason=INVALID_PLACE_ID");
            return Optional.empty();
        }
        GooglePlace place;
        try {
            place = restClient.get()
                    .uri(PLACE_DETAILS_URL, placeId, LANGUAGE_KO)
                    .header("X-Goog-Api-Key", apiKey)
                    .header("X-Goog-FieldMask", LOOKUP_FIELD_MASK)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(GooglePlace.class);
        } catch (RestClientException e) {
            // 실패 종류만 기록하고 원래 예외는 붙이지 않는다(예외 메시지에 주소·키·응답 본문이 들어갈 수 있음)
            log.warn("구글 장소 조회 실패: reason={}", reason(e));
            return Optional.empty();
        }
        if (place == null) {
            log.warn("구글 장소 조회 실패: reason=EMPTY_BODY");
            return Optional.empty();
        }
        return Optional.of(place);
    }

    /**
     * 장소 상세 화면용 조회 (PLC-02-01): 이름·주소·좌표·유형 + 영업시간·전화·웹사이트.
     * 없어진 장소(404 NOT_FOUND)는 실패와 나눠 돌려준다("더 이상 확인되지 않는 장소예요.").
     *
     * @param sessionToken 자동완성 세션 토큰(검색 화면에서 상세를 열 때). 없으면 null
     */
    public DetailCall getPlaceDetail(String placeId, String sessionToken) {
        if (!isConfigured()) {
            log.warn("구글 장소 상세 실패: reason=KEY_MISSING");
            return DetailCall.failed();
        }
        if (!isValidPlaceId(placeId)) {
            log.warn("구글 장소 상세 실패: reason=INVALID_PLACE_ID");
            return DetailCall.failed();
        }
        GooglePlaceDetail place;
        try {
            RestClient.RequestHeadersSpec<?> request = sessionToken == null
                    ? restClient.get().uri(PLACE_DETAILS_URL, placeId, LANGUAGE_KO)
                    : restClient.get().uri(PLACE_DETAILS_SESSION_URL, placeId, LANGUAGE_KO, sessionToken);
            place = request
                    .header("X-Goog-Api-Key", apiKey)
                    .header("X-Goog-FieldMask", DETAIL_FIELD_MASK)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(GooglePlaceDetail.class);
        } catch (RestClientException e) {
            log.warn("구글 장소 상세 실패: reason={}", reason(e));
            if (e instanceof RestClientResponseException response && response.getStatusCode().value() == NOT_FOUND) {
                return DetailCall.gone();
            }
            return isTooManyRequests(e) ? DetailCall.limited() : DetailCall.failed();
        }
        if (place == null) {
            log.warn("구글 장소 상세 실패: reason=EMPTY_BODY");
            return DetailCall.failed();
        }
        return DetailCall.ok(place);
    }

    /**
     * 중심 좌표 주변을 우선으로 키워드 검색 (Text Search (New), PLC-01-01).
     * pageToken이 있으면 다음 페이지. 실패하면 실패 결과를 돌려주고 실패 종류만 로그에 남긴다.
     */
    public ProviderCall<TextSearchResult> searchText(String query, double lat, double lng, double radiusMeters,
                                                     int pageSize, String pageToken) {
        if (radiusMeters < 0 || radiusMeters > MAX_BIAS_RADIUS_METERS || pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("구글 텍스트 검색 범위를 벗어난 값");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("textQuery", query);
        body.put("languageCode", LANGUAGE_KO);
        body.put("pageSize", pageSize);
        if (pageToken != null) {
            body.put("pageToken", pageToken);
        }
        body.put("locationBias", circle(lat, lng, radiusMeters));
        return post("텍스트 검색", SEARCH_TEXT_URL, SEARCH_FIELD_MASK, body, TextSearchResult.class);
    }

    /**
     * 입력 중 장소 후보 (Autocomplete (New), PLC-01-01). 같은 검색 세션의 요청은 같은 sessionToken을 보낸다.
     * sessionToken이 null이면 요청마다 따로 청구된다(문서). 실패하면 실패 결과를 돌려준다.
     */
    public ProviderCall<AutocompleteResult> autocomplete(String input, double lat, double lng, double radiusMeters,
                                                         String sessionToken) {
        if (radiusMeters < 0 || radiusMeters > MAX_BIAS_RADIUS_METERS) {
            throw new IllegalArgumentException("구글 자동완성 범위를 벗어난 값");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("input", input);
        body.put("languageCode", LANGUAGE_KO);
        body.put("locationBias", circle(lat, lng, radiusMeters));
        if (sessionToken != null) {
            body.put("sessionToken", sessionToken);
        }
        return post("자동완성", AUTOCOMPLETE_URL, AUTOCOMPLETE_FIELD_MASK, body, AutocompleteResult.class);
    }

    // { "circle": { "center": { "latitude": .., "longitude": .. }, "radius": .. } }
    private static Map<String, Object> circle(double lat, double lng, double radiusMeters) {
        Map<String, Object> center = new LinkedHashMap<>();
        center.put("latitude", lat);
        center.put("longitude", lng);
        Map<String, Object> circle = new LinkedHashMap<>();
        circle.put("center", center);
        circle.put("radius", radiusMeters);
        return Map.of("circle", circle);
    }

    private <T> ProviderCall<T> post(String what, String url, String fieldMask, Map<String, Object> body,
                                     Class<T> type) {
        if (!isConfigured()) {
            log.warn("구글 {} 실패: reason=KEY_MISSING", what);
            return ProviderCall.failed();
        }
        T result;
        try {
            result = restClient.post()
                    .uri(url)
                    .header("X-Goog-Api-Key", apiKey)
                    .header("X-Goog-FieldMask", fieldMask)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(type);
        } catch (RestClientException e) {
            log.warn("구글 {} 실패: reason={}", what, reason(e));
            return isTooManyRequests(e) ? ProviderCall.limited() : ProviderCall.failed();
        }
        if (result == null) {
            log.warn("구글 {} 실패: reason=EMPTY_BODY", what);
            return ProviderCall.failed();
        }
        return ProviderCall.ok(result);
    }

    private static boolean isTooManyRequests(RestClientException e) {
        return e instanceof RestClientResponseException response
                && response.getStatusCode().value() == TOO_MANY_REQUESTS;
    }

    /** 보낼 수 있는 구글 장소 ID인지. 빈 값·너무 긴 값·주소를 바꿀 수 있는 문자(/ ? # 공백)는 보내지 않는다 */
    public static boolean isValidPlaceId(String placeId) {
        if (placeId == null || placeId.isBlank() || placeId.length() > PLACE_ID_MAX_LENGTH) {
            return false;
        }
        for (int i = 0; i < placeId.length(); i++) {
            char c = placeId.charAt(i);
            if (c == '/' || c == '?' || c == '#' || Character.isWhitespace(c)) {
                return false;
            }
        }
        return true;
    }

    private static String reason(RestClientException e) {
        if (e instanceof RestClientResponseException response) {
            return "HTTP_" + response.getStatusCode().value();
        }
        if (e instanceof ResourceAccessException) {
            return "CONNECTION";
        }
        return "UNKNOWN";
    }

    // ===== 응답 모양 (요청한 필드만 온다) =====

    /** Place Details (New) 응답 중 LOOKUP_FIELD_MASK로 요청한 칸 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GooglePlace(
            String id,
            LocalizedText displayName,
            String formattedAddress,
            LatLng location,
            List<String> types,
            String primaryType) {

        // 장소 이름 글자. 응답의 name 칸(places/장소ID)과 헷갈리지 않게 이름을 따로 붙였다
        public String placeName() {
            return displayName == null ? null : displayName.text();
        }

        public Double latitude() {
            return location == null ? null : location.latitude();
        }

        public Double longitude() {
            return location == null ? null : location.longitude();
        }
    }

    /** Place Details (New) 응답 중 DETAIL_FIELD_MASK로 요청한 칸 (장소 상세 화면, PLC-02-01). 없는 칸은 null */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GooglePlaceDetail(
            String id,
            LocalizedText displayName,
            String formattedAddress,
            LatLng location,
            List<String> types,
            String primaryType,
            OpeningHours regularOpeningHours,
            String internationalPhoneNumber,
            String websiteUri,
            String googleMapsUri) {

        public String placeName() {
            return displayName == null ? null : displayName.text();
        }

        public Double latitude() {
            return location == null ? null : location.latitude();
        }

        public Double longitude() {
            return location == null ? null : location.longitude();
        }
    }

    /** 평소 영업시간. periods가 빠지면 영업시간을 모르는 것(정보 없음), 비어 있으면 늘 닫혀 있는 것(문서) */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OpeningHours(List<Period> periods) {
    }

    /** 문을 여는 때(open) ~ 닫는 때(close). 24시간 영업이면 close가 없다 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Period(Point open, Point close) {
    }

    /** day 0 = 일요일 ~ 6 = 토요일, hour 0~23, minute 0~59 (현지 시각). 0인 값은 응답에서 빠질 수 있어 null이면 0으로 본다 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Point(Integer day, Integer hour, Integer minute) {
    }

    /** 장소 상세 조회 결과: 성공(place) / 없어진 장소(notFound) / 한도 초과(rateLimited) / 그 밖의 실패 */
    public record DetailCall(GooglePlaceDetail place, boolean notFound, boolean rateLimited) {

        public static DetailCall ok(GooglePlaceDetail place) {
            return new DetailCall(place, false, false);
        }

        /** 없어진 장소 (404 NOT_FOUND) */
        public static DetailCall gone() {
            return new DetailCall(null, true, false);
        }

        public static DetailCall limited() {
            return new DetailCall(null, false, true);
        }

        public static DetailCall failed() {
            return new DetailCall(null, false, false);
        }

        public boolean succeeded() {
            return place != null;
        }
    }

    /** 예: "displayName": { "text": "Googleplex", "languageCode": "en" } */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LocalizedText(String text, String languageCode) {
    }

    /** 예: "location": { "latitude": 40.755161, "longitude": -73.975456 } */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LatLng(Double latitude, Double longitude) {
    }

    /** Text Search (New) 응답. 결과가 없으면 places가 빠져 올 수 있다 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TextSearchResult(List<GooglePlace> places, String nextPageToken) {

        public List<GooglePlace> placesOrEmpty() {
            return places == null ? List.of() : places;
        }
    }

    /** Autocomplete (New) 응답. 후보가 없으면 suggestions가 빠져 올 수 있다 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AutocompleteResult(List<Suggestion> suggestions) {

        public List<Suggestion> suggestionsOrEmpty() {
            return suggestions == null ? List.of() : suggestions;
        }
    }

    /** 후보 1건. 장소 후보만 요청하므로 placePrediction만 쓴다 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Suggestion(PlacePrediction placePrediction) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PlacePrediction(String placeId, FormattableText text, StructuredFormat structuredFormat) {

        /** 장소명. 나눠진 이름(mainText)이 없으면 전체 글자 */
        public String mainText() {
            if (structuredFormat != null && structuredFormat.mainText() != null) {
                return structuredFormat.mainText().text();
            }
            return text == null ? null : text.text();
        }

        /** 주소 일부. 없을 수 있다(문서) */
        public String secondaryText() {
            if (structuredFormat == null || structuredFormat.secondaryText() == null) {
                return null;
            }
            return structuredFormat.secondaryText().text();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StructuredFormat(FormattableText mainText, FormattableText secondaryText) {
    }

    /** 예: "text": { "text": "Asian Art Museum", "matches": [...] } (matches는 쓰지 않음) */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FormattableText(String text) {
    }
}
