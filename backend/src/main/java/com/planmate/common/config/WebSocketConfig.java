package com.planmate.common.config;

import com.planmate.collab.websocket.TripSyncHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/**
 * WebSocket 연결 주소 설정 (COL-06-01 변경 전파). STOMP·SockJS는 쓰지 않는다.
 * 허용 origin은 프론트 주소(planmate.frontend-url) 하나.
 */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    private final String frontendUrl;
    private final TripSyncHandler tripSyncHandler;

    public WebSocketConfig(@Value("${planmate.frontend-url}") String frontendUrl, TripSyncHandler tripSyncHandler) {
        this.frontendUrl = frontendUrl;
        this.tripSyncHandler = tripSyncHandler;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // B COL-06-01 변경 전파 (contracts/collab.yaml). /api/** 보안 규칙대로 로그인해야 연결된다
        registry.addHandler(tripSyncHandler, "/api/ws").setAllowedOrigins(frontendUrl);
    }
}
