package com.planmate.collab.service;

import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.dto.SyncMessage.ChangedTarget;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.participant.entity.TripMember.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

/**
 * COL-06-01 변경 전파 확인. WebSocket 연결은 가짜(Mock) 세션으로 두고 보낸 메시지(JSON)를 본다.
 */
@ExtendWith(MockitoExtension.class)
class SyncServiceTest {

    private static final Long TRIP_ID = 12L;
    private static final Long ALICE = 1L; // 저장한 사람
    private static final Long BOB = 2L; // 같은 여행 참여자

    @Mock
    private TripAccessChecker tripAccessChecker;

    private SyncService syncService;
    private WebSocketSession aliceSession;
    private WebSocketSession bobSession;

    @BeforeEach
    void setUp() {
        syncService = new SyncService(tripAccessChecker, JsonMapper.builder().build());
        aliceSession = session("s-alice");
        bobSession = session("s-bob");
        syncService.register(aliceSession, ALICE);
        syncService.register(bobSession, BOB);
    }

    @Test
    void 참여자가_여행에_들어가면_TRIP_JOINED를_받는다() throws Exception {
        given(tripAccessChecker.requireParticipant(TRIP_ID, BOB)).willReturn(Role.EDITOR);

        syncService.join("s-bob", TRIP_ID);

        assertThat(lastSent(bobSession)).contains("\"type\":\"TRIP_JOINED\"").contains("\"tripId\":12");
    }

