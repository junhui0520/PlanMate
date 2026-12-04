package com.planmate.ai.service;

import com.planmate.ai.dto.AiConditionRequest;
import com.planmate.ai.dto.AiConditionRequest.Density;
import com.planmate.ai.dto.AiConditionRequest.PlaceInput;
import com.planmate.ai.service.AiPlan.Condition;
import com.planmate.ai.service.AiPlan.EndpointKind;
import com.planmate.ai.service.AiPlan.Mode;
import com.planmate.ai.service.AiPlan.Node;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.ApiResponse.FieldErrorData;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** AIT-01-01 추천 조건 서버 검사 (화면 aiApi.ts validateAiCondition과 같은 규칙) */
class AiConditionServiceTest {

    private static final String INVALID = ErrorCode.INVALID_INPUT.getMessage();

    private final AiConditionService service = new AiConditionService();

    @Test
    void 기본_조건을_계산용_값으로_바꾼다_마지막_날_출발과_숙소는_비워도_된다() {
        Condition condition = service.toCondition(request("09:00", "22:00", "10:00", null), City.MapProvider.KAKAO, 3);

        assertThat(condition).isEqualTo(new Condition(Mode.TRANSIT_WALK, AiPlan.Density.NORMAL, 9 * 60, 22 * 60,
                new Node("KAKAO", "gimpo", 35.5, 139.5), 10 * 60, null, null, null, null));
    }

    @Test
    void 도착_출발_숙소_장소와_출발_장소_종류() {
        PlaceInput airport = place(Provider.GOOGLE, "haneda", "하네다공항", Category.TRANSPORT);
        AiConditionRequest request = new AiConditionRequest(Trip.TravelMode.CAR, Density.PACKED, "08:00", "21:30",
                place(Provider.GOOGLE, "narita", "나리타 국제공항", Category.TRANSPORT), "10:30",
                airport, "18:00", place(Provider.GOOGLE, "hotel", "신주쿠 호텔", Category.LODGING));

        Condition condition = service.toCondition(request, City.MapProvider.GOOGLE, 3);

        assertThat(condition.mode()).isEqualTo(Mode.CAR);
        assertThat(condition.density()).isEqualTo(AiPlan.Density.PACKED);
        assertThat(condition.arrival()).isEqualTo(new Node("GOOGLE", "narita", 35.5, 139.5));
        assertThat(condition.arrivalTime()).isEqualTo(10 * 60 + 30);
        assertThat(condition.departure().key()).isEqualTo("GOOGLE:haneda");
        assertThat(condition.departureTime()).isEqualTo(18 * 60);
        assertThat(condition.departureKind()).isEqualTo(EndpointKind.AIRPORT);
        assertThat(condition.lodging().key()).isEqualTo("GOOGLE:hotel");
    }

    @Test
    void 출발_장소_종류는_교통_카테고리와_이름으로_나눈다() {
        assertThat(AiConditionService.endpointKind(place(Provider.KAKAO, "1", "김포국제공항", Category.TRANSPORT)))
                .isEqualTo(EndpointKind.AIRPORT);
        assertThat(AiConditionService.endpointKind(place(Provider.GOOGLE, "2", "Haneda Airport", Category.TRANSPORT)))
                .isEqualTo(EndpointKind.AIRPORT);
        assertThat(AiConditionService.endpointKind(place(Provider.KAKAO, "3", "서울역", Category.TRANSPORT)))
                .isEqualTo(EndpointKind.STATION);
        assertThat(AiConditionService.endpointKind(place(Provider.KAKAO, "4", "공항카페", Category.CAFE)))
                .isEqualTo(EndpointKind.OTHER);
        assertThat(AiConditionService.endpointKind(place(Provider.KAKAO, "5", "어딘가", null)))
                .isEqualTo(EndpointKind.OTHER);
    }

    @Test
    void 활동_종료가_시작보다_늦지_않으면_종료_칸_오류() {
        assertThat(errors(request("22:00", "22:00", "10:00", null), 3))
                .containsExactly(new FieldErrorData("activityEnd", AiConditionService.ACTIVITY_ORDER));
    }

