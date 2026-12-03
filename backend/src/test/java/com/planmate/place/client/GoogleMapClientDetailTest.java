package com.planmate.place.client;

import com.planmate.place.client.GoogleMapClient.DetailCall;
import com.planmate.place.client.GoogleMapClient.GooglePlaceDetail;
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
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** PLC-02-01 구글 장소 상세 (Place Details (New)): 요청 필드·세션 토큰·영업시간 읽기·없어진 장소·실패 (가짜 서버) */
class GoogleMapClientDetailTest {

    private static final String PLACE_ID = "ChIJ-tokyo-tower";
    private static final String URL = "https://places.googleapis.com/v1/places/" + PLACE_ID + "?languageCode=ko";
    private static final String FIELD_MASK = "id,displayName,formattedAddress,location,types,primaryType,"
            + "regularOpeningHours,internationalPhoneNumber,websiteUri,googleMapsUri";

    private MockRestServiceServer server;
    private GoogleMapClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new GoogleMapClient(builder, "test-key");
    }

    @Test
    void 상세는_영업시간_전화_웹사이트까지_요청하고_세션_토큰을_붙인다() {
        server.expect(requestTo(URL + "&sessionToken=abc-123"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Goog-Api-Key", "test-key"))
                .andExpect(header("X-Goog-FieldMask", FIELD_MASK))
                .andRespond(withSuccess("""
                        {
                          "id": "ChIJ-tokyo-tower",
                          "displayName": { "text": "도쿄 타워", "languageCode": "ko" },
                          "formattedAddress": "일본 도쿄도 미나토구 시바코엔 4-2-8",
                          "location": { "latitude": 35.6585805, "longitude": 139.7454329 },
                          "types": ["tourist_attraction", "point_of_interest"],
                          "primaryType": "tourist_attraction",
                          "internationalPhoneNumber": "+81 3-3433-5111",
                          "websiteUri": "https://www.tokyotower.co.jp/",
                          "googleMapsUri": "https://maps.google.com/?cid=1234567890",
                          "regularOpeningHours": {
                            "openNow": true,
                            "periods": [
                              { "open": { "day": 0, "hour": 9, "minute": 0 }, "close": { "day": 0, "hour": 23, "minute": 0 } },
                              { "open": { "day": 1, "hour": 9, "minute": 0 }, "close": { "day": 1, "hour": 23, "minute": 0 } }
                            ],
                            "weekdayDescriptions": ["월요일: 오전 9:00~오후 11:00"]
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        DetailCall call = client.getPlaceDetail(PLACE_ID, "abc-123");

        server.verify();
        assertThat(call.succeeded()).isTrue();
        GooglePlaceDetail place = call.place();
        assertThat(place.placeName()).isEqualTo("도쿄 타워");
        assertThat(place.latitude()).isEqualTo(35.6585805);
        assertThat(place.internationalPhoneNumber()).isEqualTo("+81 3-3433-5111");
        assertThat(place.websiteUri()).isEqualTo("https://www.tokyotower.co.jp/");
        assertThat(place.googleMapsUri()).isEqualTo("https://maps.google.com/?cid=1234567890");
        assertThat(place.regularOpeningHours().periods()).hasSize(2);
        assertThat(place.regularOpeningHours().periods().get(1).open().day()).isEqualTo(1);
    }

    @Test
    void 세션_토큰이_없으면_붙이지_않고_빠진_칸은_null() {
        server.expect(requestTo(URL))
                .andRespond(withSuccess("""
                        { "id": "ChIJ-tokyo-tower", "displayName": { "text": "도쿄 타워" } }
                        """, MediaType.APPLICATION_JSON));

        GooglePlaceDetail place = client.getPlaceDetail(PLACE_ID, null).place();

        server.verify();
        assertThat(place.regularOpeningHours()).isNull();
        assertThat(place.internationalPhoneNumber()).isNull();
        assertThat(place.websiteUri()).isNull();
        assertThat(place.googleMapsUri()).isNull();
    }

    @Test
    void 없어진_장소_한도_초과_서버_오류를_나눈다() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        server.expect(requestTo(URL)).andRespond(withServerError());

        DetailCall gone = client.getPlaceDetail(PLACE_ID, null);
        DetailCall limited = client.getPlaceDetail(PLACE_ID, null);
        DetailCall failed = client.getPlaceDetail(PLACE_ID, null);

        assertThat(gone.notFound()).isTrue();
        assertThat(gone.succeeded()).isFalse();
        assertThat(limited.rateLimited()).isTrue();
        assertThat(failed.succeeded()).isFalse();
        assertThat(failed.notFound()).isFalse();
        assertThat(failed.rateLimited()).isFalse();
    }

    @Test
    void 키가_없거나_잘못된_ID는_부르지_않는다() {
        assertThat(new GoogleMapClient(RestClient.builder(), "").getPlaceDetail(PLACE_ID, null).succeeded()).isFalse();
        assertThat(client.getPlaceDetail("bad/id", null).succeeded()).isFalse();
        server.verify(); // 요청 없음
    }
}
