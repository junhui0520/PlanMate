package com.planmate.place.client;

import com.planmate.place.client.KakaoMapClient.AddressDocument;
import com.planmate.place.client.KakaoMapClient.AddressResult;
import com.planmate.place.client.KakaoMapClient.KeywordResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** 카카오 주소로 좌표 변환·전국 키워드 검색 요청 형식·응답 읽기 (가짜 서버, RTE-05-01) */
class KakaoMapClientAddressTest {

    private static final String ADDRESS_URL = "https://dapi.kakao.com/v2/local/search/address.json"
            + "?query=Pangyoyeok-ro%20166&size=1";
    private static final String KEYWORD_ANYWHERE_URL = "https://dapi.kakao.com/v2/local/search/keyword.json"
            + "?query=Gimpo%20Airport&size=15";

    private MockRestServiceServer server;
    private KakaoMapClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new KakaoMapClient(builder, "test-key");
    }

    @Test
    void 주소로_좌표를_요청하고_응답을_읽는다() {
        server.expect(requestTo(ADDRESS_URL))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "KakaoAK test-key"))
                .andRespond(withSuccess("""
                        {
                          "meta": { "total_count": 1, "pageable_count": 1, "is_end": true },
                          "documents": [
                            {
                              "address_name": "경기 성남시 분당구 판교역로 166",
                              "address_type": "ROAD_ADDR",
                              "x": "127.110449292622",
                              "y": "37.3952969470752",
                              "address": null,
                              "road_address": { "zone_no": "13529" }
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        ProviderCall<AddressResult> call = client.searchAddress("Pangyoyeok-ro 166", 1);

        server.verify();
        assertThat(call.succeeded()).isTrue();
        AddressDocument doc = call.body().documentsOrEmpty().getFirst();
        assertThat(doc.addressName()).isEqualTo("경기 성남시 분당구 판교역로 166");
        assertThat(doc.x()).isEqualTo("127.110449292622");
        assertThat(doc.y()).isEqualTo("37.3952969470752");
    }

    @Test
    void 주소_결과가_없어도_성공이고_빈_목록이다() {
        server.expect(requestTo(ADDRESS_URL))
                .andRespond(withSuccess("""
                        { "meta": { "total_count": 0, "pageable_count": 0, "is_end": true }, "documents": [] }
                        """, MediaType.APPLICATION_JSON));

        ProviderCall<AddressResult> call = client.searchAddress("Pangyoyeok-ro 166", 1);

        assertThat(call.succeeded()).isTrue();
        assertThat(call.body().documentsOrEmpty()).isEmpty();
    }

    @Test
    void 전국_키워드_검색은_중심_좌표_없이_요청한다() {
        server.expect(requestTo(KEYWORD_ANYWHERE_URL))
                .andExpect(header("Authorization", "KakaoAK test-key"))
                .andRespond(withSuccess("""
                        {
                          "meta": { "is_end": true },
                          "documents": [
                            { "id": "1", "place_name": "김포국제공항 국내선", "category_name": "교통,수송 > 교통시설 > 공항",
                              "x": "126.8019", "y": "37.5587" }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        ProviderCall<KeywordResult> call = client.searchKeywordAnywhere("Gimpo Airport", 15);

        server.verify();
        assertThat(call.succeeded()).isTrue();
        assertThat(call.body().documentsOrEmpty().getFirst().placeName()).isEqualTo("김포국제공항 국내선");
    }

    @Test
    void 한도_초과와_그_밖의_실패를_나누고_키가_없으면_부르지_않는다() {
        server.expect(requestTo(ADDRESS_URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        ProviderCall<AddressResult> limited = client.searchAddress("Pangyoyeok-ro 166", 1);
        assertThat(limited.succeeded()).isFalse();
        assertThat(limited.rateLimited()).isTrue();

        server.reset();
        server.expect(requestTo(ADDRESS_URL)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        ProviderCall<AddressResult> failed = client.searchAddress("Pangyoyeok-ro 166", 1);
        assertThat(failed.succeeded()).isFalse();
        assertThat(failed.rateLimited()).isFalse();

        KakaoMapClient noKey = new KakaoMapClient(RestClient.builder(), " ");
        assertThat(noKey.searchAddress("Pangyoyeok-ro 166", 1).succeeded()).isFalse();
    }
}
