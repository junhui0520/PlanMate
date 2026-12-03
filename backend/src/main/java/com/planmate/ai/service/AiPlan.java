package com.planmate.ai.service;

import java.time.DayOfWeek;
import java.util.List;
import java.util.Map;

/**
 * AI 일정 추천 계산(AIT-02-01·02-02)에 쓰는 값 모음. 서버 안에서만 쓴다(AI·화면에 그대로 나가지 않음).
 * 시각은 자정부터 센 분(예: 09:30 = 570)으로 다룬다. 실제 날짜는 요일(영업시간 확인)에만 쓰고 AI에 보내지 않는다(AIT-01-02).
 */
public final class AiPlan {

    private AiPlan() {
    }

    /** 하루 최대 방문 수 (B 기준과 같음, SCH-02-01) */
    public static final int MAX_VISITS_PER_DAY = 25;
    /** 하루의 끝. 종료시각이 24:00를 넘는 배치는 만들지 않는다(AIT-02-02) */
    public static final int END_OF_DAY = 24 * 60;
    /** 첫날 도착 후 준비 시간 (기준값 확정 30분) */
    public static final int ARRIVAL_PREP_MINUTES = 30;

    /** 장소 하나의 위치와 경로 조회 기준 (공통 장소 형식의 제공자·장소 ID·좌표) */
    public record Node(String provider, String placeId, double lat, double lng) {
        /** 같은 장소인지 보는 값 (제공자 + 장소 ID) */
        public String key() {
            return provider + ":" + placeId;
        }
    }

    /** 이번 추천의 기본 이동수단 (AIT-01-01, TRIP.TRAVEL_MODE와 같은 값) */
    public enum Mode { TRANSIT_WALK, CAR }

    /** 일정 밀도 (기준값 확정): 여유 하루 3곳 / 보통 4~5곳 / 알참 6곳 이상 */
    public enum Density {
        RELAXED(3), NORMAL(5), PACKED(MAX_VISITS_PER_DAY);

        private final int maxPerDay;

        Density(int maxPerDay) {
            this.maxPerDay = maxPerDay;
        }

        /** 하루에 넣을 수 있는 방문 수(고정 일정 포함). 알참은 시간이 허락하는 만큼(최대 25) */
        public int maxPerDay() {
            return maxPerDay;
        }
    }

    /**
     * 마지막 날 출발 장소 종류 -> 출발 여유 (기준값 확정: 해외 공항 120분 / 역·터미널 30분).
     * 국내 공항과 그 밖의 장소는 정의서에 값이 없다(확정 필요): 공항은 모두 120분, 그 밖은 0분으로 둔다
     */
    public enum EndpointKind {
        AIRPORT(120), STATION(30), OTHER(0);

        private final int marginMinutes;

        EndpointKind(int marginMinutes) {
            this.marginMinutes = marginMinutes;
        }

        public int marginMinutes() {
            return marginMinutes;
        }
    }

    /** 기존 방문 항목의 고정 상태 (B SCH-04-02): 고정 없음 / 날짜 고정 / 시간 고정(방문시간 + 체류시간) */
    public enum Pin { NONE, DATE, TIME }

    /**
     * 추천 조건 (AIT-01-01, 서버 검사를 통과한 값). 도착·출발·숙소는 없으면 null.
     * departureKind는 출발 장소가 있을 때만 쓴다
     */
    public record Condition(Mode mode, Density density, int activityStart, int activityEnd,
                            Node arrival, Integer arrivalTime, Node departure, Integer departureTime,
                            EndpointKind departureKind, Node lodging) {
    }

    /** 여는 시각~닫는 시각 [open, close). close가 1440보다 크면 자정을 넘겨 연다 */
    public record Range(int open, int close) {
    }

    /** 요일별 영업시간. 그 요일 목록이 비어 있으면 그날은 휴무. allDay = 24시간 영업 */
    public record WeeklyHours(Map<DayOfWeek, List<Range>> byDay, boolean allDay) {

        public static WeeklyHours always() {
            return new WeeklyHours(Map.of(), true);
        }

        public List<Range> on(DayOfWeek day) {
            return byDay.getOrDefault(day, List.of());
        }
    }

    /**
     * 배치할 공동 후보 하나 (고정되지 않은 것).
     * stayMinutes: 기존 방문 항목이 있으면 그 값, 없으면 권장 체류시간(PLC-02-01). visitId: 다시 쓸 기존 방문 항목(없으면 null).
     * hours: 영업시간을 모르면 null('영업시간 미확인' 경고)
     */
    public record Place(long candidateId, Node node, boolean required, int stayMinutes, Long visitId, WeeklyHours hours) {
    }

    /** 고정된 기존 방문 항목. 시간 고정이면 start·stayMinutes를 그대로 쓰고, 날짜 고정이면 그날 안에서 시간만 새로 정한다 */
    public record PinnedVisit(long visitId, long candidateId, int dayNo, Pin pin, int start, int stayMinutes,
                              Node node, WeeklyHours hours) {
    }

    /** 여행 날짜 하나. 요일은 영업시간 확인에만 쓴다 */
    public record Day(int dayNo, DayOfWeek dayOfWeek) {
    }

    /** 두 장소 사이 이동시간. confirmed = 실제 경로 조회 값(false면 직선거리 추정값이거나 조회 실패) */
    public record Travel(int minutes, boolean confirmed) {
    }

    // ===== 결과 (화면으로 보낼 추천안의 재료, AIT-02-02 '추천안 내용') =====

    /** 결과 상태: 추천 완료 / 확인 필요 / 검토 필요 */
    public enum Status { DONE, NEEDS_CONFIRM, NEEDS_REVIEW }

