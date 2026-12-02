package com.planmate.schedule.dto;

import java.util.List;

/**
 * 바뀐 항목 점 (COL-06-01). 내가 아직 읽지 않은 일정 변경 알림의 대상 ID.
 * 일정 카드(visitIds)·후보 카드(candidateIds) 오른쪽 위 테두리에 점을 찍는다. 알림을 읽으면 빠진다(A 알림함).
 * 예: 지은이 2일차 일정을 고쳤고 하영이 아직 알림을 안 읽었으면 visitIds = [502]
 */
public record ChangedMarksResponse(List<Long> visitIds, List<Long> candidateIds) {
}
