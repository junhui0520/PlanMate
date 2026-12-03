package com.planmate.notification.service;

import com.planmate.common.security.TripStatusReader;
import com.planmate.common.security.TripStatusReader.TripStatus;
import com.planmate.notification.dto.NotificationReadResponse;
import com.planmate.notification.dto.NotificationResponse;
import com.planmate.notification.entity.Notification.TargetType;
import com.planmate.notification.entity.Notification.Type;
import com.planmate.notification.service.NotificationService.NotificationItem;
import com.planmate.notification.service.NotificationService.ReadTarget;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.participant.service.ParticipantService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

/** SUP-03-01·03 알림 문구(2-1 일반 문구)·눌렀을 때 이동 판정 확인 */
@ExtendWith(MockitoExtension.class)
class NotificationMessageMakerTest {

    private static final Long MEMBER_ID = 7L;
    private static final Long TRIP_ID = 12L;
    private static final String NOT_ACCESSIBLE = "이미 삭제되었거나 볼 수 없는 내용이에요.";

    @Mock
    private ParticipantService participantService;
    @Mock
    private TripStatusReader tripStatusReader;

    @InjectMocks
    private NotificationMessageMaker messageMaker;

    @Test
    void 종류별_일반_문구로_응답을_만든다() {
        LocalDateTime t = LocalDateTime.of(2026, 12, 2, 9, 0);
        List<NotificationItem> items = List.of(
                new NotificationItem(3L, Type.SCHEDULE_CHANGED, TargetType.VISIT, 301L, TRIP_ID, false, t, 3),
                new NotificationItem(2L, Type.TRIP_DELETED, TargetType.TRIP, TRIP_ID, TRIP_ID, true, t.minusHours(1), 1),
                new NotificationItem(1L, Type.POST_COMMENT, TargetType.COMMENT, 55L, null, false, t.minusDays(1), 1));

        List<NotificationResponse> responses = messageMaker.toResponses(MEMBER_ID, items);

        assertThat(responses).containsExactly(
                new NotificationResponse(3L, "SCHEDULE_CHANGED", "참여하던 여행의 일정이 바뀌었어요.", false, t),
                new NotificationResponse(2L, "TRIP_DELETED", "참여하던 여행이 삭제됐어요.", true, t.minusHours(1)),
                new NotificationResponse(1L, "POST_COMMENT", "내 게시물에 새 댓글이 달렸어요.", false, t.minusDays(1)));
    }

    @Test
    void 일정_변경은_참여_중이고_활성_여행이면_여행_화면으로_간다() {
        given(participantService.findRole(TRIP_ID, MEMBER_ID)).willReturn(Optional.of(Role.VIEWER));
        given(tripStatusReader.findStatus(TRIP_ID)).willReturn(Optional.of(TripStatus.ACTIVE));

        NotificationReadResponse response = messageMaker.resolve(MEMBER_ID, scheduleChanged(TRIP_ID));

        assertThat(response).isEqualTo(new NotificationReadResponse("TRIP", TRIP_ID, null));
    }

    @Test
    void 일정_변경인데_참여가_끝났으면_이동하지_않고_안내한다() {
        given(participantService.findRole(TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());

        NotificationReadResponse response = messageMaker.resolve(MEMBER_ID, scheduleChanged(TRIP_ID));

        assertThat(response).isEqualTo(new NotificationReadResponse(null, null, NOT_ACCESSIBLE));
        then(tripStatusReader).shouldHaveNoInteractions();
    }

    @Test
    void 일정_변경인데_여행이_휴지통이거나_없으면_이동하지_않고_안내한다() {
        given(participantService.findRole(TRIP_ID, MEMBER_ID)).willReturn(Optional.of(Role.OWNER));
        given(tripStatusReader.findStatus(TRIP_ID))
                .willReturn(Optional.of(TripStatus.TRASHED))
                .willReturn(Optional.empty());

        NotificationReadResponse trashed = messageMaker.resolve(MEMBER_ID, scheduleChanged(TRIP_ID));
        NotificationReadResponse missing = messageMaker.resolve(MEMBER_ID, scheduleChanged(TRIP_ID));

        assertThat(trashed).isEqualTo(new NotificationReadResponse(null, null, NOT_ACCESSIBLE));
        assertThat(missing).isEqualTo(new NotificationReadResponse(null, null, NOT_ACCESSIBLE));
    }

    @Test
    void 여행_ID가_없는_일정_변경은_이동하지_않고_안내한다() {
        NotificationReadResponse response = messageMaker.resolve(MEMBER_ID, scheduleChanged(null));

        assertThat(response).isEqualTo(new NotificationReadResponse(null, null, NOT_ACCESSIBLE));
        then(participantService).shouldHaveNoInteractions();
    }

    @Test
    void 여행_삭제와_새_댓글은_읽음만_하고_이동_안내가_없다() {
        NotificationReadResponse tripDeleted = messageMaker.resolve(MEMBER_ID,
                new ReadTarget(Type.TRIP_DELETED, TargetType.TRIP, TRIP_ID, TRIP_ID));
        NotificationReadResponse postComment = messageMaker.resolve(MEMBER_ID,
                new ReadTarget(Type.POST_COMMENT, TargetType.COMMENT, 55L, null));

        assertThat(tripDeleted).isEqualTo(new NotificationReadResponse(null, null, null));
        assertThat(postComment).isEqualTo(new NotificationReadResponse(null, null, null));
        then(participantService).shouldHaveNoInteractions();
        then(tripStatusReader).shouldHaveNoInteractions();
    }

    private static ReadTarget scheduleChanged(Long tripId) {
        return new ReadTarget(Type.SCHEDULE_CHANGED, TargetType.VISIT, 301L, tripId);
    }
}
