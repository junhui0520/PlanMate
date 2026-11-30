package com.planmate.place.client;

import com.planmate.place.client.KakaoMapClient.Document;
import com.planmate.place.client.KakaoMapClient.KeywordResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** 카카오 키워드 장소 검색 요청 형식·응답 읽기·실패 처리 (가짜 서버, PLC-01-01) */
class KakaoMapClientTest {

    private static final BigDecimal SEOUL_LAT = new BigDecimal("37.5665000");
    private static final BigDecimal SEOUL_LNG = new BigDecimal("126.9780000");
    // x = 경도, y = 위도 순서로 간다
    private static final String SEARCH_URL = "https://dapi.kakao.com/v2/local/search/keyword.json"
            + "?query=coffee%20shop&x=126.9780000&y=37.5665000&radius=20000&page=1&size=10";

    private MockRestServiceServer server;
    private KakaoMapClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new KakaoMapClient(builder, "test-key");
    }

    @Test
    void 키워드_검색을_중심_좌표_반경과_함께_요청하고_응답을_읽는다() {
        server.expect(requestTo(SEARCH_URL))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "KakaoAK test-key"))
                .andRespond(withSuccess("""
                        {
                          "meta": { "total_count": 31, "pageable_count": 31, "is_end": false },
                          "documents": [
                            {
                              "id": "26338954",
                              "place_name": "스타벅스 서울시청점",
                              "category_name": "음식점 > 카페 > 커피전문점 > 스타벅스",
                              "category_group_code": "CE7",
                              "category_group_name": "카페",
                              "phone": "1522-3232",
                              "address_name": "서울 중구 태평로1가 31",
                              "road_address_name": "서울 중구 세종대로 110",
                              "x": "126.97794",
                              "y": "37.56653",
                              "place_url": "http://place.map.kakao.com/26338954",
                              "distance": "15"
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        ProviderCall<KeywordResult> call = client.searchKeyword("coffee shop", SEOUL_LAT, SEOUL_LNG, 20_000, 1, 10);

        server.verify();
        assertThat(call.succeeded()).isTrue();
        assertThat(call.body().isLastPage()).isFalse();
        Document doc = call.body().documentsOrEmpty().get(0);
        assertThat(doc.id()).isEqualTo("26338954");
        assertThat(doc.placeName()).isEqualTo("스타벅스 서울시청점");
        assertThat(doc.categoryGroupCode()).isEqualTo("CE7");
        assertThat(doc.categoryName()).startsWith("음식점 > 카페");
        assertThat(doc.roadAddressName()).isEqualTo("서울 중구 세종대로 110");
        assertThat(doc.addressName()).isEqualTo("서울 중구 태평로1가 31");
        assertThat(doc.x()).isEqualTo("126.97794");
        assertThat(doc.y()).isEqualTo("37.56653");
    }

    @Test
    void 결과가_없어도_성공이고_마지막_페이지다() {
        server.expect(requestTo(SEARCH_URL))
                .andRespond(withSuccess("""
                        { "meta": { "total_count": 0, "pageable_count": 0, "is_end": true }, "documents": [] }
                        """, MediaType.APPLICATION_JSON));

        ProviderCall<KeywordResult> call = client.searchKeyword("coffee shop", SEOUL_LAT, SEOUL_LNG, 20_000, 1, 10);

        assertThat(call.succeeded()).isTrue();
        assertThat(call.body().documentsOrEmpty()).isEmpty();
        assertThat(call.body().isLastPage()).isTrue();
    }

    @Test
    void 호출_한도_초과와_그_밖의_실패를_나눈다() {
        server.expect(requestTo(SEARCH_URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        ProviderCall<KeywordResult> limited = client.searchKeyword("coffee shop", SEOUL_LAT, SEOUL_LNG, 20_000, 1, 10);
        assertThat(limited.succeeded()).isFalse();
        assertThat(limited.rateLimited()).isTrue();

        server.reset();
        server.expect(requestTo(SEARCH_URL)).andRespond(withServerError());
        ProviderCall<KeywordResult> failed = client.searchKeyword("coffee shop", SEOUL_LAT, SEOUL_LNG, 20_000, 1, 10);
        assertThat(failed.succeeded()).isFalse();
        assertThat(failed.rateLimited()).isFalse();

        server.reset();
        server.expect(requestTo(SEARCH_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        assertThat(client.searchKeyword("coffee shop", SEOUL_LAT, SEOUL_LNG, 20_000, 1, 10).succeeded()).isFalse();
    }

    @Test
    void 키가_없으면_카카오를_부르지_않는다() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer noCallServer = MockRestServiceServer.bindTo(builder).build();
        KakaoMapClient noKeyClient = new KakaoMapClient(builder, " ");

        assertThat(noKeyClient.isConfigured()).isFalse();
        assertThat(noKeyClient.searchKeyword("coffee", SEOUL_LAT, SEOUL_LNG, 20_000, 1, 10).succeeded()).isFalse();
        noCallServer.verify(); // 요청이 하나도 없어야 함
    }

    @Test
    void 문서_범위를_벗어난_값은_부르는_쪽_실수() {
        assertThatThrownBy(() -> client.searchKeyword("coffee", SEOUL_LAT, SEOUL_LNG, 20_001, 1, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.searchKeyword("coffee", SEOUL_LAT, SEOUL_LNG, 20_000, 46, 10))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.searchKeyword("coffee", SEOUL_LAT, SEOUL_LNG, 20_000, 1, 16))
                .isInstanceOf(IllegalArgumentException.class);
        server.verify(); // 요청이 하나도 없어야 함
    }
}