    /** 경고 종류 */
    public enum WarningType {
        /** 영업시간 정보가 없어 확인하지 못함 -> 확인 필요 */
        OPENING_HOURS_UNKNOWN,
        /** 실제 이동시간을 확인하지 못한 구간이 있음 -> 검토 필요(적용 불가, D02) */
        TRAVEL_UNCONFIRMED,
        /** 고정 일정끼리 겹치거나 하루 가용 시간 밖이라 지킬 수 없음 -> 검토 필요 */
        PIN_CONFLICT,
        /** 필수 방문 장소를 일정에 넣지 못함 -> 검토 필요 */
        REQUIRED_UNPLACED
    }

    /** 경고 하나. 해당하지 않는 칸은 null */
    public record Warning(WarningType type, Integer dayNo, Long candidateId, Long visitId) {
    }

    /**
     * 추천 시간표의 방문 하나. visitId = 다시 쓰는 기존 방문 항목(새로 넣는 장소면 null).
     * travelMinutes: 앞 장소(그날 첫 방문이면 출발 장소, 없으면 null)에서 오는 이동시간. travelConfirmed = 실제 조회 값인지
     */
    public record PlannedVisit(Long visitId, long candidateId, int start, int stayMinutes, Pin pin,
                               Integer travelMinutes, boolean travelConfirmed) {
    }

    public record PlannedDay(int dayNo, List<PlannedVisit> visits) {
    }

    /**
     * 계산 결과. unplacedCandidateIds = 일정에 넣지 못한 장소(공동 후보에 그대로 남음).
     * defaultOrderMinutes / recommendedOrderMinutes = 기본 순서(후보 추가 순서)와 추천 순서의 총 이동시간(서버 계산, V04 비교).
     * serverOrderMinutes = 같은 장소를 서버 기준 순서(DayOrderer)로 갔을 때의 총 이동시간(AI 순서와 비교, AIT-02-01 7).
     * reasons = 일차 -> AI가 정한 추천 이유. AI 순서를 그대로 쓴 날만 있다
     */
    public record Result(Status status, List<PlannedDay> days, List<Long> unplacedCandidateIds, List<Warning> warnings,
                         int requiredMissing, int defaultOrderMinutes, int recommendedOrderMinutes,
                         int serverOrderMinutes, Map<Integer, String> reasons) {
    }

    // ===== AI에게 하루 순서를 묻기 (AIT-02-01 6) =====

    /**
     * AI에게 보낼 하루 하나. 장소 이름·카테고리 같은 표시 정보는 부르는 쪽(AiRecommendService)이 candidateId로 붙인다.
     * stops = 순서를 정할 장소(공동 후보 + 날짜 고정), timePins = 시각이 정해진 일정(순서에 넣지 않음).
     * dayOfWeek는 영업시간을 고르는 데만 쓰고 AI에 보내지 않는다(실제 날짜 제외, AIT-01-02)
     */
    public record DayRequest(int dayNo, DayOfWeek dayOfWeek, Node start, Node end, int windowStart, int windowEnd,
                             Integer deadline, List<RequestStop> stops, List<RequestStop> timePins) {
    }

    /** DayRequest의 장소 하나. fixedStart는 시간 고정일 때만 */
    public record RequestStop(long candidateId, Node node, int stayMinutes, boolean required, Integer fixedStart,
                              WeeklyHours hours) {
    }

    /** AI가 정한 하루 순서: order = DayRequest.stops의 번호(0부터)를 방문 순서대로, 빠짐·중복 없음 */
    public record DayAdvice(List<Integer> order, String reason) {
    }

    /** 하루 순서를 정해 주는 곳 (AI). 일차 -> 순서. 돌려주지 않은 날은 서버 기준 순서를 쓴다 */
    public interface OrderAdvisor {

        /** lookup.known으로 그날 이동시간 표를 읽는다(이미 준비된 값만, 외부 호출 없음) */
        Map<Integer, DayAdvice> advise(List<DayRequest> days, TravelLookup lookup);
    }

    /** 이동시간을 알려 주는 곳. 직선거리 추정(TravelEstimator) 또는 실제 경로 조회(RouteTravelLookup, RTE-02) */
    public interface TravelLookup {

        /**
         * 하루 순서를 정하기 전에 그날 장소(출발·도착 장소 포함)를 알려 준다. 실제 경로 조회는 여기서
         * 그날 이동시간 표를 미리 조회한다(10곳 이하 모든 쌍, 넘으면 가까운 5곳까지, AIT-02-01). 추정만 할 때는 할 일 없음
         */
        default void prepare(List<Node> nodes) {
        }

        /**
         * 순서가 정해진 뒤 시간표를 만들기 전에 그 순서대로 이어지는 장소(출발 장소·방문·도착 장소)를 알려 준다.
         * 실제 경로 조회는 아직 모르는 연속 구간을 여기서 한꺼번에 조회한다(시간표를 만들며 하나씩 기다리지 않게). 추정만 할 때는 할 일 없음
         */
        default void prepareRoute(List<Node> route) {
        }

        /** 순서 계산용: 이미 아는 값이 있으면 그 값, 없으면 직선거리 추정값. 외부를 부르지 않는다 */
        Travel known(Node from, Node to);

        /** 시간표용: 실제 이동시간. 아직 모르면 이때 조회하고, 조회하지 못하면 추정값(confirmed = false) */
        Travel actual(Node from, Node to);
    }

    /** 5분 단위 올림 (방문시간 5분 단위, AIT-02-02) */
    public static int ceil5(int minutes) {
        return Math.floorDiv(minutes + 4, 5) * 5;
    }
}
