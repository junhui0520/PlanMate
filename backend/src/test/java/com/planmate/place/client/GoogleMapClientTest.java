package com.planmate.place.client;

import com.planmate.place.client.GoogleMapClient.GooglePlace;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** 구글 Place Details (New) 요청 형식·응답 읽기·실패 처리 (가짜 서버) */
class GoogleMapClientTest {

    private static final String PLACE_ID = "ChIJj61dQgK6j4AR4GeTYWZsKWw";
    private static final String DETAILS_URL =
            "https://places.googleapis.com/v1/places/" + PLACE_ID + "?languageCode=ko";

    private MockRestServiceServer server;
    private GoogleMapClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new GoogleMapClient(builder, "test-key");
    }

    @Test
    void 장소_상세를_필요한_필드만_한국어로_요청한다() {
        server.expect(requestTo(DETAILS_URL))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Goog-Api-Key", "test-key"))
                .andExpect(header("X-Goog-FieldMask", "id,displayName,formattedAddress,location,types,primaryType"))
                .andRespond(withSuccess("""
                        {
                          "id": "ChIJj61dQgK6j4AR4GeTYWZsKWw",
                          "displayName": { "text": "구글플렉스", "languageCode": "ko" },
                          "formattedAddress": "1600 Amphitheatre Pkwy, Mountain View, CA 94043, USA",
                          "location": { "latitude": 37.4220656, "longitude": -122.0840897 },
                          "types": ["corporate_office", "point_of_interest", "establishment"],
                          "primaryType": "corporate_office"
                        }
                        """, MediaType.APPLICATION_JSON));

        Optional<GooglePlace> place = client.getPlace(PLACE_ID);

        server.verify();
        assertThat(place).isPresent();
        assertThat(place.get().id()).isEqualTo(PLACE_ID);
        assertThat(place.get().placeName()).isEqualTo("구글플렉스");
        assertThat(place.get().formattedAddress()).startsWith("1600 Amphitheatre");
        assertThat(place.get().latitude()).isEqualTo(37.4220656);
        assertThat(place.get().longitude()).isEqualTo(-122.0840897);
        assertThat(place.get().types()).contains("corporate_office");
        assertThat(place.get().primaryType()).isEqualTo("corporate_office");
    }

    @Test
    void 요청하지_않은_칸이_와도_무시한다() {
        server.expect(requestTo(DETAILS_URL))
                .andRespond(withSuccess("""
                        { "id": "ChIJj61dQgK6j4AR4GeTYWZsKWw", "name": "places/ChIJj61dQgK6j4AR4GeTYWZsKWw",
                          "displayName": { "text": "구글플렉스" }, "rating": 4.2 }
                        """, MediaType.APPLICATION_JSON));

        Optional<GooglePlace> place = client.getPlace(PLACE_ID);

        assertThat(place).isPresent();
        assertThat(place.get().placeName()).isEqualTo("구글플렉스");
        assertThat(place.get().latitude()).isNull(); // location을 안 주면 좌표 없음
    }

    @Test
    void 오류_응답이면_빈_값() {
        server.expect(requestTo(DETAILS_URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        assertThat(client.getPlace(PLACE_ID)).isEmpty();
        server.verify();
    }

    @Test
    void 서버_오류면_빈_값() {
        server.expect(requestTo(DETAILS_URL)).andRespond(withServerError());
        assertThat(client.getPlace(PLACE_ID)).isEmpty();
        server.verify();
    }

    @Test
    void 키가_없으면_구글을_부르지_않는다() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer noCallServer = MockRestServiceServer.bindTo(builder).build();
        GoogleMapClient noKeyClient = new GoogleMapClient(builder, "  ");

        assertThat(noKeyClient.isConfigured()).isFalse();
        assertThat(noKeyClient.getPlace(PLACE_ID)).isEmpty();
        noCallServer.verify(); // 요청이 하나도 없어야 함
    }

    @Test
    void 잘못된_장소_ID는_보내지_않는다() {
        assertThat(client.getPlace(null)).isEmpty();
        assertThat(client.getPlace(" ")).isEmpty();
        assertThat(client.getPlace("abc/def")).isEmpty();
        assertThat(client.getPlace("abc?key=x")).isEmpty();
        assertThat(client.getPlace("a".repeat(301))).isEmpty();
        server.verify(); // 요청이 하나도 없어야 함

        assertThat(GoogleMapClient.isValidPlaceId(PLACE_ID)).isTrue();
        assertThat(GoogleMapClient.isValidPlaceId("a".repeat(300))).isTrue();
    }
}
