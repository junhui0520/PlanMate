package com.planmate.admin.dto;

import com.planmate.community.dto.PostDetailResponse;

import java.util.List;

/**
 * 관리자 회원 상세에서 여행을 눌렀을 때의 일정 (ADM-01-01 "일정 내용 확인", 조회만).
 * 공개 일정과 같은 값(D PublicScheduleReader)이라 메모·실제 날짜·필수 방문·고정 상태는 없다.
 *
 * @param mapProvider 지도 제공자 "KAKAO" / "GOOGLE" (화면의 공개 일정 부품에 그대로 넘김)
 * @param days        N일차 순서, 방문 없는 날도 빈 목록
 */
public record AdminTripScheduleResponse(Long tripId, String title, String mapProvider,
                                        List<PostDetailResponse.PublicDay> days) {
}