    @Test
    void 참여자가_아니면_들어가지_못하고_TRIP_ACCESS_ENDED를_받는다() throws Exception {
        willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE)).given(tripAccessChecker).requireParticipant(TRIP_ID, BOB);

        syncService.join("s-bob", TRIP_ID);

        assertThat(lastSent(bobSession)).contains("\"type\":\"TRIP_ACCESS_ENDED\"");
    }

    @Test
    void 저장하면_다른_참여자만_TRIP_CHANGED를_받고_저장한_사람은_받지_않는다() throws Exception {
        joinBoth();

        syncService.publishTripChange(TRIP_ID, ChangeType.BUDGET_ITEM, List.of(45L), ALICE);

        assertThat(lastSent(bobSession))
                .contains("\"type\":\"TRIP_CHANGED\"")
                .contains("\"changeType\":\"BUDGET_ITEM\"")
                .contains("\"id\":45")
                .contains("\"savedBy\":1")
                .doesNotContain("\"version\""); // 버전이 없는 항목은 version 칸이 빠진다
        assertThat(sentCount(aliceSession)).isEqualTo(1); // TRIP_JOINED 1개뿐
    }

    @Test
    void 방문_항목은_바뀐_버전도_같이_보낸다() throws Exception {
        joinBoth();

        syncService.publishVersionedChange(TRIP_ID, ChangeType.VISIT, List.of(new ChangedTarget(301L, 4)), ALICE);

        assertThat(lastSent(bobSession)).contains("\"id\":301").contains("\"version\":4");
    }

    @Test
    void 보내기_직전에_참여가_끝났으면_바뀐_내용_대신_접근_종료를_보낸다() throws Exception {
        joinBoth();
        willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE)).given(tripAccessChecker).requireParticipant(TRIP_ID, BOB);

        syncService.publishTripChange(TRIP_ID, ChangeType.TRIP_INFO, List.of(TRIP_ID), ALICE);

        assertThat(lastSent(bobSession)).contains("\"type\":\"TRIP_ACCESS_ENDED\"");
    }

    @Test
    void 여행을_나간_화면에는_보내지_않는다() throws Exception {
        joinBoth();
        syncService.leave("s-bob", TRIP_ID);

        syncService.publishTripChange(TRIP_ID, ChangeType.TRIP_INFO, List.of(TRIP_ID), ALICE);

        assertThat(sentCount(bobSession)).isEqualTo(1); // TRIP_JOINED 1개뿐
    }

    @Test
    void 알림_배지_개수는_여행_화면이_아니어도_그_회원에게_간다() throws Exception {
        syncService.sendUnreadCount(BOB, 3);

        assertThat(lastSent(bobSession)).contains("\"type\":\"UNREAD_COUNT\"").contains("\"unreadCount\":3");
        then(aliceSession).should(never()).sendMessage(any());
    }

    @Test
    void 참여가_끝나면_그_회원_화면에_접근_종료를_보낸다() throws Exception {
        joinBoth();

        syncService.disconnectFromTrip(TRIP_ID, BOB);

        assertThat(lastSent(bobSession)).contains("\"type\":\"TRIP_ACCESS_ENDED\"");
        // 이제 여행에서 빠져서 다음 변경은 받지 않는다
        syncService.publishTripChange(TRIP_ID, ChangeType.TRIP_INFO, List.of(TRIP_ID), ALICE);
        assertThat(sentCount(bobSession)).isEqualTo(2); // TRIP_JOINED + TRIP_ACCESS_ENDED
    }

    @Test
    void 여행이_휴지통으로_가면_지운_사람을_뺀_화면에_접근_종료를_보낸다() throws Exception {
        joinBoth();

        syncService.endTripAccess(TRIP_ID, ALICE);

        assertThat(lastSent(bobSession)).contains("\"type\":\"TRIP_ACCESS_ENDED\"").contains("\"tripId\":12");
        assertThat(sentCount(aliceSession)).isEqualTo(1); // 지운 사람은 TRIP_JOINED 1개뿐
        // 이제 여행에서 빠져서 다음 변경은 받지 않는다
        syncService.publishTripChange(TRIP_ID, ChangeType.TRIP_INFO, List.of(TRIP_ID), ALICE);
        assertThat(sentCount(bobSession)).isEqualTo(2); // TRIP_JOINED + TRIP_ACCESS_ENDED
    }

    @Test
    void 비밀번호를_바꾼_회원의_연결은_모두_바로_닫고_목록에서_뺀다() throws Exception {
        WebSocketSession bobOtherTab = session("s-bob-2");
        syncService.register(bobOtherTab, BOB);

        syncService.disconnectMember(BOB);

        then(bobSession).should().close(CloseStatus.POLICY_VIOLATION);
        then(bobOtherTab).should().close(CloseStatus.POLICY_VIOLATION);
        then(aliceSession).should(never()).close(any());
        // 목록에서 빠져서 알림 배지도 더 보내지 않는다
        syncService.sendUnreadCount(BOB, 3);
        then(bobSession).should(never()).sendMessage(any());
    }

    @Test
    void 구간_경로_조회가_끝나면_저장한_사람_없이_모두에게_보낸다() throws Exception {
        joinBoth();

        syncService.publishTripChange(TRIP_ID, ChangeType.ROUTE_SEGMENT, List.of(301L), null);

        // 일정을 저장한 사람도 경로 결과를 받아야 해서 둘 다 받는다
        assertThat(lastSent(aliceSession)).contains("\"changeType\":\"ROUTE_SEGMENT\"").contains("\"id\":301")
                .doesNotContain("\"savedBy\"");
        assertThat(lastSent(bobSession)).contains("\"changeType\":\"ROUTE_SEGMENT\"");
    }

    // ===== 도우미 =====

    private void joinBoth() {
        lenient().when(tripAccessChecker.requireParticipant(TRIP_ID, ALICE)).thenReturn(Role.OWNER);
        lenient().when(tripAccessChecker.requireParticipant(TRIP_ID, BOB)).thenReturn(Role.EDITOR);
        syncService.join("s-alice", TRIP_ID);
        syncService.join("s-bob", TRIP_ID);
    }

    private WebSocketSession session(String id) {
        WebSocketSession session = mock(WebSocketSession.class);
        lenient().when(session.getId()).thenReturn(id);
        lenient().when(session.isOpen()).thenReturn(true);
        return session;
    }

    // 그 세션으로 마지막에 보낸 메시지 글자
    private String lastSent(WebSocketSession session) throws Exception {
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        then(session).should(org.mockito.Mockito.atLeastOnce()).sendMessage(captor.capture());
        return captor.getValue().getPayload();
    }

    private int sentCount(WebSocketSession session) throws Exception {
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        then(session).should(org.mockito.Mockito.atLeast(0)).sendMessage(captor.capture());
        return captor.getAllValues().size();
    }
}
