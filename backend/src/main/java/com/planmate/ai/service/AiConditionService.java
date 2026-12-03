package com.planmate.ai.service;

import com.planmate.ai.dto.AiConditionRequest;
import com.planmate.ai.dto.AiConditionRequest.PlaceInput;
import com.planmate.ai.service.AiPlan.Condition;
import com.planmate.ai.service.AiPlan.Density;
import com.planmate.ai.service.AiPlan.EndpointKind;
import com.planmate.ai.service.AiPlan.Mode;
import com.planmate.ai.service.AiPlan.Node;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.ApiResponse.FieldErrorData;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.trip.entity.City;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI 추천 조건 서버 검사 (AIT-01-01). 조건은 저장하지 않고, 검사를 통과하면 계산용 값(AiPlan.Condition)으로 바꾼다.
 * 화면(aiApi.ts validateAiCondition)과 같은 규칙을 화면을 거치지 않은 요청에 대비해 다시 검사한다.
 * 걸리면 INVALID_INPUT(400) + fieldErrors(field = 요청 칸 이름, message = 칸 아래 문구).
 *
 * - 기본 이동수단·일정 밀도·활동 시작·종료·첫날 도착 장소·첫날 도착 시각은 필수 (마지막 날 출발 장소·시각, 숙소는 선택)
 * - 시각은 "HH:mm"(00:00~23:55, 5분 단위)
 * - 활동 시작 < 종료 / 첫날 도착 시각 < 활동 종료 / 마지막 날 출발 시각 > 활동 시작 / 당일치기(1일): 도착 < 출발
 * - 도착·출발 장소·숙소는 장소 검색으로 고른 장소만: 여행 도시의 지도 제공자와 같은 제공자, 장소 ID·좌표가 있는 장소
 */
@Service
public class AiConditionService {

    // 기능정의서 AIT-01-01 '예외·오류 안내 문구'
    static final String ACTIVITY_ORDER = "활동 종료 시각은 시작 시각보다 늦어야 해요.";
    static final String ARRIVAL_AFTER_END = "첫날 도착 시각이 활동 종료 시각보다 늦어요.";
    static final String DEPARTURE_BEFORE_START = "출발 시각이 활동 시작 시각보다 빨라요.";
    /** 당일치기에서 도착이 출발보다 늦거나 같을 때. 정의서에 문구가 없어 화면과 같은 문구(확정 필요) */
    static final String SAME_DAY_ORDER = "출발 시각은 도착 시각보다 늦어야 해요.";

    private static final Pattern TIME = Pattern.compile("^([01]\\d|2[0-3]):([0-5]\\d)$");
    /** 출발 장소 이름에 이 말이 있으면 공항으로 본다(출발 여유 120분). 확정 필요 */
    private static final List<String> AIRPORT_WORDS = List.of("공항", "airport", "空港", "机场", "機場");

    /**
     * 조건 검사 + 계산용 값으로 바꾸기
     *
     * @param mapProvider 여행 도시의 지도 제공자 (국내 KAKAO / 해외 GOOGLE)
     * @param dayCount    여행 일수 (당일치기 검사)
     */
    public Condition toCondition(AiConditionRequest request, City.MapProvider mapProvider, int dayCount) {
        if (request == null) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        List<FieldErrorData> errors = new ArrayList<>();
        if (request.travelMode() == null) {
            errors.add(invalid("travelMode"));
        }
        if (request.density() == null) {
            errors.add(invalid("density"));
        }
        Integer start = requiredTime("activityStart", request.activityStart(), errors);
        Integer end = requiredTime("activityEnd", request.activityEnd(), errors);
        Integer arrivalTime = requiredTime("arrivalTime", request.arrivalTime(), errors);
        Integer departureTime = optionalTime("departureTime", request.departureTime(), errors);
        Node arrival = requiredPlace("arrivalPlace", request.arrivalPlace(), mapProvider, errors);
        Node departure = optionalPlace("departurePlace", request.departurePlace(), mapProvider, errors);
        Node lodging = optionalPlace("lodgingPlace", request.lodgingPlace(), mapProvider, errors);

        if (start != null && end != null && start >= end) {
            errors.add(new FieldErrorData("activityEnd", ACTIVITY_ORDER));
        }
        if (arrivalTime != null && end != null && arrivalTime >= end) {
            errors.add(new FieldErrorData("arrivalTime", ARRIVAL_AFTER_END));
        }
        if (departureTime != null && start != null && departureTime <= start) {
            errors.add(new FieldErrorData("departureTime", DEPARTURE_BEFORE_START));
        } else if (dayCount == 1 && arrivalTime != null && departureTime != null && arrivalTime >= departureTime) {
            errors.add(new FieldErrorData("departureTime", SAME_DAY_ORDER));
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, List.copyOf(errors));
        }

