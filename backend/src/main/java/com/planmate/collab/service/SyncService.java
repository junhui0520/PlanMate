package com.planmate.collab.service;

import com.planmate.collab.dto.SyncMessage;
import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.dto.SyncMessage.ChangedTarget;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 저장된 내용을 같은 여행 참여자 화면에 전파 (COL-06-01). 약속: contracts/collab.yaml
 * - 다른 파트는 저장하는 서비스 메서드 안에서 publishTripChange 등을 부르기만 하면 된다.
 *   실제 전송은 트랜잭션이 커밋된 뒤에 한다(저장 실패한 변경은 보내지 않음).
 * - 보내기 직전에 받는 사람의 현재 참여 권한을 다시 확인한다.
 * - 연결 목록은 서버 메모리에 둔다(서버 1대 기준, AGENTS_B §5).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncService {

    private final TripAccessChecker tripAccessChecker;
    private final JsonMapper jsonMapper;

    /** 연결 하나: 누구의 연결인지, 지금 들어가 있는 여행(없으면 null) */
    private static final class Connection {
        private final WebSocketSession session;
        private final Long memberId;
        private volatile Long tripId;

        private Connection(WebSocketSession session, Long memberId) {
            this.session = session;
            this.memberId = memberId;
        }
    }

    // WebSocket 세션 ID -> 연결
    private final Map<String, Connection> connections = new ConcurrentHashMap<>();

    // ===== TripSyncHandler가 부르는 것 (연결·여행 들어가기·나가기) =====

    /** 연결이 열림. session은 여러 스레드에서 보내도 안전하게 감싼 것을 넘긴다 */
    public void register(WebSocketSession session, Long memberId) {
        connections.put(session.getId(), new Connection(session, memberId));
    }

    /** 연결이 닫힘 */
    public void unregister(String sessionId) {
        connections.remove(sessionId);
    }

    /**
     * JOIN_TRIP: 참여 권한을 확인하고 그 여행의 변경을 받기 시작한다.
     * 참여자면 TRIP_JOINED, 아니면(참여 끝남·휴지통·없는 여행) TRIP_ACCESS_ENDED.
     * 한 연결은 여행 하나에만 들어가 있다(다른 여행에 들어가면 이전 여행에서는 나감).
     */
    public void join(String sessionId, Long tripId) {
        Connection connection = connections.get(sessionId);
        if (connection == null || tripId == null) {
            return;
        }
        if (isParticipant(tripId, connection.memberId)) {
            connection.tripId = tripId;
            send(connection, SyncMessage.tripJoined(tripId));
        } else {
            connection.tripId = null;
            send(connection, SyncMessage.tripAccessEnded(tripId));
        }
    }

    /** LEAVE_TRIP: 여행 화면을 나감. 연결은 그대로(알림 배지용) */
    public void leave(String sessionId, Long tripId) {
        Connection connection = connections.get(sessionId);
        if (connection != null && Objects.equals(connection.tripId, tripId)) {
            connection.tripId = null;
        }
    }

    // ===== 다른 서비스가 부르는 것 (contracts/collab.yaml 'SyncService') =====

    /**
     * 저장된 변경을 그 여행에 들어와 있는 다른 참여자에게 보낸다 (버전이 없는 항목).
     * 예: D 경비 항목 저장 후 publishTripChange(12L, BUDGET_ITEM, List.of(45L), memberId)
     * savedBy가 null이면 시스템 작업(예: C 구간 경로 조회 완료 ROUTE_SEGMENT)이라 저장한 사람 없이 모두에게 보낸다.
     */
    public void publishTripChange(Long tripId, ChangeType type, List<Long> targetIds, Long savedBy) {
        List<ChangedTarget> targets = targetIds.stream().map(id -> new ChangedTarget(id, null)).toList();
        publishVersionedChange(tripId, type, targets, savedBy);
    }

    /** 버전이 있는 항목(방문 항목·메모)의 변경. 예: List.of(new ChangedTarget(301L, 4)) */
    public void publishVersionedChange(Long tripId, ChangeType type, List<ChangedTarget> targets, Long savedBy) {
        SyncMessage message = SyncMessage.tripChanged(tripId, type, targets, savedBy, DateTimeUtil.now());
        afterCommit(() -> connections.values().stream()
                .filter(c -> Objects.equals(c.tripId, tripId))
                .filter(c -> !Objects.equals(c.memberId, savedBy)) // 저장한 사람 자신에게는 보내지 않음
                .forEach(c -> {
                    // 보내기 직전 권한 재확인. 참여가 끝났으면 바뀐 내용 대신 접근 종료를 보낸다
                    if (isParticipant(tripId, c.memberId)) {
                        send(c, message);
                    } else {
                        c.tripId = null;
                        send(c, SyncMessage.tripAccessEnded(tripId));
                    }
                }));
    }

    /** A 알림 배지 개수. 여행 화면이 아니어도 그 회원의 모든 연결에 보낸다 (SUP-03-01) */
    public void sendUnreadCount(Long memberId, long unreadCount) {
        SyncMessage message = SyncMessage.unreadCount(unreadCount);
        afterCommit(() -> connections.values().stream()
                .filter(c -> Objects.equals(c.memberId, memberId))
                .forEach(c -> send(c, message)));
    }

    /** 참여가 끝났을 때(나가기·내보내기·휴지통). 그 회원 화면에 TRIP_ACCESS_ENDED를 보내고 여행에서 뺀다 */
    public void disconnectFromTrip(Long tripId, Long memberId) {
        afterCommit(() -> connections.values().stream()
                .filter(c -> Objects.equals(c.memberId, memberId) && Objects.equals(c.tripId, tripId))
                .forEach(c -> {
                    c.tripId = null;
                    send(c, SyncMessage.tripAccessEnded(tripId));
                }));
    }

    /**
     * 여행이 휴지통으로 가서 모두 접근이 끝났을 때 (TRP-05-01). 그 여행에 들어와 있는 화면에 TRIP_ACCESS_ENDED를 보내고 여행에서 뺀다.
     * 지운 사람(exceptMemberId)의 화면은 삭제 뒤 스스로 목록으로 가므로 보내지 않는다.
     * 참여자 목록을 따로 받지 않고 연결 목록에서 그 여행에 들어와 있는 화면만 찾는다.
     */
    public void endTripAccess(Long tripId, Long exceptMemberId) {
        afterCommit(() -> connections.values().stream()
                .filter(c -> Objects.equals(c.tripId, tripId) && !Objects.equals(c.memberId, exceptMemberId))
                .forEach(c -> {
                    c.tripId = null;
                    send(c, SyncMessage.tripAccessEnded(tripId));
                }));
    }

    /**
     * 그 회원의 실시간 연결을 모두 닫는다 (A: ACC-04 비밀번호 변경·재설정 성공 뒤 모든 로그인 끊기, 11/30 A 요청).
     * 비밀번호 저장이 끝난 뒤에 부르므로 커밋을 기다리지 않고 바로 닫는다.
     * 화면은 연결이 끊긴 것으로 보고 다시 연결을 시도하지만, 로그인이 끝나서 연결되지 않는다(로그인 화면 이동은 A).
     */
    public void disconnectMember(Long memberId) {
        connections.values().stream()
                .filter(c -> Objects.equals(c.memberId, memberId))
                .toList() // 닫으면서 목록에서 빼므로 먼저 복사
                .forEach(c -> {
                    connections.remove(c.session.getId());
                    try {
                        c.session.close(CloseStatus.POLICY_VIOLATION);
                    } catch (IOException | RuntimeException e) {
                        log.debug("실시간 연결 닫기 실패: sessionId={}", c.session.getId());
                    }
                });
    }

    // ===== 내부 =====

    // 트랜잭션 안이면 커밋이 끝난 뒤에, 밖이면 바로 실행 (롤백되면 보내지 않음)
    private void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private boolean isParticipant(Long tripId, Long memberId) {
        try {
            tripAccessChecker.requireParticipant(tripId, memberId);
            return true;
        } catch (BusinessException e) {
            return false;
        }
    }

    // 보내기 실패(이미 끊긴 연결 등)는 그 연결만 건너뛴다. 끊긴 연결은 TripSyncHandler가 정리한다
    private void send(Connection connection, SyncMessage message) {
        if (!connection.session.isOpen()) {
            return;
        }
        try {
            connection.session.sendMessage(new TextMessage(jsonMapper.writeValueAsString(message)));
        } catch (IOException | RuntimeException e) {
            log.debug("실시간 전송 실패: sessionId={}, type={}", connection.session.getId(), message.type());
        }
    }
}
