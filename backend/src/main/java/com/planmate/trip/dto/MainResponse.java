package com.planmate.trip.dto;

import com.planmate.participant.entity.TripMember;

import java.time.LocalDate;

/**
 * TRP-02-03 회원 메인 화면 데이터 (contracts/trip.yaml MainResponse).
 * 커뮤니티 인기 여행 3개는 화면이 D의 공개 목록 API(좋아요순)로 따로 받는다.
 */
public record MainResponse(
        UpcomingTrip upcomingTrip) { // 다가오는 여행 1개, 없으면 null

    /**
     * 다가오는 여행 카드 (Figma MAIN-02).
     * 제목 + "D-8"(진행 중이면 "여행 중") / "TOKYO" + "도쿄 · 일본" / "도쿄 · 2026.11.20(금) ~ 11.23(월) · 4일 · 4명 · 소유자"
     * / "일정 4곳 · 후보 12곳 · 체크리스트 2/6 완료"
     */
    public record UpcomingTrip(
            Long tripId,
            String title,
            String cityName, // 도시명 한글
            String cityNameEn, // 도시명 영문. 카드에 대문자로 크게 (예: TOKYO, 내 여행 카드와 같음)
            String countryCode, // 국가 코드 2자리 (예: JP). 화면이 나라 이름으로 바꿔 "도쿄 · 일본"
            LocalDate startDate,
            LocalDate endDate,
            Integer peopleCount,
            TripMember.Role myRole,
            boolean traveling, // 시작일 <= 여행 도시 현지 오늘 <= 종료일
            Integer daysLeft, // 남은 날 = 시작일 - 여행 도시 현지 오늘 (D-n). 진행 중이면 null
            Integer visitCount, // 방문 항목 수 (없으면 0)
            Integer candidateCount, // 공동 후보 수 (없으면 0)
            Integer checklistDone, // 공동 체크리스트 완료 항목 수 (D countSharedProgress)
            Integer checklistTotal) { // 공동 체크리스트 전체 항목 수
    }
}
