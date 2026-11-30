package com.planmate.collab.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 실시간으로 주고받는 메시지 모양 (contracts/collab.yaml ClientMessage·ServerMessage).
 * type으로 종류를 구별하고, 그 종류에 없는 칸은 보내지 않는다(null이면 JSON에서 빠짐).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SyncMessage(
        String type, // 화면 -> 서버: JOIN_TRIP, LEAVE_TRIP / 서버 -> 화면: TRIP_JOINED, TRIP_CHANGED, TRIP_ACCESS_ENDED, UNREAD_COUNT
        Long tripId,
        ChangeType changeType, // TRIP_CHANGED만
        List<ChangedTarget> targets, // TRIP_CHANGED만
        Long savedBy, // TRIP_CHANGED만: 저장한 회원. 시스템 작업(C 구간 경로 조회 등)이면 null -> JSON에서 빠짐
        LocalDateTime savedAt, // TRIP_CHANGED만
        Long unreadCount) { // UNREAD_COUNT만

    public static final String JOIN_TRIP = "JOIN_TRIP";
    public static final String LEAVE_TRIP = "LEAVE_TRIP";
    public static final String TRIP_JOINED = "TRIP_JOINED";
    public static final String TRIP_CHANGED = "TRIP_CHANGED";
    public static final String TRIP_ACCESS_ENDED = "TRIP_ACCESS_ENDED";
    public static final String UNREAD_COUNT = "UNREAD_COUNT";

    /** 바뀐 항목 종류 (contracts/collab.yaml ChangeType 표) */
    public enum ChangeType {
        VISIT, MEMO, CANDIDATE, TRIP_INFO, TRIP_PERIOD, CHECKLIST_ITEM, BUDGET_ITEM,
        ROUTE_SEGMENT // C 구간 경로 조회가 끝남. 대상 = 그 구간의 출발 방문 ID (11/30 C 요청)
    }

    /** 바뀐 항목 ID와 바뀐 뒤 버전 (버전이 없는 항목이면 version = null) */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ChangedTarget(Long id, Integer version) {
    }

    public static SyncMessage tripJoined(Long tripId) {
        return new SyncMessage(TRIP_JOINED, tripId, null, null, null, null, null);
    }

    public static SyncMessage tripChanged(Long tripId, ChangeType changeType, List<ChangedTarget> targets,
                                          Long savedBy, LocalDateTime savedAt) {
        return new SyncMessage(TRIP_CHANGED, tripId, changeType, targets, savedBy, savedAt, null);
    }

    public static SyncMessage tripAccessEnded(Long tripId) {
        return new SyncMessage(TRIP_ACCESS_ENDED, tripId, null, null, null, null, null);
    }

    public static SyncMessage unreadCount(long count) {
        return new SyncMessage(UNREAD_COUNT, null, null, null, null, null, count);
    }
}
