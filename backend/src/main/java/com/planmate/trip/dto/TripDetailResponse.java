package com.planmate.trip.dto;

import com.planmate.participant.entity.TripMember;
import com.planmate.trip.entity.City;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.entity.TripDay;

import java.time.LocalDate;
import java.util.List;

/**
 * TRP-02-02 여행 화면 기본 정보 (contracts/trip.yaml TripDetailResponse).
 * 여행 화면 위쪽 제목, 일정 화면의 현지 시간·날짜 탭·지도 제공자, 여행 설정 창 [일반]에 쓴다.
 */
public record TripDetailResponse(
        Long tripId,
        String title,
        CityResponse city, // 도시 이름·시간대·지도 제공자·중심 좌표
        LocalDate startDate,
        LocalDate endDate,
        Integer peopleCount,
        Trip.TravelMode travelMode, // 기본 이동수단 (RTE-01-01)
        TripMember.Role myRole, // 여는 시점의 내 역할 -> 화면이 편집 버튼을 고른다
        List<Day> days, // 1일차부터 순서대로
        int otherParticipantCount) { // 소유자를 뺀 참여자 수 (여행 삭제 확인 창 "참여자 n명이...", TRP-05-01)

    /** 참여자 수 없이 만들기 (예전 모양 그대로, 0명) */
    public TripDetailResponse(Long tripId, String title, CityResponse city, LocalDate startDate, LocalDate endDate,
                              Integer peopleCount, Trip.TravelMode travelMode, TripMember.Role myRole, List<Day> days) {
        this(tripId, title, city, startDate, endDate, peopleCount, travelMode, myRole, days, 0);
    }

    /** 일차 하나. 예: 1일차 2026-12-20 */
    public record Day(Integer dayNo, LocalDate dayDate) {
    }

    public static TripDetailResponse of(Trip trip, City city, TripMember.Role myRole, List<TripDay> days,
                                        int otherParticipantCount) {
        return new TripDetailResponse(
                trip.getTripId(),
                trip.getTitle(),
                CityResponse.from(city),
                trip.getStartDate(),
                trip.getEndDate(),
                trip.getPeopleCount(),
                trip.getTravelMode(),
                myRole,
                days.stream().map(day -> new Day(day.getDayNo(), day.getDayDate())).toList(),
                otherParticipantCount);
    }
}