package com.planmate.place.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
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

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

/**
 * 국내 장소 검색 (카카오 로컬 REST API). 키는 서버에서만 쓴다(KAKAO_MAP_REST_API_KEY, 카카오 로그인 키와 다른 키).
 *
 * 카카오맵 REST API "키워드로 장소 검색" 문서 기준
 * - GET https://dapi.kakao.com/v2/local/search/keyword.json, 헤더 Authorization: KakaoAK {REST API 키}
 * - query(필수), x = 경도, y = 위도, radius(0~20000m), page(1~45), size(1~15)
 * - 응답 meta.is_end(마지막 페이지인지), documents[].id·place_name·category_group_code·category_name·
 *   address_name·road_address_name·x·y
 */
@Slf4j
@Component
public class KakaoMapClient {

    static final String KEYWORD_URL = "https://dapi.kakao.com/v2/local/search/keyword.json"
            + "?query={query}&x={x}&y={y}&radius={radius}&page={page}&size={size}";

    /** 문서의 허용 범위 */
    public static final int MAX_RADIUS_METERS = 20_000;
    public static final int MAX_PAGE = 45;
    public static final int MAX_SIZE = 15;

    private static final int TOO_MANY_REQUESTS = 429;

    private final RestClient restClient;
    private final String apiKey;

    /** 스프링이 쓰는 생성자. 키가 없는 컴퓨터에서도 서버가 켜지게 기본값은 빈 값(카카오 호출만 실패) */
    @Autowired
    public KakaoMapClient(@Value("${planmate.place.kakao-rest-api-key:}") String apiKey) {
        this(defaultRestClientBuilder(), apiKey);
    }

    /** 테스트용 (MockRestServiceServer.bindTo(builder)로 묶은 builder를 받는다) */
    KakaoMapClient(RestClient.Builder restClientBuilder, String apiKey) {
        this.restClient = restClientBuilder.build();
        this.apiKey = apiKey == null ? "" : apiKey.strip();
    }

    // OAuthClient·GoogleMapClient와 같은 방식: 연결 5초·읽기 10초
    private static RestClient.Builder defaultRestClientBuilder() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().requestFactory(requestFactory);
    }

    /** 키가 설정돼 있는지. 없으면 카카오를 부르지 않는다 */
    public boolean isConfigured() {
        return !apiKey.isEmpty();
    }

    /**
     * 중심 좌표 주변에서 키워드로 장소를 찾는다 (PLC-01-01 검색·자동완성).
     * 실패(키 없음·오류 응답·시간 초과·빈 응답)하면 실패 결과를 돌려주고 실패 종류만 로그에 남긴다.
     * 범위를 벗어난 값은 부르는 쪽의 실수라 IllegalArgumentException.
     */
    public ProviderCall<KeywordResult> searchKeyword(String query, BigDecimal lat, BigDecimal lng,
                                                     int radiusMeters, int page, int size) {
        if (radiusMeters < 0 || radiusMeters > MAX_RADIUS_METERS || page < 1 || page > MAX_PAGE
                || size < 1 || size > MAX_SIZE) {
            throw new IllegalArgumentException("카카오 키워드 검색 범위를 벗어난 값");
        }
        if (!isConfigured()) {
            log.warn("카카오 장소 검색 실패: reason=KEY_MISSING");
            return ProviderCall.failed();
        }
        KeywordResult result;
        try {
            result = restClient.get()
                    .uri(KEYWORD_URL, query, lng.toPlainString(), lat.toPlainString(), radiusMeters, page, size)
                    .header("Authorization", "KakaoAK " + apiKey)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(KeywordResult.class);
        } catch (RestClientException e) {
            // 실패 종류만 기록하고 원래 예외는 붙이지 않는다(예외 메시지에 검색어·키·응답 본문이 들어갈 수 있음)
            log.warn("카카오 장소 검색 실패: reason={}", reason(e));
            return isTooManyRequests(e) ? ProviderCall.limited() : ProviderCall.failed();
        }
        if (result == null) {
            log.warn("카카오 장소 검색 실패: reason=EMPTY_BODY");
            return ProviderCall.failed();
        }
        return ProviderCall.ok(result);
    }

    private static boolean isTooManyRequests(RestClientException e) {
        return e instanceof RestClientResponseException response
                && response.getStatusCode().value() == TOO_MANY_REQUESTS;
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

    // ===== 응답 모양 (쓰는 칸만) =====

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record KeywordResult(Meta meta, List<Document> documents) {

        /** documents가 비어 오거나 빠져도 빈 목록으로 */
        public List<Document> documentsOrEmpty() {
            return documents == null ? List.of() : documents;
        }

        /** 다음 페이지가 없는지. meta가 없으면 마지막으로 본다(더 부르지 않음) */
        public boolean isLastPage() {
            return meta == null || meta.isEnd() == null || meta.isEnd();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Meta(@JsonProperty("is_end") Boolean isEnd) {
    }

    /** 장소 1건. x = 경도, y = 위도 (문자열) */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Document(
            String id,
            @JsonProperty("place_name") String placeName,
            @JsonProperty("category_group_code") String categoryGroupCode,
            @JsonProperty("category_name") String categoryName,
            @JsonProperty("address_name") String addressName,
            @JsonProperty("road_address_name") String roadAddressName,
            String x,
            String y) {
    }
}
