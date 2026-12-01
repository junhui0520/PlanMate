package com.planmate.place.client;

import com.planmate.place.client.KakaoMapClient.Document;
import com.planmate.place.client.KakaoMapClient.KeywordResult;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** PLC-02-01 카카오 검색 응답의 전화번호·카카오맵 상세 링크 읽기 (가짜 서버) */
class KakaoMapClientDetailTest {

    @Test
    void 검색_응답의_전화번호와_장소_상세_URL을_읽는다() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        KakaoMapClient client = new KakaoMapClient(builder, "test-key");
        // 요청 주소 형식은 KakaoMapClientTest가 본다. 여기서는 응답 읽기만
        server.expect(requestTo(startsWith("https://dapi.kakao.com/v2/local/search/keyword.json")))
                .andRespond(withSuccess("""
                        {
                          "meta": { "is_end": true },
                          "documents": [
                            { "id": "26338954", "place_name": "스타벅스 서울시청점", "category_group_code": "CE7",
                              "category_name": "음식점 > 카페", "phone": "1522-3232",
                              "address_name": "서울 중구 태평로1가 31", "road_address_name": "서울 중구 세종대로 110",
                              "x": "126.97794", "y": "37.56653", "place_url": "http://place.map.kakao.com/26338954" }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        KeywordResult result = client.searchKeyword("카페", new BigDecimal("37.5665300"), new BigDecimal("126.9779400"),
                1000, 1, 15).body();

        server.verify();
        Document doc = result.documentsOrEmpty().getFirst();
        assertThat(doc.phone()).isEqualTo("1522-3232");
        assertThat(doc.placeUrl()).isEqualTo("http://place.map.kakao.com/26338954");
    }

    @Test
    void 앞에서_쓰던_칸_8개_생성자는_전화번호_링크가_비어_있다() {
        Document doc = new Document("1", "이름", "CE7", "음식점 > 카페", "지번", "도로명", "127.0", "37.5");

        assertThat(doc.phone()).isNull();
        assertThat(doc.placeUrl()).isNull();
    }
}