    @Test
    void 첫날_도착은_활동_종료보다_빠르고_마지막_날_출발은_활동_시작보다_늦어야_한다() {
        assertThat(errors(request("09:00", "22:00", "22:00", "09:00"), 3)).containsExactly(
                new FieldErrorData("arrivalTime", AiConditionService.ARRIVAL_AFTER_END),
                new FieldErrorData("departureTime", AiConditionService.DEPARTURE_BEFORE_START));
        // 경계 바로 안쪽은 통과
        assertThat(service.toCondition(request("09:00", "22:00", "21:55", "09:05"), City.MapProvider.KAKAO, 3))
                .isNotNull();
    }

    @Test
    void 당일치기는_도착이_출발보다_빨라야_한다() {
        assertThat(errors(request("09:00", "22:00", "15:00", "15:00"), 1))
                .containsExactly(new FieldErrorData("departureTime", AiConditionService.SAME_DAY_ORDER));
        // 2일 이상이면 도착(첫날)·출발(마지막 날)이 다른 날이라 검사하지 않는다
        assertThat(service.toCondition(request("09:00", "22:00", "15:00", "14:00"), City.MapProvider.KAKAO, 2))
                .isNotNull();
    }

    @Test
    void 시각은_HH_mm_5분_단위만_받는다() {
        assertThat(errors(request("9:00", "22:03", "24:00", "ab:cd"), 3)).containsExactly(
                new FieldErrorData("activityStart", INVALID),
                new FieldErrorData("activityEnd", INVALID),
                new FieldErrorData("arrivalTime", INVALID),
                new FieldErrorData("departureTime", INVALID));
        assertThat(AiConditionService.minutesOf("23:55")).isEqualTo(23 * 60 + 55);
        assertThat(AiConditionService.minutesOf("00:00")).isEqualTo(0);
    }

    @Test
    void 필수_칸이_비면_오류_첫날_도착_장소와_시각도_필수() {
        AiConditionRequest request = new AiConditionRequest(null, null, null, "22:00", null, null, null, null, null);

        assertThat(errors(request, 3)).containsExactly(
                new FieldErrorData("travelMode", INVALID),
                new FieldErrorData("density", INVALID),
                new FieldErrorData("activityStart", INVALID),
                new FieldErrorData("arrivalTime", INVALID),
                new FieldErrorData("arrivalPlace", INVALID));
    }

    @Test
    void 장소는_여행_도시의_제공자이고_장소_ID와_좌표가_있어야_한다() {
        PlaceInput google = place(Provider.GOOGLE, "g1", "도쿄역", Category.TRANSPORT);
        PlaceInput noId = new PlaceInput(Provider.KAKAO, " ", "서울역", null,
                new BigDecimal("37.55"), new BigDecimal("126.97"), Category.TRANSPORT);
        PlaceInput zero = new PlaceInput(Provider.KAKAO, "k1", "어딘가", null, BigDecimal.ZERO, BigDecimal.ZERO, null);
        AiConditionRequest request = new AiConditionRequest(Trip.TravelMode.TRANSIT_WALK, Density.NORMAL,
                "09:00", "22:00", google, "10:00", noId, null, zero);

        assertThat(errors(request, 3)).containsExactly(
                new FieldErrorData("arrivalPlace", INVALID),
                new FieldErrorData("departurePlace", INVALID),
                new FieldErrorData("lodgingPlace", INVALID));
        assertThat(AiConditionService.validLocation(new BigDecimal("91"), new BigDecimal("127"))).isFalse();
        assertThat(AiConditionService.validLocation(new BigDecimal("37.5"), null)).isFalse();
        assertThat(AiConditionService.validLocation(new BigDecimal("-33.9"), new BigDecimal("151.2"))).isTrue();
    }

    // ===== 도우미 =====

    private List<FieldErrorData> errors(AiConditionRequest request, int dayCount) {
        try {
            service.toCondition(request, City.MapProvider.KAKAO, dayCount);
        } catch (BusinessException e) {
            assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
            return e.getFieldErrors();
        }
        throw new AssertionError("검사에 걸리지 않았어요");
    }

    // 첫날 도착 장소는 필수라 김포공항으로 채운다
    private static AiConditionRequest request(String start, String end, String arrivalTime, String departureTime) {
        return new AiConditionRequest(Trip.TravelMode.TRANSIT_WALK, Density.NORMAL, start, end,
                place(Provider.KAKAO, "gimpo", "김포국제공항", Category.TRANSPORT), arrivalTime, null, departureTime, null);
    }

    private static PlaceInput place(Provider provider, String placeId, String name, Category category) {
        return new PlaceInput(provider, placeId, name, null, new BigDecimal("35.5"), new BigDecimal("139.5"), category);
    }
}
