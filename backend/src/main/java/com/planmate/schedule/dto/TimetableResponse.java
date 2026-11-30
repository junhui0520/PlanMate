package com.planmate.schedule.dto;

import com.planmate.place.dto.PlaceResponse;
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
 * - 구간 이동시간은 C의 RouteService가 합쳐지면 더한다
 */
public record TimetableResponse(Long tripId, List<Day> days) {

    /** 일차 하나 (방문 없으면 visits는 빈 목록 -> "이 날은 아직 일정이 없어요.") */
    public record Day(Integer dayNo, LocalDate date, List<VisitItem> visits) {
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
     * 메모 (SCH-05-01). updatedBy가 null이면 수정자가 탈퇴함 -> "탈퇴한 회원".
     * TODO(A에 요청): 닉네임 조회(MemberService)가 생기면 updatedByNickname을 더한다
     */
    public record Memo(String content, Long updatedBy, LocalDateTime updatedAt, Integer version) {
    }
}
