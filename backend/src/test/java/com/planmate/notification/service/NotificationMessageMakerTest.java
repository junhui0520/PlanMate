package com.planmate.notification.service;

import com.planmate.admin.entity.ReportAction;
import com.planmate.admin.repository.ReportActionRepository;
import com.planmate.common.security.TripStatusReader;
import com.planmate.common.security.TripStatusReader.TripStatus;
import com.planmate.community.dto.CommentNotice;
import com.planmate.community.dto.PostAdminPreviewResponse;
import com.planmate.community.service.PostCommentService;
import com.planmate.community.service.PublicPostQueryService;
import com.planmate.cs.service.InquiryService;
import com.planmate.notification.dto.NotificationReadResponse;
import com.planmate.notification.dto.NotificationResponse;
import com.planmate.notification.entity.Notification.TargetType;
import com.planmate.notification.entity.Notification.Type;
import com.planmate.notification.service.NotificationService.NotificationItem;
import com.planmate.notification.service.NotificationService.ReadTarget;
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.participant.service.ParticipantService;
import com.planmate.trip.service.TripService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.times;

/** SUP-03-01·03 알림 문구(여행 제목·댓글 미리보기)·눌렀을 때 이동 판정 확인 */
@ExtendWith(MockitoExtension.class)
class NotificationMessageMakerTest {

    private static final Long MEMBER_ID = 7L;
    private static final Long TRIP_ID = 14L;
    private static final Long OTHER_TRIP_ID = 15L;
    private static final Long COMMENT_ID = 55L;
    private static final Long POST_ID = 9L;
    private static final Long INQUIRY_ID = 77L;
    private static final LocalDateTime T = LocalDateTime.of(2026, 12, 3, 9, 0);
    private static final String NOT_ACCESSIBLE = "이미 삭제되었거나 볼 수 없는 내용이에요.";

    @Mock
    private ParticipantService participantService;
    @Mock
    private TripStatusReader tripStatusReader;
    @Mock
    private TripService tripService;
    @Mock
    private PostCommentService postCommentService;
    @Mock
    private InquiryService inquiryService;
    @Mock
    private ReportActionRepository reportActionRepository;
    @Mock
    private PublicPostQueryService publicPostQueryService;

    @InjectMocks
    private NotificationMessageMaker messageMaker;

    // ===== 목록 문구: 일정 변경 (COL-06-01) =====

    @Test
    void 일정_변경은_참여_중이고_활성_여행이면_제목_문구이고_한_곳이면_괄호가_없다() {
        givenOpenable(TRIP_ID);
        given(tripService.findTitles(Set.of(TRIP_ID))).willReturn(Map.of(TRIP_ID, "알림 시험"));

        assertThat(messages(scheduleChanged(1L, TRIP_ID, 1))).containsExactly("'알림 시험' 일정이 바뀌었어요.");
    }

    @Test
    void 일정_변경이_세_곳이면_뒤에_곳_수를_붙인다() {
        givenOpenable(TRIP_ID);
        given(tripService.findTitles(Set.of(TRIP_ID))).willReturn(Map.of(TRIP_ID, "알림 시험"));

        assertThat(messages(scheduleChanged(1L, TRIP_ID, 3))).containsExactly("'알림 시험' 일정이 바뀌었어요. (3곳)");
    }

