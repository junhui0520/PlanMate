package com.planmate.ai.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.planmate.ai.client.AiClient;
import com.planmate.ai.service.AiPlan.DayAdvice;
import com.planmate.ai.service.AiPlan.DayRequest;
import com.planmate.ai.service.AiPlan.Density;
import com.planmate.ai.service.AiPlan.Mode;
import com.planmate.ai.service.AiPlan.Node;
import com.planmate.ai.service.AiPlan.OrderAdvisor;
import com.planmate.ai.service.AiPlan.Range;
import com.planmate.ai.service.AiPlan.RequestStop;
import com.planmate.ai.service.AiPlan.Travel;
import com.planmate.ai.service.AiPlan.TravelLookup;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.place.entity.ApiCallLog;
import com.planmate.place.entity.ApiCallLog.CallType;
import com.planmate.place.repository.ApiCallLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongFunction;

/**
 * 하루 방문 순서·추천 이유를 AI에게 묻기 (AIT-02-01 6, AIT-01-02, AIT-07-01).
 *
 * 보내는 것 (AIT-01-02 허용 목록만, Payload 레코드의 칸이 곧 허용 목록이다)
 * - 도시 이름, 이동수단, 밀도, 활동 시작·종료, N일차(실제 날짜·요일 없음)
 * - 그날 출발·도착 장소(도착·출발·숙소 장소의 이름·좌표), 하루 가용 시간
 * - 후보 장소(짧은 참조값 P1·P2..., 이름·카테고리·좌표·체류시간·필수 여부·그날 영업시간), 시간 고정 일정(F1..., 시각·체류시간)
 * - 그날 장소끼리 이동시간 표(분)와 추정값 표시
 * 보내지 않는 것: 개인 집·공항 정보, 계정·참여자 정보, 메모, 경비, 실제 날짜, 후보·방문 DB ID(참조값으로 바꿔 보냄)
 *
 * 받는 것: {"days":[{"day":1,"order":["P2","P1"],"reason":"..."}]}
 * - 보낸 날마다 한 번, 그날 P 참조값을 빠짐·중복 없이, 이유는 비어 있지 않게. 아니면 형식 오류
 * - 형식 오류만 1번 다시 묻는다(AIT-07-01). 그 밖의 실패는 바로 실패
 * - AI가 말한 이동시간 숫자는 쓰지 않는다(총 이동시간은 서버가 계산, AIT-02-01)
 *
 * 실패 안내 (AIT-07-01 문구)
 * - 시간 초과 -> AI_TIMEOUT, 호출 한도 초과 -> AI_RATE_LIMITED
 * - AI 서비스 오류·형식 오류(다시 물어도) -> AI_RECOMMEND_FAILED (기능정의서에 따로 문구가 없어 원인을 붙이지 않는 문구, 확정 필요)
 *
 * 외부 호출 기록(API_CALL_LOG): 추천 한 번에 한 줄, 종류 AI, 호출 수(다시 물으면 2), 결과, 응답 시간 합.
 * 여행·요청과 연결하지 않고 요청·답 원문은 저장하지 않는다. 사용량(토큰)은 서버 로그에만 남긴다
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiOrderService {

    /** 형식 오류일 때 다시 묻는 횟수 (AIT-07-01) */
    static final int FORMAT_RETRY = 1;
    /** 추천 이유 최대 길이. 넘으면 형식 오류 (AI에는 100자 이내로 요청) */
    static final int MAX_REASON_LENGTH = 300;

    static final String SYSTEM_PROMPT = """
            당신은 여행 일정에서 하루 안의 방문 순서를 정하는 도우미입니다.
            사용자 메시지의 JSON에는 날짜(day)별로 출발 장소(start), 도착 장소(end), 순서를 정할 장소(places),
            시각이 정해진 일정(fixedVisits), 이동시간 표(travel)가 있습니다.
            travel.minutes[i][j]는 travel.refs[i]에서 travel.refs[j]까지 걸리는 분이고, travel.estimated[i][j]가 1이면 직선거리로 어림한 값입니다.
            규칙
            1. 날마다 places의 ref를 모두 한 번씩만 써서 방문 순서를 정하세요. 장소를 빼거나 새로 넣지 마세요.
            2. start에서 출발해 end에서 끝납니다(없으면 null). fixedVisits는 정해진 시각에 가는 일정이라 순서에 넣지 마세요.
            3. 이동시간 합이 작고, 영업시간(openingHours)·체류시간(stayMinutes)·필수 방문(required)·가용 시간(availableFrom~availableTo, arriveEndBy)을 지키기 쉬운 순서를 고르세요.
            4. reason에는 그 순서를 고른 이유를 한국어 한두 문장, 100자 이내로 쓰세요. 이동시간 숫자는 쓰지 마세요.
            5. 다른 말 없이 아래 모양의 JSON만 답하세요. 보낸 모든 day를 넣으세요.
            {"days":[{"day":1,"order":["P2","P1"],"reason":"..."}]}
            """;

    private final AiClient aiClient;
    private final JsonMapper jsonMapper;
    private final ApiCallLogRepository apiCallLogRepository;

    /** AI를 부를 수 있는지(키 설정). 없으면 부르는 쪽이 서버 기준 순서로 추천한다(확정 필요) */
    public boolean isEnabled() {
        return aiClient.isConfigured();
    }

    /** 이번 추천에서 AI에게 하루 순서를 묻는 advisor. 실패하면 BusinessException(추천 실패)을 던진다 */
    public OrderAdvisor advisor(Context context) {
        return (days, lookup) -> order(context, days, lookup);
    }

    Map<Integer, DayAdvice> order(Context context, List<DayRequest> days, TravelLookup lookup) {
        Payload payload = payload(context, days, lookup);
        String user = jsonMapper.writeValueAsString(payload);

        LocalDateTime calledAt = DateTimeUtil.now();
        long started = System.nanoTime();
        int calls = 0;
        AiClient.Reply reply = null;
        Map<Integer, DayAdvice> advice = null;
        while (calls <= FORMAT_RETRY) {
            calls++;
            reply = aiClient.chat(SYSTEM_PROMPT, user);
            log.info("AI 호출: status={}, totalTokens={}", reply.status(), reply.totalTokens());
            if (reply.status() == AiClient.Status.OK) {
                advice = parse(reply.content(), payload);
                if (advice != null) {
                    break;
                }
                log.warn("AI 답 형식 오류: reason=INVALID_REPLY, call={}", calls);
            } else if (reply.status() != AiClient.Status.FORMAT) {
                break; // 형식 오류가 아니면 다시 묻지 않는다
            }
        }
        long responseMs = (System.nanoTime() - started) / 1_000_000;
        apiCallLogRepository.save(ApiCallLog.record(CallType.AI, ApiCallLog.Provider.EXAONE,
                advice == null ? ApiCallLog.Result.FAIL : ApiCallLog.Result.OK, null, calls, responseMs, calledAt));

        if (advice != null) {
            return advice;
        }
        throw new BusinessException(switch (reply.status()) {
            case TIMEOUT -> ErrorCode.AI_TIMEOUT;
            case RATE_LIMITED -> ErrorCode.AI_RATE_LIMITED;
            default -> ErrorCode.AI_RECOMMEND_FAILED; // AI 서비스 오류, 다시 물어도 형식 오류
        });
    }

    // ===== 보내는 내용 만들기 (허용 목록) =====

    static Payload payload(Context context, List<DayRequest> days, TravelLookup lookup) {
        List<PayloadDay> payloadDays = new ArrayList<>();
        for (DayRequest day : days) {
            List<String> refs = new ArrayList<>();
            List<Node> nodes = new ArrayList<>();
            PayloadEndpoint start = null;
            if (day.start() != null) {
                start = endpoint(context, day.start(), "S", true);
                refs.add("S");
                nodes.add(day.start());
            }
            List<PayloadPlace> places = new ArrayList<>();
            for (int i = 0; i < day.stops().size(); i++) {
                RequestStop stop = day.stops().get(i);
                Label label = context.labels().apply(stop.candidateId());
                String ref = "P" + (i + 1);
                places.add(new PayloadPlace(ref, label.name(), label.category(), coordinate(stop.node().lat()),
                        coordinate(stop.node().lng()), stop.stayMinutes(), stop.required(),
                        openingHours(stop, day)));
                refs.add(ref);
                nodes.add(stop.node());
            }
            List<PayloadFixed> fixed = new ArrayList<>();
            for (int i = 0; i < day.timePins().size(); i++) {
                RequestStop pin = day.timePins().get(i);
                Label label = context.labels().apply(pin.candidateId());
                String ref = "F" + (i + 1);
                fixed.add(new PayloadFixed(ref, label.name(), label.category(), coordinate(pin.node().lat()),
                        coordinate(pin.node().lng()), time(pin.fixedStart()), pin.stayMinutes()));
                refs.add(ref);
                nodes.add(pin.node());
            }
            PayloadEndpoint end = null;
            if (day.end() != null) {
                end = endpoint(context, day.end(), "E", false);
                refs.add("E");
                nodes.add(day.end());
            }
            List<List<Integer>> minutes = new ArrayList<>();
            List<List<Integer>> estimated = new ArrayList<>();
            for (Node from : nodes) {
                List<Integer> minuteRow = new ArrayList<>();
                List<Integer> estimatedRow = new ArrayList<>();
                for (Node to : nodes) {
                    if (from.key().equals(to.key())) { // 같은 장소 (예: 숙소에서 출발해 숙소로 돌아옴)
                        minuteRow.add(0);
                        estimatedRow.add(0);
                    } else {
                        Travel travel = lookup.known(from, to);
                        minuteRow.add(travel.minutes());
                        estimatedRow.add(travel.confirmed() ? 0 : 1);
                    }
                }
                minutes.add(minuteRow);
                estimated.add(estimatedRow);
            }
            payloadDays.add(new PayloadDay(day.dayNo(), start, end, time(day.windowStart()), time(day.windowEnd()),
                    day.deadline() == null ? null : time(day.deadline()), places, fixed,
                    new PayloadTravel(refs, minutes, estimated)));
        }
        return new Payload(context.city(), context.mode().name(), context.density().name(),
                time(context.activityStart()), time(context.activityEnd()), payloadDays);
    }

    // 출발·도착 장소: 도착 장소(첫날 출발) / 출발 장소(마지막 날 도착) / 숙소
    private static PayloadEndpoint endpoint(Context context, Node node, String ref, boolean isStart) {
        String role;
        if (isStart && sameNode(node, context.arrival())) {
            role = "ARRIVAL";
        } else if (!isStart && sameNode(node, context.departure())) {
            role = "DEPARTURE";
        } else {
            role = "LODGING";
        }
        return new PayloadEndpoint(ref, role, context.endpointNames().get(node.key()), coordinate(node.lat()),
                coordinate(node.lng()));
    }

    private static boolean sameNode(Node node, Node other) {
        return other != null && node.key().equals(other.key());
    }

    // 그날 영업시간 "09:00-18:00, 19:00-22:00" / "24시간" / "휴무" / 모르면 "unknown"
    private static String openingHours(RequestStop stop, DayRequest day) {
        if (stop.hours() == null) {
            return "unknown";
        }
        if (stop.hours().allDay()) {
            return "24시간";
        }
        List<Range> ranges = stop.hours().on(day.dayOfWeek());
        if (ranges.isEmpty()) {
            return "휴무";
        }
        List<String> parts = new ArrayList<>();
        for (Range range : ranges) {
            parts.add(time(range.open()) + "-" + time(range.close()));
        }
        return String.join(", ", parts);
    }

    // 자정부터 센 분 -> "HH:mm" (자정을 넘는 닫는 시각은 24:00 이상으로 둠)
    static String time(int minutes) {
        return String.format("%02d:%02d", minutes / 60, minutes % 60);
    }

    // 좌표는 소수 5자리(약 1m)까지만
    private static BigDecimal coordinate(double value) {
        return BigDecimal.valueOf(value).setScale(5, RoundingMode.HALF_UP);
    }

    // ===== 받은 답 읽기 =====

    /** 답을 읽어 일차 -> 순서·이유. 형식이 맞지 않으면 null */
    Map<Integer, DayAdvice> parse(String content, Payload payload) {
        String json = jsonObject(content);
        if (json == null) {
            return null;
        }
        Reply reply;
        try {
            reply = jsonMapper.readValue(json, Reply.class);
        } catch (RuntimeException e) {
            return null; // JSON이 아님 (예외에 답 원문이 들어갈 수 있어 남기지 않음)
        }
        return validate(reply, payload);
    }

    // 답 글에서 JSON 객체 부분만 (```json 같은 감싸는 글이 붙어 와도 읽게)
    static String jsonObject(String content) {
        if (content == null) {
            return null;
        }
        int start = content.indexOf('{');
        int end = content.lastIndexOf('}');
        return start < 0 || end <= start ? null : content.substring(start, end + 1);
    }

    static Map<Integer, DayAdvice> validate(Reply reply, Payload payload) {
        if (reply == null || reply.days() == null) {
            return null;
        }
        Map<Integer, PayloadDay> sent = new HashMap<>();
        payload.days().forEach(day -> sent.put(day.day(), day));
        Map<Integer, DayAdvice> advice = new LinkedHashMap<>();
        for (ReplyDay day : reply.days()) {
            if (day == null || day.day() == null || !sent.containsKey(day.day()) || advice.containsKey(day.day())) {
                return null; // 보내지 않은 날, 같은 날 두 번
            }
            List<PayloadPlace> places = sent.get(day.day()).places();
            Map<String, Integer> indexByRef = new HashMap<>();
            for (int i = 0; i < places.size(); i++) {
                indexByRef.put(places.get(i).ref(), i);
            }
            if (day.order() == null || day.order().size() != places.size()) {
                return null;
            }
            List<Integer> order = new ArrayList<>();
            Set<Integer> seen = new HashSet<>();
            for (String ref : day.order()) {
                Integer index = ref == null ? null : indexByRef.get(ref.strip());
                if (index == null || !seen.add(index)) {
                    return null; // 없는 장소, 같은 장소 두 번
                }
                order.add(index);
            }
            String reason = day.reason() == null ? "" : day.reason().strip();
            if (reason.isEmpty() || reason.length() > MAX_REASON_LENGTH) {
                return null;
            }
            advice.put(day.day(), new DayAdvice(List.copyOf(order), reason));
        }
        if (advice.size() != sent.size()) {
            return null; // 빠진 날
        }
        return advice;
    }

    // ===== 이번 추천의 재료 =====

    /**
     * AI에게 보낼 이번 추천의 재료. labels = 후보 ID -> 이름·카테고리(해외 후보는 이름이 없을 수 있음),
     * endpointNames = 장소 키 -> 도착·출발·숙소 장소 이름
     */
    public record Context(String city, Mode mode, Density density, int activityStart, int activityEnd,
                          Node arrival, Node departure, Map<String, String> endpointNames,
                          LongFunction<Label> labels) {
    }

    /** 후보 장소의 이름·카테고리 (모르면 null) */
    public record Label(String name, String category) {
    }

    // ===== 보내는 JSON 모양 = 허용 목록 (AIT-01-02). 칸을 늘릴 때는 기능정의서 허용 목록부터 확인 =====

    public record Payload(String city, String travelMode, String density, String activityStart, String activityEnd,
                   List<PayloadDay> days) {
    }

    public record PayloadDay(int day, PayloadEndpoint start, PayloadEndpoint end, String availableFrom, String availableTo,
                      String arriveEndBy, List<PayloadPlace> places, List<PayloadFixed> fixedVisits,
                      PayloadTravel travel) {
    }

    public record PayloadEndpoint(String ref, String role, String name, BigDecimal lat, BigDecimal lng) {
    }

    public record PayloadPlace(String ref, String name, String category, BigDecimal lat, BigDecimal lng, int stayMinutes,
                        boolean required, String openingHours) {
    }

    public record PayloadFixed(String ref, String name, String category, BigDecimal lat, BigDecimal lng, String start,
                        int stayMinutes) {
    }

    public record PayloadTravel(List<String> refs, List<List<Integer>> minutes, List<List<Integer>> estimated) {
    }

    // ===== 받는 JSON 모양 =====

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Reply(List<ReplyDay> days) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReplyDay(Integer day, List<String> order, String reason) {
    }
}
