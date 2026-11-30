package com.planmate.place.client;

import com.planmate.place.client.GoogleMapClient.AutocompleteResult;
import com.planmate.place.client.GoogleMapClient.GooglePlace;
import com.planmate.place.client.GoogleMapClient.PlacePrediction;
import com.planmate.place.client.GoogleMapClient.TextSearchResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** 구글 Place Details·Text Search·Autocomplete (New) 요청 형식·응답 읽기·실패 처리 (가짜 서버) */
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

    // ===== PLC-01-01 텍스트 검색 =====

    @Test
    void 텍스트_검색을_도시_중심_반경과_한국어로_요청한다() {
        server.expect(requestTo(GoogleMapClient.SEARCH_TEXT_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Goog-Api-Key", "test-key"))
                .andExpect(header("X-Goog-FieldMask", "places.id,places.displayName,places.formattedAddress,"
                        + "places.location,places.types,places.primaryType,nextPageToken"))
                .andExpect(jsonPath("$.textQuery").value("라멘"))
                .andExpect(jsonPath("$.languageCode").value("ko"))
                .andExpect(jsonPath("$.pageSize").value(10))
                .andExpect(jsonPath("$.pageToken").doesNotExist())
                .andExpect(jsonPath("$.locationBias.circle.center.latitude").value(35.6764))
                .andExpect(jsonPath("$.locationBias.circle.center.longitude").value(139.65))
                .andExpect(jsonPath("$.locationBias.circle.radius").value(20000.0))
                .andRespond(withSuccess("""
                        {
                          "places": [
                            {
                              "id": "ChIJ8T1GpMGOGGARDYGSgpooDWw",
                              "displayName": { "text": "이치란 시부야", "languageCode": "ko" },
                              "formattedAddress": "일본 도쿄도 시부야구 진난 1-22-7",
                              "location": { "latitude": 35.6614, "longitude": 139.7003 },
                              "types": ["ramen_restaurant", "restaurant"],
                              "primaryType": "ramen_restaurant"
                            }
                          ],
                          "nextPageToken": "AeCrKXsZWzNVbPzO-MRWPu52"
                        }
                        """, MediaType.APPLICATION_JSON));

        ProviderCall<TextSearchResult> call = client.searchText("라멘", 35.6764, 139.65, 20_000, 10, null);

        server.verify();
        assertThat(call.succeeded()).isTrue();
        assertThat(call.body().placesOrEmpty()).hasSize(1);
        assertThat(call.body().placesOrEmpty().get(0).placeName()).isEqualTo("이치란 시부야");
        assertThat(call.body().placesOrEmpty().get(0).latitude()).isEqualTo(35.6614);
        assertThat(call.body().nextPageToken()).isEqualTo("AeCrKXsZWzNVbPzO-MRWPu52");
    }

    @Test
    void 다음_페이지는_pageToken을_함께_보낸다() {
        server.expect(requestTo(GoogleMapClient.SEARCH_TEXT_URL))
                .andExpect(jsonPath("$.pageToken").value("next-1"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        ProviderCall<TextSearchResult> call = client.searchText("라멘", 35.6764, 139.65, 20_000, 10, "next-1");

        server.verify();
        assertThat(call.succeeded()).isTrue();
        assertThat(call.body().placesOrEmpty()).isEmpty(); // 결과 없음 = places가 빠져 옴(실패 아님)
        assertThat(call.body().nextPageToken()).isNull();
    }

    @Test
    void 텍스트_검색_호출_한도_초과와_그_밖의_실패를_나눈다() {
        server.expect(requestTo(GoogleMapClient.SEARCH_TEXT_URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        ProviderCall<TextSearchResult> limited = client.searchText("라멘", 35.6764, 139.65, 20_000, 10, null);
        assertThat(limited.succeeded()).isFalse();
        assertThat(limited.rateLimited()).isTrue();

        server.reset();
        server.expect(requestTo(GoogleMapClient.SEARCH_TEXT_URL)).andRespond(withServerError());
        ProviderCall<TextSearchResult> failed = client.searchText("라멘", 35.6764, 139.65, 20_000, 10, null);
        assertThat(failed.succeeded()).isFalse();
        assertThat(failed.rateLimited()).isFalse();
    }

    @Test
    void 텍스트_검색_범위를_벗어난_값은_부르는_쪽_실수() {
        assertThatThrownBy(() -> client.searchText("라멘", 35.6, 139.6, 50_001, 10, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.searchText("라멘", 35.6, 139.6, 20_000, 21, null))
                .isInstanceOf(IllegalArgumentException.class);
        server.verify(); // 요청이 하나도 없어야 함
    }

    // ===== PLC-01-01 자동완성 =====

    @Test
    void 자동완성을_세션_토큰과_함께_요청한다() {
        server.expect(requestTo(GoogleMapClient.AUTOCOMPLETE_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Goog-Api-Key", "test-key"))
                .andExpect(header("X-Goog-FieldMask", "suggestions.placePrediction.placeId,"
                        + "suggestions.placePrediction.text.text,"
                        + "suggestions.placePrediction.structuredFormat.mainText.text,"
                        + "suggestions.placePrediction.structuredFormat.secondaryText.text"))
                .andExpect(jsonPath("$.input").value("도쿄 타"))
                .andExpect(jsonPath("$.languageCode").value("ko"))
                .andExpect(jsonPath("$.sessionToken").value("3f2b8c1e-aaaa-bbbb-cccc-1234567890ab"))
                .andExpect(jsonPath("$.locationBias.circle.radius").value(20000.0))
                .andRespond(withSuccess("""
                        {
                          "suggestions": [
                            {
                              "placePrediction": {
                                "placeId": "ChIJCewJkL2LGGAR3Qmk0vCTGkg",
                                "text": { "text": "도쿄 타워, 일본 도쿄도 미나토구" },
                                "structuredFormat": {
                                  "mainText": { "text": "도쿄 타워" },
                                  "secondaryText": { "text": "일본 도쿄도 미나토구" }
                                }
                              }
                            },
                            {
                              "placePrediction": {
                                "placeId": "ChIJ35ov0dCOGGARKvdDH7NPHX0",
                                "text": { "text": "도쿄 타워 수족관" }
                              }
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        ProviderCall<AutocompleteResult> call = client.autocomplete("도쿄 타", 35.6764, 139.65, 20_000,
                "3f2b8c1e-aaaa-bbbb-cccc-1234567890ab");

        server.verify();
        assertThat(call.succeeded()).isTrue();
        PlacePrediction first = call.body().suggestionsOrEmpty().get(0).placePrediction();
        assertThat(first.mainText()).isEqualTo("도쿄 타워");
        assertThat(first.secondaryText()).isEqualTo("일본 도쿄도 미나토구");
        PlacePrediction second = call.body().suggestionsOrEmpty().get(1).placePrediction();
        assertThat(second.mainText()).isEqualTo("도쿄 타워 수족관"); // 나눠진 이름이 없으면 전체 글자
        assertThat(second.secondaryText()).isNull(); // 주소 일부는 없을 수 있음
    }

    @Test
    void 세션_토큰이_없으면_보내지_않는다() {
        server.expect(requestTo(GoogleMapClient.AUTOCOMPLETE_URL))
                .andExpect(jsonPath("$.sessionToken").doesNotExist())
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        ProviderCall<AutocompleteResult> call = client.autocomplete("도쿄", 35.6764, 139.65, 20_000, null);

        server.verify();
        assertThat(call.succeeded()).isTrue();
        assertThat(call.body().suggestionsOrEmpty()).isEmpty();
    }

    @Test
    void 키가_없으면_검색도_자동완성도_부르지_않는다() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer noCallServer = MockRestServiceServer.bindTo(builder).build();
        GoogleMapClient noKeyClient = new GoogleMapClient(builder, "");

        assertThat(noKeyClient.searchText("라멘", 35.6, 139.6, 20_000, 10, null).succeeded()).isFalse();
        assertThat(noKeyClient.autocomplete("라멘", 35.6, 139.6, 20_000, null).succeeded()).isFalse();
        noCallServer.verify(); // 요청이 하나도 없어야 함
    }
}
