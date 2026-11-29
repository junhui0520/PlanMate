package com.planmate.collab.websocket;

import com.planmate.collab.dto.SyncMessage;
import com.planmate.collab.service.SyncService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.security.Principal;

/**
 * WebSocket 연결·메시지 주고받기 (COL-06-01). 주소 /api/ws (common/config/WebSocketConfig에서 등록).
 * 연결은 로그인한 화면이 1개 연다(로그인 쿠키로 인증, /api/** 보안 규칙 그대로).
 * 화면이 보내는 메시지: JOIN_TRIP {tripId}, LEAVE_TRIP {tripId} (contracts/collab.yaml)
 */
@Component
@RequiredArgsConstructor
public class TripSyncHandler extends TextWebSocketHandler {

    // 한 연결로 여러 스레드가 동시에 보내도 안전하게: 보내기 최대 5초 기다림, 밀린 메시지 최대 64KB
    private static final int SEND_TIME_LIMIT_MS = 5_000;
    private static final int BUFFER_SIZE_LIMIT = 64 * 1024;

    private final SyncService syncService;
    private final JsonMapper jsonMapper;

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        // 로그인 주체(LoginMember)의 이름 = 회원 번호 (ACC-07-01)
        Principal principal = session.getPrincipal();
        if (principal == null) {
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        Long memberId = Long.valueOf(principal.getName());
        syncService.register(new ConcurrentWebSocketSessionDecorator(session, SEND_TIME_LIMIT_MS, BUFFER_SIZE_LIMIT), memberId);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        SyncMessage received;
        try {
            received = jsonMapper.readValue(message.getPayload(), SyncMessage.class);
        } catch (JacksonException e) {
            return; // JSON이 아니거나 모양이 다르면 무시
        }
        if (received.type() == null) {
            return;
        }
        switch (received.type()) {
            case SyncMessage.JOIN_TRIP -> syncService.join(session.getId(), received.tripId());
            case SyncMessage.LEAVE_TRIP -> syncService.leave(session.getId(), received.tripId());
            default -> {
                // 화면이 보낼 수 없는 종류는 무시
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        syncService.unregister(session.getId());
    }
}
