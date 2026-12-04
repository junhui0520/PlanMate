package com.planmate.ai.service;

import com.planmate.ai.client.AiClient;
import com.planmate.ai.service.AiPlan.DayAdvice;
import com.planmate.ai.service.AiPlan.DayRequest;
import com.planmate.ai.service.AiPlan.Density;
import com.planmate.ai.service.AiPlan.Mode;
import com.planmate.ai.service.AiPlan.Node;
import com.planmate.ai.service.AiPlan.RequestStop;
import com.planmate.ai.service.AiPlan.Travel;
import com.planmate.ai.service.AiPlan.TravelLookup;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.place.entity.ApiCallLog;
import com.planmate.place.repository.ApiCallLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import tools.jackson.databind.json.JsonMapper;

import java.time.DayOfWeek;
import java.util.List;
import java.util.Map;

import static com.planmate.ai.service.AiPlanFixtures.hm;
import static com.planmate.ai.service.AiPlanFixtures.node;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** AIT-02-01 6 하루 순서를 AI에게 묻기: 보내는 칸(허용 목록, AIT-01-02)·답 읽기·형식 오류 1번 다시 묻기·실패 원인(AIT-07-01) */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AiOrderServiceTest {

    private static final String VALID = """
            {"days":[{"day":1,"order":["P2","P1"],"reason":"필수 방문을 먼저 봐요."}]}""";

    @Mock
    private AiClient aiClient;
    @Mock
    private ApiCallLogRepository apiCallLogRepository;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private AiOrderService service;

    private final Node lodging = node("HOTEL", 0, 0);
    private final Node first = node("K1", 0, 1000);
    private final Node second = node("K2", 0, 2000);
    private final Node fixed = node("K9", 1000, 0);

    // 이동시간: 숙소 <-> K2 구간만 추정값, 나머지는 실제 조회 10분
    private final TravelLookup lookup = new TravelLookup() {
        @Override
        public Travel known(Node from, Node to) {
            boolean estimated = from.equals(lodging) && to.equals(second) || from.equals(second) && to.equals(lodging);
            return new Travel(estimated ? 25 : 10, !estimated);
        }

        @Override
        public Travel actual(Node from, Node to) {
            return known(from, to);
        }
    };

    @BeforeEach
    void setUp() {
        service = new AiOrderService(aiClient, jsonMapper, apiCallLogRepository);
    }

    private AiOrderService.Context context() {
        return new AiOrderService.Context("서울", Mode.TRANSIT_WALK, Density.NORMAL, hm(9, 0), hm(22, 0),
                null, null, Map.of(lodging.key(), "시청 호텔"),
                candidateId -> new AiOrderService.Label("장소" + candidateId, "ATTRACTION"));
    }

    // 1일차: 숙소 출발·도착, 순서를 정할 장소 2곳(101, 102 필수), 14:00 시간 고정 일정 1곳(109)
    private List<DayRequest> days() {
        return List.of(new DayRequest(1, DayOfWeek.MONDAY, lodging, lodging, hm(9, 0), hm(22, 0), null,
                List.of(new RequestStop(101L, first, 60, false, null, null),
                        new RequestStop(102L, second, 90, true, null, AiPlan.WeeklyHours.always())),
                List.of(new RequestStop(109L, fixed, 120, false, hm(14, 0), null))));
    }

    @Test
    void 보내는_JSON은_허용_목록_칸만_있고_DB_ID와_날짜는_없다() {
        String json = jsonMapper.writeValueAsString(AiOrderService.payload(context(), days(), lookup));
        Map<String, Object> root = map(jsonMapper.readValue(json, Map.class));

        assertThat(root.keySet()).containsExactlyInAnyOrder("city", "travelMode", "density", "activityStart",
                "activityEnd", "days");
        assertThat(root.get("city")).isEqualTo("서울");
        Map<String, Object> day = map(((List<?>) root.get("days")).getFirst());
        assertThat(day.keySet()).containsExactlyInAnyOrder("day", "start", "end", "availableFrom", "availableTo",
                "arriveEndBy", "places", "fixedVisits", "travel");
        assertThat(day.get("day")).isEqualTo(1);
        Map<String, Object> start = map(day.get("start"));
        assertThat(start.keySet()).containsExactlyInAnyOrder("ref", "role", "name", "lat", "lng");
        assertThat(start.get("role")).isEqualTo("LODGING");
        assertThat(start.get("name")).isEqualTo("시청 호텔");
        Map<String, Object> place = map(((List<?>) day.get("places")).get(1));
        assertThat(place.keySet()).containsExactlyInAnyOrder("ref", "name", "category", "lat", "lng", "stayMinutes",
                "required", "openingHours");
        assertThat(place.get("ref")).isEqualTo("P2");
        assertThat(place.get("name")).isEqualTo("장소102");
        assertThat(place.get("required")).isEqualTo(true);
        assertThat(place.get("openingHours")).isEqualTo("24시간");
        Map<String, Object> pin = map(((List<?>) day.get("fixedVisits")).getFirst());
        assertThat(pin.keySet()).containsExactlyInAnyOrder("ref", "name", "category", "lat", "lng", "start",
                "stayMinutes");
        assertThat(pin.get("start")).isEqualTo("14:00");
        Map<String, Object> travel = map(day.get("travel"));
        assertThat(travel.get("refs")).isEqualTo(List.of("S", "P1", "P2", "F1", "E"));
        assertThat(((List<?>) travel.get("minutes")).getFirst()).isEqualTo(List.of(0, 10, 25, 10, 0)); // 숙소 -> 숙소 0
        assertThat(((List<?>) travel.get("estimated")).getFirst()).isEqualTo(List.of(0, 0, 1, 0, 0));
        // 후보·방문 DB ID, 장소 제공자 ID, 실제 날짜·요일은 보내지 않는다 (위의 칸 목록에도 없음)
        assertThat(json).doesNotContain("candidateId", "visitId", "placeId", "HOTEL", "K1", "MONDAY");
    }

    @Test
    void 감싸는_글이_붙은_답에서도_순서와_이유를_읽는다() {
        given(aiClient.chat(anyString(), anyString())).willReturn(
                new AiClient.Reply(AiClient.Status.OK, "```json\n" + VALID + "\n```", 100));

        Map<Integer, DayAdvice> advice = service.order(context(), days(), lookup);

        assertThat(advice.get(1).order()).containsExactly(1, 0);
        assertThat(advice.get(1).reason()).isEqualTo("필수 방문을 먼저 봐요.");
        ApiCallLog log = savedLog();
        assertThat(log.getCallType()).isEqualTo(ApiCallLog.CallType.AI);
        assertThat(log.getProvider()).isEqualTo(ApiCallLog.Provider.EXAONE);
        assertThat(log.getResult()).isEqualTo(ApiCallLog.Result.OK);
        assertThat(log.getCallCount()).isEqualTo(1);
    }

    @Test
    void 형식_오류면_한_번만_다시_묻는다() {
        given(aiClient.chat(anyString(), anyString())).willReturn(
                new AiClient.Reply(AiClient.Status.OK, "순서는 P2, P1입니다.", 50),
                new AiClient.Reply(AiClient.Status.OK, VALID, 60));

        Map<Integer, DayAdvice> advice = service.order(context(), days(), lookup);

        assertThat(advice.get(1).order()).containsExactly(1, 0);
        verify(aiClient, times(2)).chat(anyString(), anyString());
        assertThat(savedLog().getCallCount()).isEqualTo(2);
    }

    @Test
    void 다시_물어도_형식_오류면_원인을_붙이지_않는_실패() {
        given(aiClient.chat(anyString(), anyString())).willReturn(
                new AiClient.Reply(AiClient.Status.FORMAT, null, 10),
                new AiClient.Reply(AiClient.Status.OK, "{\"days\":[]}", 10));

        assertThatThrownBy(() -> service.order(context(), days(), lookup))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.AI_RECOMMEND_FAILED);
        verify(aiClient, times(2)).chat(anyString(), anyString());
        ApiCallLog log = savedLog();
        assertThat(log.getResult()).isEqualTo(ApiCallLog.Result.FAIL);
        assertThat(log.getCallCount()).isEqualTo(2);
    }

    @Test
    void 시간_초과와_호출_한도_초과는_다시_묻지_않고_원인별_오류() {
        given(aiClient.chat(anyString(), anyString())).willReturn(AiClient.Reply.failed(AiClient.Status.TIMEOUT));
        assertThatThrownBy(() -> service.order(context(), days(), lookup))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.AI_TIMEOUT);

        given(aiClient.chat(anyString(), anyString())).willReturn(AiClient.Reply.failed(AiClient.Status.RATE_LIMITED));
        assertThatThrownBy(() -> service.order(context(), days(), lookup))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.AI_RATE_LIMITED);

        given(aiClient.chat(anyString(), anyString())).willReturn(AiClient.Reply.failed(AiClient.Status.FAILED));
        assertThatThrownBy(() -> service.order(context(), days(), lookup))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.AI_RECOMMEND_FAILED);

        verify(aiClient, times(3)).chat(anyString(), anyString()); // 실패마다 1번씩만
    }

    @Test
    void 장소가_빠지거나_겹치거나_없는_장소이거나_날이_빠지거나_이유가_없으면_형식_오류() {
        AiOrderService.Payload payload = AiOrderService.payload(context(), days(), lookup);
        List<String> wrong = List.of(
                "{\"days\":[{\"day\":1,\"order\":[\"P1\"],\"reason\":\"이유\"}]}",
                "{\"days\":[{\"day\":1,\"order\":[\"P1\",\"P1\"],\"reason\":\"이유\"}]}",
                "{\"days\":[{\"day\":1,\"order\":[\"P1\",\"F1\"],\"reason\":\"이유\"}]}",
                "{\"days\":[{\"day\":1,\"order\":[\"P1\",\"P3\"],\"reason\":\"이유\"}]}",
                "{\"days\":[{\"day\":2,\"order\":[\"P1\",\"P2\"],\"reason\":\"이유\"}]}",
                "{\"days\":[]}",
                "{\"days\":[{\"day\":1,\"order\":[\"P1\",\"P2\"],\"reason\":\" \"}]}",
                "{\"days\":[{\"day\":1,\"order\":[\"P1\",\"P2\"],\"reason\":\"이유\"},"
                        + "{\"day\":1,\"order\":[\"P1\",\"P2\"],\"reason\":\"이유\"}]}",
                "순서를 정하지 못했어요",
                "{\"days\": [");
        for (String content : wrong) {
            assertThat(service.parse(content, payload)).as(content).isNull();
        }
        assertThat(service.parse(VALID, payload)).isNotNull();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    private ApiCallLog savedLog() {
        ArgumentCaptor<ApiCallLog> captor = ArgumentCaptor.forClass(ApiCallLog.class);
        verify(apiCallLogRepository).save(captor.capture());
        return captor.getValue();
    }
}