    @Test
    void 일정_변경인데_참여가_끝났으면_제목을_읽지_않고_일반_문구() {
        given(participantService.findRole(TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());

        assertThat(messages(scheduleChanged(1L, TRIP_ID, 3))).containsExactly("참여하던 여행의 일정이 바뀌었어요.");
        then(tripService).shouldHaveNoInteractions();
    }

    @Test
    void 일정_변경인데_여행이_휴지통이면_일반_문구() {
        given(participantService.findRole(TRIP_ID, MEMBER_ID)).willReturn(Optional.of(Role.EDITOR));
        given(tripStatusReader.findStatus(TRIP_ID)).willReturn(Optional.of(TripStatus.TRASHED));

        assertThat(messages(scheduleChanged(1L, TRIP_ID, 1))).containsExactly("참여하던 여행의 일정이 바뀌었어요.");
        then(tripService).shouldHaveNoInteractions();
    }

    @Test
    void 일정_변경인데_제목이_없으면_일반_문구() {
        givenOpenable(TRIP_ID);
        given(tripService.findTitles(Set.of(TRIP_ID))).willReturn(Map.of());

        assertThat(messages(scheduleChanged(1L, TRIP_ID, 2))).containsExactly("참여하던 여행의 일정이 바뀌었어요.");
    }

    // ===== 목록 문구: 여행 삭제 (TRP-05-01) =====

    @Test
    void 여행_삭제는_제목이_있으면_TRP_05_01_문구이고_참여_여부는_보지_않는다() {
        given(tripService.findTitles(Set.of(TRIP_ID))).willReturn(Map.of(TRIP_ID, "알림 시험"));

        assertThat(messages(tripDeleted(2L, TRIP_ID)))
                .containsExactly("'알림 시험' 여행이 삭제됐어요. 소유자가 복원해도 다시 초대받아야 참여할 수 있어요.");
        then(participantService).shouldHaveNoInteractions();
        then(tripStatusReader).shouldHaveNoInteractions();
    }

    @Test
    void 여행_삭제인데_제목이_없으면_일반_문구() {
        given(tripService.findTitles(Set.of(TRIP_ID))).willReturn(Map.of());

        assertThat(messages(tripDeleted(2L, TRIP_ID))).containsExactly("참여하던 여행이 삭제됐어요.");
    }

    // ===== 목록 문구: 새 댓글 (PUB-08-05) =====

    @Test
    void 새_댓글은_제목과_미리보기를_붙이고_잘렸을_때만_말줄임표() {
        given(postCommentService.findCommentNotices(Set.of(COMMENT_ID, 56L))).willReturn(Map.of(
                COMMENT_ID, new CommentNotice(POST_ID, "부산 2박 3일", "좋은 코스네요", false),
                56L, new CommentNotice(POST_ID, "부산 2박 3일", "가".repeat(30), true)));

        assertThat(messages(postComment(3L, COMMENT_ID), postComment(4L, 56L))).containsExactly(
                "'부산 2박 3일'에 새 댓글: 좋은 코스네요",
                "'부산 2박 3일'에 새 댓글: " + "가".repeat(30) + "...");
    }

    @Test
    void 새_댓글이_지워졌거나_게시물을_볼_수_없으면_일반_문구() {
        given(postCommentService.findCommentNotices(Set.of(COMMENT_ID, 56L))).willReturn(Map.of(
                56L, new CommentNotice(POST_ID, null, null, false))); // 55는 지워진 댓글(키 없음)

        assertThat(messages(postComment(3L, COMMENT_ID), postComment(4L, 56L)))
                .containsExactly("내 게시물에 새 댓글이 달렸어요.", "내 게시물에 새 댓글이 달렸어요.");
    }

    @Test
    void 새_댓글_미리보기를_보여_줄_수_없으면_제목만_마침표_없이() {
        given(postCommentService.findCommentNotices(Set.of(COMMENT_ID))).willReturn(Map.of(
                COMMENT_ID, new CommentNotice(POST_ID, "부산 2박 3일", null, false)));

        assertThat(messages(postComment(3L, COMMENT_ID))).containsExactly("'부산 2박 3일'에 새 댓글이 달렸어요");
    }

    // ===== 목록 조회 횟수 =====

    @Test
    void 제목과_댓글_정보는_목록당_한_번씩만_읽고_같은_여행은_참여_확인도_한_번() {
        givenOpenable(TRIP_ID);
        given(participantService.findRole(OTHER_TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());
        given(tripService.findTitles(Set.of(TRIP_ID, OTHER_TRIP_ID)))
                .willReturn(Map.of(TRIP_ID, "알림 시험", OTHER_TRIP_ID, "끝난 여행"));
        given(postCommentService.findCommentNotices(Set.of(COMMENT_ID))).willReturn(Map.of(
                COMMENT_ID, new CommentNotice(POST_ID, "부산 2박 3일", "좋아요", false)));

        List<String> messages = messages(
                scheduleChanged(1L, TRIP_ID, 3),
                scheduleChanged(2L, TRIP_ID, 1),       // 읽음 묶음 (같은 여행)
                scheduleChanged(3L, OTHER_TRIP_ID, 1), // 참여 끝남 → 제목 대상 아님
                tripDeleted(4L, OTHER_TRIP_ID),        // 여행 삭제는 참여와 상관없이 제목 대상
                postComment(5L, COMMENT_ID));

        assertThat(messages).containsExactly(
                "'알림 시험' 일정이 바뀌었어요. (3곳)",
                "'알림 시험' 일정이 바뀌었어요.",
                "참여하던 여행의 일정이 바뀌었어요.",
                "'끝난 여행' 여행이 삭제됐어요. 소유자가 복원해도 다시 초대받아야 참여할 수 있어요.",
                "'부산 2박 3일'에 새 댓글: 좋아요");
        then(tripService).should(times(1)).findTitles(any());
        then(postCommentService).should(times(1)).findCommentNotices(any());
        then(participantService).should(times(1)).findRole(TRIP_ID, MEMBER_ID);
        then(tripStatusReader).should(times(1)).findStatus(TRIP_ID);
    }

    @Test
    void 해당_줄이_없으면_다른_파트_함수를_부르지_않는다() {
        assertThat(messages()).isEmpty();
        assertThat(messages(scheduleChanged(1L, null, 1))).containsExactly("참여하던 여행의 일정이 바뀌었어요.");

        then(tripService).shouldHaveNoInteractions();
        then(postCommentService).shouldHaveNoInteractions();
        then(participantService).shouldHaveNoInteractions();
    }

    @Test
    void 응답에는_대표_ID_종류_읽음_시각이_그대로_들어간다() {
        given(tripService.findTitles(Set.of(TRIP_ID))).willReturn(Map.of());

        List<NotificationResponse> responses = messageMaker.toResponses(MEMBER_ID,
                List.of(new NotificationItem(2L, Type.TRIP_DELETED, TargetType.TRIP, TRIP_ID, TRIP_ID, true, T, 1)));

        assertThat(responses).containsExactly(
                new NotificationResponse(2L, "TRIP_DELETED", "참여하던 여행이 삭제됐어요.", true, T));
    }

    // ===== 누른 뒤 이동: 일정 변경·여행 삭제 =====

    @Test
    void 일정_변경은_참여_중이고_활성_여행이면_여행_화면으로_간다() {
        givenOpenable(TRIP_ID);

        assertThat(messageMaker.resolve(MEMBER_ID, readTarget(Type.SCHEDULE_CHANGED, TargetType.VISIT, 301L, TRIP_ID)))
                .isEqualTo(new NotificationReadResponse("TRIP", TRIP_ID, null));
    }

    @Test
    void 일정_변경인데_참여가_끝났거나_휴지통이거나_없는_여행이면_안내한다() {
        given(participantService.findRole(TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());
        given(participantService.findRole(OTHER_TRIP_ID, MEMBER_ID)).willReturn(Optional.of(Role.OWNER));
        given(tripStatusReader.findStatus(OTHER_TRIP_ID))
                .willReturn(Optional.of(TripStatus.TRASHED))
                .willReturn(Optional.empty());
        NotificationReadResponse expected = new NotificationReadResponse(null, null, NOT_ACCESSIBLE);

        assertThat(messageMaker.resolve(MEMBER_ID, readTarget(Type.SCHEDULE_CHANGED, TargetType.VISIT, 301L, TRIP_ID)))
                .isEqualTo(expected);
        assertThat(messageMaker.resolve(MEMBER_ID, readTarget(Type.SCHEDULE_CHANGED, TargetType.VISIT, 301L, OTHER_TRIP_ID)))
                .isEqualTo(expected);
        assertThat(messageMaker.resolve(MEMBER_ID, readTarget(Type.SCHEDULE_CHANGED, TargetType.VISIT, 301L, OTHER_TRIP_ID)))
                .isEqualTo(expected);
        assertThat(messageMaker.resolve(MEMBER_ID, readTarget(Type.SCHEDULE_CHANGED, TargetType.VISIT, 301L, null)))
                .isEqualTo(expected);
    }

    @Test
    void 여행_삭제를_누르면_이동_없이_소유자가_삭제한_여행이라고_안내한다() {
        assertThat(messageMaker.resolve(MEMBER_ID, readTarget(Type.TRIP_DELETED, TargetType.TRIP, TRIP_ID, TRIP_ID)))
                .isEqualTo(new NotificationReadResponse(null, null, "소유자가 삭제한 여행이에요."));
        then(participantService).shouldHaveNoInteractions();
        then(tripService).shouldHaveNoInteractions();
    }

    // ===== 누른 뒤 이동: 새 댓글 (PUB-08-05) =====

    @Test
    void 새_댓글이_지워졌으면_삭제된_글이라고_안내한다() {
        given(postCommentService.findCommentNotices(List.of(COMMENT_ID))).willReturn(Map.of());

        assertThat(messageMaker.resolve(MEMBER_ID, commentTarget(COMMENT_ID)))
                .isEqualTo(new NotificationReadResponse(null, null, "삭제된 글이에요"));
    }

    @Test
    void 새_댓글의_게시물을_지금_볼_수_없으면_볼_수_없는_내용이라고_안내한다() {
        given(postCommentService.findCommentNotices(List.of(COMMENT_ID)))
                .willReturn(Map.of(COMMENT_ID, new CommentNotice(POST_ID, null, null, false)));

        assertThat(messageMaker.resolve(MEMBER_ID, commentTarget(COMMENT_ID)))
                .isEqualTo(new NotificationReadResponse(null, null, NOT_ACCESSIBLE));
    }

    @Test
    void 새_댓글은_미리보기가_없어도_게시물로_간다() {
        given(postCommentService.findCommentNotices(List.of(COMMENT_ID)))
                .willReturn(Map.of(COMMENT_ID, new CommentNotice(POST_ID, "부산 2박 3일", "좋아요", false)));
        given(postCommentService.findCommentNotices(List.of(56L)))
                .willReturn(Map.of(56L, new CommentNotice(POST_ID, "부산 2박 3일", null, false))); // 탈퇴 처리 중 작성자

        assertThat(messageMaker.resolve(MEMBER_ID, commentTarget(COMMENT_ID)))
                .isEqualTo(new NotificationReadResponse("POST", POST_ID, null));
        assertThat(messageMaker.resolve(MEMBER_ID, commentTarget(56L)))
                .isEqualTo(new NotificationReadResponse("POST", POST_ID, null));
    }

    @Test
    void 새_댓글_ID가_없으면_다른_파트를_부르지_않고_삭제된_글이라고_안내한다() {
        assertThat(messageMaker.resolve(MEMBER_ID, commentTarget(null)))
                .isEqualTo(new NotificationReadResponse(null, null, "삭제된 글이에요"));
        then(postCommentService).shouldHaveNoInteractions();
    }

    // ===== 참여 (COL-02-02) =====

    @Test
    void 참여는_참여_중이고_활성_여행이면_제목_문구() {
        givenOpenable(TRIP_ID);
        given(tripService.findTitles(Set.of(TRIP_ID))).willReturn(Map.of(TRIP_ID, "알림 시험"));

        assertThat(messages(tripJoined(4L, TRIP_ID))).containsExactly("'알림 시험'에 새 참여자가 들어왔어요.");
    }

    @Test
    void 참여인데_참여가_끝났거나_휴지통이거나_제목이_없으면_일반_문구() {
        given(participantService.findRole(TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());
        assertThat(messages(tripJoined(4L, TRIP_ID))).containsExactly("참여하던 여행에 새 참여자가 들어왔어요.");
        then(tripService).shouldHaveNoInteractions();

        given(participantService.findRole(OTHER_TRIP_ID, MEMBER_ID)).willReturn(Optional.of(Role.OWNER));
        given(tripStatusReader.findStatus(OTHER_TRIP_ID)).willReturn(Optional.of(TripStatus.ACTIVE));
        given(tripService.findTitles(Set.of(OTHER_TRIP_ID))).willReturn(Map.of());
        assertThat(messages(tripJoined(5L, OTHER_TRIP_ID))).containsExactly("참여하던 여행에 새 참여자가 들어왔어요.");
    }

    @Test
    void 참여를_누르면_참여_중이고_활성이면_여행_화면_아니면_안내() {
        givenOpenable(TRIP_ID);
        given(participantService.findRole(OTHER_TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());

        assertThat(messageMaker.resolve(MEMBER_ID, readTarget(Type.TRIP_JOINED, TargetType.TRIP, TRIP_ID, TRIP_ID)))
                .isEqualTo(new NotificationReadResponse("TRIP", TRIP_ID, null));
        assertThat(messageMaker.resolve(MEMBER_ID,
                readTarget(Type.TRIP_JOINED, TargetType.TRIP, OTHER_TRIP_ID, OTHER_TRIP_ID)))
                .isEqualTo(new NotificationReadResponse(null, null, NOT_ACCESSIBLE));
    }

    // ===== 역할 변경 (COL-03-02) · 내보내기 (COL-04-02) =====

    @Test
    void 역할_변경과_내보내기는_고정_문구이고_다른_파트를_부르지_않는다() {
        assertThat(messages(
                new NotificationItem(6L, Type.ROLE_CHANGED, TargetType.TRIP, TRIP_ID, TRIP_ID, false, T, 1),
                new NotificationItem(7L, Type.TRIP_KICKED, TargetType.TRIP, TRIP_ID, TRIP_ID, false, T, 1)))
                .containsExactly("여행의 참여 권한이 변경됐어요.", "참여하던 여행에서 내보내졌어요.");
        then(participantService).shouldHaveNoInteractions();
        then(tripService).shouldHaveNoInteractions();
    }

    @Test
    void 역할_변경을_누르면_참여_중이고_활성이면_여행_화면_내보내기는_항상_안내() {
        givenOpenable(TRIP_ID);
        given(participantService.findRole(OTHER_TRIP_ID, MEMBER_ID)).willReturn(Optional.empty());

        assertThat(messageMaker.resolve(MEMBER_ID, readTarget(Type.ROLE_CHANGED, TargetType.TRIP, TRIP_ID, TRIP_ID)))
                .isEqualTo(new NotificationReadResponse("TRIP", TRIP_ID, null));
        assertThat(messageMaker.resolve(MEMBER_ID,
                readTarget(Type.ROLE_CHANGED, TargetType.TRIP, OTHER_TRIP_ID, OTHER_TRIP_ID)))
                .isEqualTo(new NotificationReadResponse(null, null, NOT_ACCESSIBLE));
        // 내보내진 뒤 다시 참여했더라도 내보내기 알림은 여행으로 보내지 않는다
        assertThat(messageMaker.resolve(MEMBER_ID, readTarget(Type.TRIP_KICKED, TargetType.TRIP, TRIP_ID, TRIP_ID)))
                .isEqualTo(new NotificationReadResponse(null, null, NOT_ACCESSIBLE));
    }

    // ===== 문의 답변 (ADM-06-02) =====

    @Test
    void 문의_답변_목록_문구는_고정이고_문의를_읽지_않는다() {
        assertThat(messages(inquiryAnswered(3L, INQUIRY_ID))).containsExactly("1:1 문의에 답변이 등록됐어요.");

        then(inquiryService).shouldHaveNoInteractions();
        then(tripService).shouldHaveNoInteractions();
        then(postCommentService).shouldHaveNoInteractions();
    }

    @Test
    void 문의_답변은_본인_문의면_내_문의_상세로_간다() {
        given(inquiryService.findRequesterId(INQUIRY_ID)).willReturn(Optional.of(MEMBER_ID));

        assertThat(messageMaker.resolve(MEMBER_ID, inquiryTarget(INQUIRY_ID)))
                .isEqualTo(new NotificationReadResponse("INQUIRY", INQUIRY_ID, null));
    }

    @Test
    void 문의_답변인데_남의_문의거나_없거나_탈퇴로_비었으면_안내한다() {
        given(inquiryService.findRequesterId(INQUIRY_ID)).willReturn(Optional.of(99L)); // 남의 문의
        given(inquiryService.findRequesterId(78L)).willReturn(Optional.empty()); // 삭제됐거나 문의한 회원이 비었음
        NotificationReadResponse expected = new NotificationReadResponse(null, null, NOT_ACCESSIBLE);

        assertThat(messageMaker.resolve(MEMBER_ID, inquiryTarget(INQUIRY_ID))).isEqualTo(expected);
        assertThat(messageMaker.resolve(MEMBER_ID, inquiryTarget(78L))).isEqualTo(expected);
    }

    @Test
    void 문의_ID가_없으면_다른_파트를_부르지_않고_안내한다() {
        assertThat(messageMaker.resolve(MEMBER_ID, inquiryTarget(null)))
                .isEqualTo(new NotificationReadResponse(null, null, NOT_ACCESSIBLE));
        then(inquiryService).shouldHaveNoInteractions();
    }

    // ===== 이용 제한·해제 (ADM-01-02·03) =====

    @Test
    void 이용_제한과_해제는_고정_문구이고_다른_파트를_부르지_않는다() {
        assertThat(messages(
                new NotificationItem(8L, Type.COMMUNITY_RESTRICTED, TargetType.RESTRICTION, 31L, null, false, T, 1),
                new NotificationItem(9L, Type.RESTRICTION_REVOKED, TargetType.RESTRICTION, 31L, null, false, T, 1)))
                .containsExactly("커뮤니티 이용이 제한됐어요. 커뮤니티에서 사유와 기간을 확인해 주세요.",
                        "커뮤니티 이용 제한이 해제됐어요.");
        then(participantService).shouldHaveNoInteractions();
        then(tripService).shouldHaveNoInteractions();
        then(postCommentService).shouldHaveNoInteractions();
        then(inquiryService).shouldHaveNoInteractions();
    }

    @Test
    void 이용_제한과_해제를_누르면_커뮤니티로_간다() {
        NotificationReadResponse community = new NotificationReadResponse("COMMUNITY", null, null);

        assertThat(messageMaker.resolve(MEMBER_ID,
                readTarget(Type.COMMUNITY_RESTRICTED, TargetType.RESTRICTION, 31L, null))).isEqualTo(community);
        assertThat(messageMaker.resolve(MEMBER_ID,
                readTarget(Type.RESTRICTION_REVOKED, TargetType.RESTRICTION, 31L, null))).isEqualTo(community);
    }

    // ===== 신고 처리 (ADM-02-03·04) =====

    @Test
    void 신고_결과_문구는_그_신고의_처리_결과로_고르고_한_번에_읽는다() {
        given(reportActionRepository.findByReportIdIn(any())).willReturn(List.of(
                reportAction(1L, 41L, ReportAction.Decision.HIDE),
                reportAction(2L, 42L, ReportAction.Decision.DELETE),
                reportAction(3L, 43L, ReportAction.Decision.DISMISS),
                reportAction(4L, 44L, ReportAction.Decision.GONE),
                reportAction(5L, 45L, ReportAction.Decision.GONE),
                reportAction(6L, 45L, ReportAction.Decision.DISMISS))); // 같은 신고에 여러 행이면 나중 행

        assertThat(messages(reportResult(11L, 41L), reportResult(12L, 42L), reportResult(13L, 43L),
                reportResult(14L, 44L), reportResult(15L, 45L), reportResult(16L, 46L))).containsExactly(
                "신고하신 내용을 검토해 조치했어요.",
                "신고하신 내용을 검토해 조치했어요.",
                "신고하신 내용을 검토했어요. 운영 정책 위반은 확인되지 않았어요.",
                "신고하신 내용은 이미 삭제되어 처리를 마쳤어요.",
                "신고하신 내용을 검토했어요. 운영 정책 위반은 확인되지 않았어요.",
                "신고하신 내용의 처리를 마쳤어요."); // 처리 기록 없음
        then(reportActionRepository).should(org.mockito.Mockito.times(1)).findByReportIdIn(any());
    }

    @Test
    void 관리자_비공개_해제_댓글_삭제는_고정_문구이고_신고가_없으면_처리_결과를_읽지_않는다() {
        assertThat(messages(
                new NotificationItem(21L, Type.POST_ADMIN_HIDDEN, TargetType.POST, POST_ID, null, false, T, 1),
                new NotificationItem(22L, Type.POST_ADMIN_UNHIDDEN, TargetType.POST, POST_ID, null, false, T, 1),
                new NotificationItem(23L, Type.COMMENT_ADMIN_DELETED, TargetType.COMMENT, COMMENT_ID, null, false, T, 1)))
                .containsExactly("관리자에 의해 비공개 처리되었습니다.", "게시물의 관리자 비공개가 해제됐어요.",
                        "작성한 댓글이 관리자에 의해 삭제됐어요.");
        then(reportActionRepository).shouldHaveNoInteractions();
        then(postCommentService).shouldHaveNoInteractions(); // 관리자 삭제 댓글은 새 댓글 미리보기를 읽지 않는다
        then(publicPostQueryService).shouldHaveNoInteractions();
    }

    @Test
    void 신고_결과_비공개_댓글_삭제를_누르면_이동_없음() {
        NotificationReadResponse none = new NotificationReadResponse(null, null, null);
        assertThat(messageMaker.resolve(MEMBER_ID, new ReadTarget(Type.REPORT_RESULT, TargetType.REPORT, 41L, null)))
                .isEqualTo(none);
        assertThat(messageMaker.resolve(MEMBER_ID, new ReadTarget(Type.POST_ADMIN_HIDDEN, TargetType.POST, POST_ID, null)))
                .isEqualTo(none);
        assertThat(messageMaker.resolve(MEMBER_ID,
                new ReadTarget(Type.COMMENT_ADMIN_DELETED, TargetType.COMMENT, COMMENT_ID, null))).isEqualTo(none);
        then(publicPostQueryService).shouldHaveNoInteractions();
    }

    @Test
    void 해제_알림은_지금_공개이고_관리자_비공개가_아니면_게시물로_아니면_이동_없음() {
        ReadTarget target = new ReadTarget(Type.POST_ADMIN_UNHIDDEN, TargetType.POST, POST_ID, null);
        given(publicPostQueryService.previewForAdmin(POST_ID)).willReturn(Optional.of(postPreview(true, false)));
        assertThat(messageMaker.resolve(MEMBER_ID, target)).isEqualTo(new NotificationReadResponse("POST", POST_ID, null));

        NotificationReadResponse none = new NotificationReadResponse(null, null, null);
        given(publicPostQueryService.previewForAdmin(POST_ID)).willReturn(Optional.of(postPreview(false, false))); // 소유자 비공개 유지
        assertThat(messageMaker.resolve(MEMBER_ID, target)).isEqualTo(none);
        given(publicPostQueryService.previewForAdmin(POST_ID)).willReturn(Optional.of(postPreview(true, true))); // 다시 관리자 비공개
        assertThat(messageMaker.resolve(MEMBER_ID, target)).isEqualTo(none);
        given(publicPostQueryService.previewForAdmin(POST_ID)).willReturn(Optional.empty()); // 지워짐
        assertThat(messageMaker.resolve(MEMBER_ID, target)).isEqualTo(none);
    }

    // ===== 도우미 =====

    private static NotificationItem reportResult(Long id, Long reportId) {
        return new NotificationItem(id, Type.REPORT_RESULT, TargetType.REPORT, reportId, null, false, T, 1);
    }

    private static ReportAction reportAction(Long actionId, Long reportId, ReportAction.Decision decision) {
        ReportAction action = ReportAction.ofReport(reportId, ReportAction.TargetType.POST, POST_ID, null, decision,
                "사유", 1L, T);
        org.springframework.test.util.ReflectionTestUtils.setField(action, "actionId", actionId);
        return action;
    }

    private static PostAdminPreviewResponse postPreview(boolean isPublic, boolean adminHidden) {
        return new PostAdminPreviewResponse(POST_ID, "제목", null, null, MEMBER_ID, "닉네임", isPublic, adminHidden, null);
    }

    private static NotificationItem tripJoined(Long id, Long tripId) {
        return new NotificationItem(id, Type.TRIP_JOINED, TargetType.TRIP, tripId, tripId, false, T, 1);
    }

    private static NotificationItem inquiryAnswered(Long id, Long inquiryId) {
        return new NotificationItem(id, Type.INQUIRY_ANSWERED, TargetType.INQUIRY, inquiryId, null, false, T, 1);
    }

    private static ReadTarget inquiryTarget(Long inquiryId) {
        return new ReadTarget(Type.INQUIRY_ANSWERED, TargetType.INQUIRY, inquiryId, null);
    }

    private void givenOpenable(Long tripId) {
        given(participantService.findRole(tripId, MEMBER_ID)).willReturn(Optional.of(Role.VIEWER));
        given(tripStatusReader.findStatus(tripId)).willReturn(Optional.of(TripStatus.ACTIVE));
    }

    private List<String> messages(NotificationItem... items) {
        return messageMaker.toResponses(MEMBER_ID, List.of(items)).stream().map(NotificationResponse::message).toList();
    }

    private static NotificationItem scheduleChanged(Long id, Long tripId, int count) {
        return new NotificationItem(id, Type.SCHEDULE_CHANGED, TargetType.VISIT, 301L, tripId, false, T, count);
    }

    private static NotificationItem tripDeleted(Long id, Long tripId) {
        return new NotificationItem(id, Type.TRIP_DELETED, TargetType.TRIP, tripId, tripId, false, T, 1);
    }

    private static NotificationItem postComment(Long id, Long commentId) {
        return new NotificationItem(id, Type.POST_COMMENT, TargetType.COMMENT, commentId, null, false, T, 1);
    }

    private static ReadTarget readTarget(Type type, TargetType targetType, Long targetId, Long tripId) {
        return new ReadTarget(type, targetType, targetId, tripId);
    }

    private static ReadTarget commentTarget(Long commentId) {
        return readTarget(Type.POST_COMMENT, TargetType.COMMENT, commentId, null);
    }
}
