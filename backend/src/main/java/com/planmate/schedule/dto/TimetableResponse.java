package com.planmate.schedule.dto;

import com.planmate.place.dto.PlaceResponse;
import com.planmate.route.dto.RouteSegmentResponse;
import com.planmate.schedule.entity.Visit;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * SCH-01-01 시간표 (여행 전체 일차). 약속: contracts/schedule.yaml TimetableResponse
 * - 일차 순서대로, 일차 안의 방문은 방문시간 -> 추가된 순서(방문 항목 ID). 목록 순서 = 지도 핀 번호
 * - 시간은 여행지 현지 값 그대로(시간대 변환 없음). 날짜 = 일차의 DAY_DATE
 * - 구글 장소는 placeName·address·category가 null이다(공동 후보와 같음, 화면이 후보 /places로 채움)
 * - 경고(겹침·이동시간 부족·활동시간 초과·자정 넘김)는 저장하지 않고 화면이 매번 계산한다(SCH-04-01)
 * - 구간(segments): 같은 날 앞 방문 -> 바로 다음 방문의 이동 정보(C RouteService 공통 구간 형식, RTE-02-01).
 *   방문이 n개면 n-1개, 방문 순서대로. 미확인이면 이동시간이 비어 있고(0분 아님), 조회 중이면 status = CHECKING
 */
public record TimetableResponse(Long tripId, List<Day> days) {

    /**
     * 일차 하나 (방문 없으면 visits는 빈 목록 -> "이 날은 아직 일정이 없어요.").
     * segments[i] = visits[i] -> visits[i+1] 구간 (fromVisitId·toVisitId로도 알 수 있음)
     */
    public record Day(Integer dayNo, LocalDate date, List<VisitItem> visits, List<RouteSegmentResponse> segments) {

        /** 구간 없이 만들 때 (구간은 빈 목록). 구간을 더하기 전 모양을 쓰는 곳(D 시험 등)이 그대로 동작하게 둔다 */
        public Day(Integer dayNo, LocalDate date, List<VisitItem> visits) {
            this(dayNo, date, visits, List.of());
        }
    }

    /** 방문 항목 하나 */
    public record VisitItem(
            Long visitId,
            Long candidateId,
            String startTime,       // "HH:mm" 현지
            Integer stayMinutes,
            Visit.PinType pinType,  // NONE / DATE / TIME
            Integer version,        // VISIT.VERSION (COL-06-02 전파 확인용)
            Place place,
            Memo memo               // 메모 없으면 null
    ) {
    }

    /** 방문한 장소 = 그 방문의 공동 후보 */
    public record Place(
            PlaceResponse.Provider provider,
            String placeId,
            String placeName,
            String address,
            BigDecimal lat,
            BigDecimal lng,
            PlaceResponse.Category category,
            Boolean required        // 필수 방문(지도 핀 별)
    ) {
    }

    /**
     * 메모 (SCH-05-01). "최종 수정 {updatedByNickname} · {기록 시각}".
     * updatedByNickname이 null이면(수정자 탈퇴·익명화) -> "탈퇴한 회원". 닉네임은 A MemberService.findNicknames
     */
    public record Memo(String content, Long updatedBy, String updatedByNickname, LocalDateTime updatedAt,
                       Integer version) {

        /** 닉네임 없이 만들기 (공개 화면·복제·시험 등, 예전 모양 그대로) */
        public Memo(String content, Long updatedBy, LocalDateTime updatedAt, Integer version) {
            this(content, updatedBy, null, updatedAt, version);
        }
    }
}