        EndpointKind departureKind = departure == null ? null : endpointKind(request.departurePlace());
        return new Condition(Mode.valueOf(request.travelMode().name()), Density.valueOf(request.density().name()),
                start, end, arrival, arrivalTime, departure, departureTime, departureKind, lodging);
    }

    /**
     * 출발 장소 종류 -> 출발 여유 (기준값 확정: 해외 공항 120분 / 역·터미널 30분).
     * 카테고리가 교통(공항·역)이면 이름으로 공항·역을 나누고, 그 밖의 장소는 여유 0분.
     * 국내 공항과 그 밖의 장소 값은 정의서에 없어 공항은 모두 120분, 그 밖은 0분으로 둔다(확정 필요)
     */
    static EndpointKind endpointKind(PlaceInput place) {
        if (place.category() != PlaceResponse.Category.TRANSPORT) {
            return EndpointKind.OTHER;
        }
        String name = place.placeName() == null ? "" : place.placeName().toLowerCase(Locale.ROOT);
        return AIRPORT_WORDS.stream().anyMatch(name::contains) ? EndpointKind.AIRPORT : EndpointKind.STATION;
    }

    /** "HH:mm" -> 자정부터 센 분. 형식이 틀렸거나 5분 단위가 아니면 null */
    static Integer minutesOf(String hhmm) {
        if (hhmm == null) {
            return null;
        }
        Matcher matcher = TIME.matcher(hhmm);
        if (!matcher.matches()) {
            return null;
        }
        int minute = Integer.parseInt(matcher.group(2));
        if (minute % 5 != 0) {
            return null;
        }
        return Integer.parseInt(matcher.group(1)) * 60 + minute;
    }

    private static Integer requiredTime(String field, String value, List<FieldErrorData> errors) {
        Integer minutes = minutesOf(value);
        if (minutes == null) {
            errors.add(invalid(field));
        }
        return minutes;
    }

    private static Integer optionalTime(String field, String value, List<FieldErrorData> errors) {
        if (value == null) {
            return null;
        }
        return requiredTime(field, value, errors);
    }

    // 필수 장소 칸: 비어 있으면 오류, 있으면 optionalPlace와 같은 검사
    private static Node requiredPlace(String field, PlaceInput place, City.MapProvider mapProvider,
                                      List<FieldErrorData> errors) {
        if (place == null) {
            errors.add(invalid(field));
            return null;
        }
        return optionalPlace(field, place, mapProvider, errors);
    }

    // 장소 검색으로 고른 장소인지(여행 도시의 제공자, 장소 ID·좌표 있음). 비어 있으면 null(선택 칸)
    private static Node optionalPlace(String field, PlaceInput place, City.MapProvider mapProvider,
                                      List<FieldErrorData> errors) {
        if (place == null) {
            return null;
        }
        boolean sameProvider = place.provider() != null && mapProvider != null
                && place.provider().name().equals(mapProvider.name());
        if (!sameProvider || place.placeId() == null || place.placeId().isBlank()
                || !validLocation(place.lat(), place.lng())) {
            errors.add(invalid(field));
            return null;
        }
        return new Node(place.provider().name(), place.placeId().strip(),
                place.lat().doubleValue(), place.lng().doubleValue());
    }

    // 좌표가 있고 범위 안이며 (0, 0)이 아님 (위치가 확인된 장소만)
    static boolean validLocation(BigDecimal lat, BigDecimal lng) {
        if (lat == null || lng == null) {
            return false;
        }
        if (lat.signum() == 0 && lng.signum() == 0) {
            return false;
        }
        return lat.abs().compareTo(BigDecimal.valueOf(90)) <= 0 && lng.abs().compareTo(BigDecimal.valueOf(180)) <= 0;
    }

    private static FieldErrorData invalid(String field) {
        return new FieldErrorData(field, ErrorCode.INVALID_INPUT.getMessage());
    }
}
