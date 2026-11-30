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
import java.util.List;
import java.util.Optional;

/**
 * 해외 장소 (구글 Places API (New)). 키는 서버에서만 쓴다(GOOGLE_MAPS_API_KEY).
 * 지금은 Place Details (New)로 장소 하나를 다시 조회하는 기능만 있다(PlaceDetailService가 사용).
 *
 * Place Details (New) 문서 기준 (2026-11-09 수정본)
 * - GET https://places.googleapis.com/v1/places/{PLACE_ID}
 * - 헤더 X-Goog-Api-Key, X-Goog-FieldMask(필수, 빠지면 오류, 공백 없이 쉼표로)
 * - languageCode: 없으면 en. 그 언어 이름이 없으면 가장 가까운 언어로 준다
 */
@Slf4j
@Component
public class GoogleMapClient {

    static final String PLACE_DETAILS_URL = "https://places.googleapis.com/v1/places/{placeId}?languageCode={languageCode}";

    /*
     * 목록 표시·다시 조회에 필요한 최소 필드 (v34 PLC-02-01: 필요한 필드만 요청).
     * displayName·primaryType이 Pro 등급이라 이 요청은 Place Details Pro 요금이 된다(문서의 필드별 SKU 표).
     * 영업시간·전화·웹사이트(Enterprise 등급)는 장소 상세 화면(PLC-02-01)을 만들 때 따로 요청한다.
     */
    static final String LOOKUP_FIELD_MASK = "id,displayName,formattedAddress,location,types,primaryType";

    // v34 PLC-01-01: 해외는 한국어 결과 요청, 한국어 이름이 없으면 현지어 그대로
    static final String LANGUAGE_KO = "ko";

    // DB의 PLACE_ID 칸 길이 (TRIP_CANDIDATE·SAVED_PLACE VARCHAR2(300))
    private static final int PLACE_ID_MAX_LENGTH = 300;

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

    /** 예: "displayName": { "text": "Googleplex", "languageCode": "en" } */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LocalizedText(String text, String languageCode) {
    }

    /** 예: "location": { "latitude": 40.755161, "longitude": -73.975456 } */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LatLng(Double latitude, Double longitude) {
    }
}
