package com.planmate.ai.dto;

import com.planmate.place.dto.PlaceResponse;
import com.planmate.schedule.entity.Visit;
import com.planmate.trip.entity.Trip;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * AI 추천안 (AIT-02-02 '추천안 내용' + AIT-01-02 생성 기준 상태). 약속은 contracts/ai.yaml.
 * 서버에 저장하지 않는다. 화면이 들고 있다가 미리보기(AIT-05)·적용(AIT-06)에 쓴다.
 * 하루 순서·추천 이유는 AI가 정하고, 시간·총 이동시간은 서버가 계산한다. AI 키가 없는 컴퓨터에서는 서버 기준 순서(이유 없음).
 *
 * @param status               추천 완료 / 확인 필요 / 검토 필요(적용 불가)
 * @param travelMode           이번 추천에 쓴 이동수단 (여행의 기본 이동수단은 바꾸지 않음)
 * @param days                 일차별 시간표 (여행 날짜 전부, 방문이 없는 날은 빈 목록)
 * @param unplacedPlaces       일정에 넣지 못한 장소 (공동 후보에 그대로 남음, 이유는 적지 않음)
 * @param warnings             경고 (결과 상태의 근거)
 * @param requiredMissing      일정에 넣지 못한 필수 방문 장소 수 ("필수 방문 장소 n곳을 ..."의 n)
 * @param travelTotal          기본 순서(후보 추가 순서)·추천 순서·서버 기준 순서의 총 이동시간 (서버 계산, V04·AIT-02-01)
 * @param baseline             생성 기준 상태: 추천을 만들 때 일정에 있던 방문 항목 ID·버전 (적용 때 비교, AIT-06)
 * @param repeatVisitsRemoved  같은 장소를 여러 번 넣은 방문 중 추천안에서 빠진 수. 적용하면 일정에서 삭제된다
 *                             (장소마다 방문 하나만 다시 쓰기 때문, 미리보기에 안내)
 */
public record AiPlanResponse(
        Status status,
        Trip.TravelMode travelMode,
        List<Day> days,
        List<Place> unplacedPlaces,
        List<Warning> warnings,
        int requiredMissing,
        TravelTotal travelTotal,
        List<BaseVisit> baseline,
        int repeatVisitsRemoved) {

    /** 결과 상태 (AIT-02-02) */
    public enum Status {
        DONE,          // 추천 완료: 필수 방문 모두 배치 + 고정 충돌 없음 + 모든 구간 이동시간 확인
        NEEDS_CONFIRM, // 확인 필요: 영업시간 미확인 등 참고 정보 부족만 있음 -> 경고 확인 후 적용 가능
        NEEDS_REVIEW   // 검토 필요: 필수 방문 누락·고정 충돌·이동시간 미확인 중 하나라도 있음 -> 적용 불가
    }

    /** 경고 종류 */
    public enum WarningType {
        OPENING_HOURS_UNKNOWN, // 영업시간 미확인 (확인 필요)
        TRAVEL_UNCONFIRMED,    // 이동시간 미확인 구간 (검토 필요)
        PIN_CONFLICT,          // 고정 일정끼리 겹치거나 하루 가용 시간 밖 (검토 필요)
        REQUIRED_UNPLACED      // 필수 방문 장소를 일정에 넣지 못함 (검토 필요)
    }

    /**
     * 일차 하나. date는 화면 표시용(AI에는 실제 날짜를 보내지 않음, AIT-01-02).
     * reason = 그날 방문 순서의 추천 이유(AI가 쓴 글). AI 순서를 쓰지 않은 날(서버 기준 순서로 다시 만든 날, AI 키 없음,
     * 방문할 장소가 없는 날)은 null
     */
    public record Day(int dayNo, LocalDate date, List<PlannedVisit> visits, String reason) {
    }

    /**
     * 추천 시간표의 방문 하나 (시간순).
     *
     * @param visitId         다시 쓰는 기존 방문 항목 ID (새로 넣는 장소면 null)
     * @param startTime       방문시간 "HH:mm" (5분 단위)
     * @param stayMinutes     체류시간(분). 기존 방문은 기존 값, 새 장소는 권장 체류시간
     * @param pinType         고정 상태 (고정 항목만 '고정'으로 표시, AIT-05-01)
     * @param travelMinutes   앞 장소(그날 첫 방문이면 도착 장소·숙소)에서 오는 이동시간(분). 앞 장소가 없으면 null
     * @param travelConfirmed 실제 조회한 이동시간인지. false면 직선거리 추정값 = '이동시간 미확인'
     */
    public record PlannedVisit(Long visitId, String startTime, int stayMinutes, Visit.PinType pinType,
                               Integer travelMinutes, boolean travelConfirmed, Place place) {
    }

    /**
     * 공동 후보 장소 (B 후보 목록과 같은 값). 해외(구글) 장소는 이름·주소·카테고리가 null이다
     * (구글 장소 정보는 저장하지 않음, 화면이 후보 카드처럼 B의 장소 정보 조회로 채운다).
     */
    public record Place(Long candidateId, PlaceResponse.Provider provider, String placeId, String placeName,
                        String address, BigDecimal lat, BigDecimal lng, PlaceResponse.Category category,
                        boolean required) {
    }

    /** 경고 하나. 해당하지 않는 칸은 null */
    public record Warning(WarningType type, Integer dayNo, Long candidateId, Long visitId) {
    }

    /**
     * 총 이동시간(분, 서버가 이동시간 표로 계산. AI가 말한 숫자는 쓰지 않음).
     * defaultOrderMinutes = 기본 순서(후보 추가 순서), recommendedOrderMinutes = 추천 순서,
     * serverOrderMinutes = 같은 장소를 서버 기준 순서(가까운 곳부터 잇고 교차 구간 풀기)로 갔을 때 (AI 순서와 비교, AIT-02-01 7)
     */
    public record TravelTotal(int defaultOrderMinutes, int recommendedOrderMinutes, int serverOrderMinutes) {
    }

    public record BaseVisit(Long visitId, Integer version) {
    }
}
