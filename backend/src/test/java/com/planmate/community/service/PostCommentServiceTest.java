package com.planmate.community.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.Optional;
import java.util.stream.LongStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.BeanUtils;
import org.springframework.data.domain.Limit;
import org.springframework.test.util.ReflectionTestUtils;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.AdminAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.community.dto.AdminCommentDeletedResponse;
import com.planmate.community.dto.CommentAdminPreviewResponse;
import com.planmate.community.dto.CommentNotice;
import com.planmate.community.dto.CommentRequest;
import com.planmate.community.dto.CommentResponse;
import com.planmate.community.entity.PostComment;
import com.planmate.community.entity.PublicPost;
import com.planmate.community.repository.PostCommentRepository;
import com.planmate.community.repository.PublicPostRepository;
import com.planmate.notification.service.NotificationService;

/**
 * PUB-08-01~05 공개 댓글 서버 확인. DB·A 체커·보이는지 검사는 가짜(Mock)로 둔다.
 */
class PostCommentServiceTest {

    private static final Long ME = 1L;
    private static final Long OTHER = 2L;
    private static final Long POST = 10L;

    private PostCommentRepository comments;
    private PublicPostRepository posts;
    private AccountStatusChecker account;
    private PublicPostQueryService query;
    private PostCommentService service;
    private CommunityNicknames nicknames;
    private NotificationService notifications;
    private PublicPost post;

    @BeforeEach
    void setUp() {
        comments = mock(PostCommentRepository.class);
        posts = mock(PublicPostRepository.class);
        account = mock(AccountStatusChecker.class);
        query = mock(PublicPostQueryService.class);
        when(account.requireLoginMemberId()).thenReturn(ME);
        when(account.findLoginMemberId()).thenReturn(Optional.of(ME));
        post = BeanUtils.instantiateClass(PublicPost.class);
        ReflectionTestUtils.setField(post, "postId", POST);
        ReflectionTestUtils.setField(post, "authorId", OTHER); // 남의 게시물
        when(posts.findById(POST)).thenReturn(Optional.of(post));
        when(query.isVisible(post)).thenReturn(true);
        when(comments.save(any(PostComment.class))).thenAnswer(inv -> {
            PostComment c = inv.getArgument(0);
            ReflectionTestUtils.setField(c, "commentId", 55L);
            return c;
        });
        admin = mock(AdminAccessChecker.class);
        when(admin.requireAdmin()).thenReturn(99L);
        nicknames = mock(CommunityNicknames.class); // 가짜 A: 닉네임 없음 → "탈퇴한 회원", 탈퇴 처리 중 회원 없음(-1)
        when(nicknames.nameOf(any())).thenReturn(CommunityNicknames.WITHDRAWN);
        when(nicknames.namesOf(any())).thenReturn(Map.of());
        when(nicknames.withdrawnIdsForQuery()).thenReturn(Set.of(CommunityNicknames.NO_MEMBER));
        notifications = mock(NotificationService.class); // 가짜 A 알림 (불렸는지만 확인)
        service = new PostCommentService(comments, posts, account, query, admin, nicknames, notifications);
    }

    // 댓글 한 개 (commentId가 클수록 늦게 씀)
    private static PostComment comment(long commentId, Long authorId) {
        PostComment c = PostComment.write(POST, authorId, "댓글 " + commentId);
        ReflectionTestUtils.setField(c, "commentId", commentId);
        ReflectionTestUtils.setField(c, "createdAt", LocalDateTime.of(2026, 11, 1, 0, 0).plusMinutes(commentId));
        return c;
    }

    private static void assertError(ErrorCode expected, Executable action) {
        BusinessException e = assertThrows(BusinessException.class, action);
        assertEquals(expected, e.getErrorCode());
    }

    // ---- PUB-08-01 내용 규칙 ----

    @Test
    void 내용은_줄바꿈만_허용하고_다른_제어문자는_공백_1칸() {
        assertEquals("첫 줄\n둘째 줄 끝", PostCommentService.checkContent("  첫 줄\r\n둘째 줄\t끝 "));
    }

    @Test
    void HTML은_글자_그대로_저장한다() {
        assertEquals("<script>alert(1)</script>", PostCommentService.checkContent("<script>alert(1)</script>"));
    }

    @Test
    void 비었거나_500자를_넘으면_INVALID_INPUT_이모지도_한_글자() {
        assertError(ErrorCode.INVALID_INPUT, () -> PostCommentService.checkContent("  \n "));
        assertError(ErrorCode.INVALID_INPUT, () -> PostCommentService.checkContent(null));
        assertEquals(500, PostCommentService.checkContent("가".repeat(499) + "😀").codePointCount(0, 501));
        assertError(ErrorCode.INVALID_INPUT, () -> PostCommentService.checkContent("가".repeat(501)));
    }

    // ---- PUB-08-01 작성 ----

    @Test
    void 댓글을_쓰면_저장하고_내_댓글로_돌려준다() {
        CommentResponse r = service.write(POST, new CommentRequest(" 저도 다녀왔어요! "));

        assertEquals(55L, r.commentId());
        assertEquals("저도 다녀왔어요!", r.content());
        assertTrue(r.mine());
        assertFalse(r.edited());
        verify(comments).save(any(PostComment.class));
    }

    @Test
    void 볼_수_없는_게시물에는_댓글을_쓸_수_없다() {
        when(query.isVisible(post)).thenReturn(false);

        assertError(ErrorCode.PUBLIC_POST_NOT_VISIBLE, () -> service.write(POST, new CommentRequest("댓글")));
        verify(comments, never()).save(any());
    }

    @Test
    void 이용_제한_회원은_댓글을_쓸_수_없다() {
        doThrow(new BusinessException(ErrorCode.COMMENT_RESTRICTED)).when(account).requireCommunityWritable(ME, ErrorCode.COMMENT_RESTRICTED);

        assertError(ErrorCode.COMMENT_RESTRICTED, () -> service.write(POST, new CommentRequest("댓글")));
        assertEquals("이용 제한 중에는 댓글을 쓸 수 없어요.", ErrorCode.COMMENT_RESTRICTED.getMessage());
    }

    @Test
    void 같은_회원은_10초에_1개_남은_시간을_알려준다() {
        when(comments.findLastWrittenAt(ME)).thenReturn(DateTimeUtil.now().minusSeconds(3));

        BusinessException e = assertThrows(BusinessException.class, () -> service.write(POST, new CommentRequest("또")));

        assertEquals(ErrorCode.COMMENT_TOO_FAST, e.getErrorCode());
        assertNotNull(e.getRetryAfter());
        assertTrue(e.getRetryAfter().compareTo(Duration.ofSeconds(8)) <= 0 && !e.getRetryAfter().isNegative());
        assertEquals("잠시 후 다시 등록해 주세요.", ErrorCode.COMMENT_TOO_FAST.getMessage());
        verify(comments, never()).save(any());
    }

    @Test
    void 십초가_지났으면_다시_쓸_수_있다() {
        when(comments.findLastWrittenAt(ME)).thenReturn(DateTimeUtil.now().minusSeconds(11));

        assertEquals(55L, service.write(POST, new CommentRequest("다시")).commentId());
    }

    // ---- PUB-08-05 새 댓글 알림 ----

    @Test
    void 댓글을_쓰면_A에_게시물_작성자_쓴_회원_댓글_ID를_넘긴다() {
        service.write(POST, new CommentRequest("좋은 일정이에요"));

        verify(notifications).notifyPostComment(OTHER, ME, 55L); // 게시물 작성자 OTHER, 쓴 사람 ME, 새 댓글 55
    }

    @Test
    void 본인_게시물_본인_댓글도_D는_그냥_넘긴다_거르기는_A() {
        ReflectionTestUtils.setField(post, "authorId", ME);

        service.write(POST, new CommentRequest("내 글에 내 댓글"));

        verify(notifications).notifyPostComment(ME, ME, 55L);
    }

    @Test
    void 댓글_저장이_실패하면_알림도_부르지_않는다() {
        when(comments.findLastWrittenAt(ME)).thenReturn(java.time.LocalDateTime.now().plusSeconds(5)); // 10초 안에 또 씀

        assertThrows(BusinessException.class, () -> service.write(POST, new CommentRequest("너무 빨리")));
        verify(notifications, never()).notifyPostComment(any(), any(), any());
    }

    // ---- PUB-08-02 목록 ----

    @Test
    void 오래된_순_20개와_다음이_있는지_내_댓글_표시() {
        List<PostComment> rows = LongStream.rangeClosed(1, 21).mapToObj(i -> comment(i, i == 2 ? ME : OTHER)).toList();
        when(comments.findFirstPage(eq(POST), any(), any(Limit.class))).thenReturn(rows);
        when(comments.countShown(eq(POST), any())).thenReturn(30L);

        PageResponse<CommentResponse> res = service.getComments(POST, null, null);

        assertEquals(20, res.content().size());
        assertEquals(1L, res.content().get(0).commentId());
        assertTrue(res.content().get(1).mine());
        assertFalse(res.content().get(0).mine());
        assertTrue(res.hasNext());
        assertEquals(30, res.totalElements());
        assertEquals(2, res.totalPages());
    }

    @Test
    void 이어_받기는_마지막_댓글_다음부터() {
        PostComment last = comment(20, OTHER);
        when(comments.findById(20L)).thenReturn(Optional.of(last));
        when(comments.findNextPage(eq(POST), any(), eq(last.getCreatedAt()), eq(20L), any(Limit.class)))
                .thenReturn(List.of(comment(21, OTHER)));

        PageResponse<CommentResponse> res = service.getComments(POST, 20L, 1);

        assertEquals(21L, res.content().get(0).commentId());
        assertFalse(res.hasNext());
        assertEquals(1, res.page());
    }

    @Test
    void 비회원도_목록을_본다_내_댓글은_없음() {
        when(account.findLoginMemberId()).thenReturn(Optional.empty());
        when(comments.findFirstPage(eq(POST), any(), any(Limit.class))).thenReturn(List.of(comment(1, ME)));

        assertFalse(service.getComments(POST, null, null).content().get(0).mine());
    }

    @Test
    void 볼_수_없는_게시물이면_댓글도_보이지_않는다() {
        when(query.isVisible(post)).thenReturn(false);

        assertError(ErrorCode.PUBLIC_POST_NOT_VISIBLE, () -> service.getComments(POST, null, null));
    }

    @Test
    void 이어_받기_기준이_다른_게시물_댓글이거나_없으면_INVALID_INPUT() {
        PostComment other = comment(5, OTHER);
        ReflectionTestUtils.setField(other, "postId", 99L);
        when(comments.findById(5L)).thenReturn(Optional.of(other));
        when(comments.findById(6L)).thenReturn(Optional.empty());

        assertError(ErrorCode.INVALID_INPUT, () -> service.getComments(POST, 5L, 1));
        assertError(ErrorCode.INVALID_INPUT, () -> service.getComments(POST, 6L, 1));
        assertError(ErrorCode.INVALID_INPUT, () -> service.getComments(POST, null, -1));
    }

    // ---- PUB-08-03 수정 ----

    @Test
    void 내_댓글을_고치면_수정됨() {
        PostComment mine = comment(7, ME);
        when(comments.findById(7L)).thenReturn(Optional.of(mine));

        CommentResponse r = service.edit(7L, new CommentRequest(" 고쳤어요 "));

        assertEquals("고쳤어요", r.content());
        assertTrue(r.edited());
        assertTrue(mine.getIsEdited());
    }

    @Test
    void 남의_댓글은_고칠_수_없다() {
        when(comments.findById(8L)).thenReturn(Optional.of(comment(8, OTHER)));

        assertError(ErrorCode.COMMENT_EDIT_FORBIDDEN, () -> service.edit(8L, new CommentRequest("바꿈")));
        assertEquals("내가 쓴 댓글만 고칠 수 있어요.", ErrorCode.COMMENT_EDIT_FORBIDDEN.getMessage());
    }

    @Test
    void 볼_수_없는_게시물의_댓글은_고칠_수_없다() {
        when(comments.findById(7L)).thenReturn(Optional.of(comment(7, ME)));
        when(query.isVisible(post)).thenReturn(false);

        assertError(ErrorCode.PUBLIC_POST_NOT_VISIBLE, () -> service.edit(7L, new CommentRequest("바꿈")));
    }

    @Test
    void 이용_제한_회원은_댓글을_고칠_수_없다() {
        doThrow(new BusinessException(ErrorCode.COMMENT_EDIT_RESTRICTED)).when(account)
                .requireCommunityWritable(ME, ErrorCode.COMMENT_EDIT_RESTRICTED);

        assertError(ErrorCode.COMMENT_EDIT_RESTRICTED, () -> service.edit(7L, new CommentRequest("바꿈")));
        assertEquals("이용 제한 중에는 댓글을 고칠 수 없어요.", ErrorCode.COMMENT_EDIT_RESTRICTED.getMessage());
    }

    @Test
    void 이미_지워진_댓글은_볼_수_없는_내용() {
        when(comments.findById(99L)).thenReturn(Optional.empty());

        assertError(ErrorCode.RESOURCE_NOT_ACCESSIBLE, () -> service.edit(99L, new CommentRequest("바꿈")));
        assertError(ErrorCode.RESOURCE_NOT_ACCESSIBLE, () -> service.delete(99L));
    }

    // ---- PUB-08-04 삭제 ----

    @Test
    void 내_댓글을_지운다_게시물이_지금_보이는지는_따지지_않는다() {
        PostComment mine = comment(7, ME);
        when(comments.findById(7L)).thenReturn(Optional.of(mine));
        when(query.isVisible(post)).thenReturn(false);

        service.delete(7L);

        verify(comments).delete(mine);
    }

    @Test
    void 게시물_작성자도_남의_댓글은_지울_수_없다() {
        ReflectionTestUtils.setField(post, "authorId", ME); // 내 게시물
        when(comments.findById(8L)).thenReturn(Optional.of(comment(8, OTHER)));

        assertError(ErrorCode.COMMENT_DELETE_FORBIDDEN, () -> service.delete(8L));
        verify(comments, never()).delete(any());
        assertEquals("내가 쓴 댓글만 지울 수 있어요.", ErrorCode.COMMENT_DELETE_FORBIDDEN.getMessage());
    }

    @Test
    void 이용_제한_회원은_댓글을_지울_수_없다() {
        doThrow(new BusinessException(ErrorCode.COMMUNITY_FEATURE_RESTRICTED)).when(account)
                .requireCommunityWritable(ME, ErrorCode.COMMUNITY_FEATURE_RESTRICTED);

        assertError(ErrorCode.COMMUNITY_FEATURE_RESTRICTED, () -> service.delete(7L));
    }

    // ---- PUB-09-02 신고된 댓글 관리자 삭제 (A가 부름) ----

    private AdminAccessChecker admin;

    @Test
    void 관리자는_남의_댓글도_바로_지우고_작성자_정보를_돌려준다() {
        PostComment c = comment(8, OTHER);
        when(comments.findById(8L)).thenReturn(Optional.of(c));
        when(query.isVisible(post)).thenReturn(false); // 게시물 상태와 관계없이

        AdminCommentDeletedResponse r = service.deleteByAdmin(8L);

        verify(comments).delete(c);
        assertEquals(8L, r.commentId());
        assertEquals(POST, r.postId());
        assertEquals(OTHER, r.authorId()); // A가 조치 안내 받을 사람으로 씀
        verify(admin).requireAdmin();
    }

    @Test
    void 없는_댓글이면_볼_수_없는_내용_A는_대상_없음으로_종료() {
        when(comments.findById(99L)).thenReturn(Optional.empty());

        assertError(ErrorCode.RESOURCE_NOT_ACCESSIBLE, () -> service.deleteByAdmin(99L));
    }

    @Test
    void 관리자가_아니면_댓글을_지울_수_없다() {
        when(admin.requireAdmin()).thenThrow(new BusinessException(ErrorCode.ADMIN_ONLY));
        when(comments.findById(8L)).thenReturn(Optional.of(comment(8, OTHER)));

        assertError(ErrorCode.ADMIN_ONLY, () -> service.deleteByAdmin(8L));
        verify(comments, never()).delete(any());
    }

    // ---- ACC-06-03 탈퇴 2주 뒤 본인 댓글 삭제 (A가 부름) ----

    @Test
    void 탈퇴_회원의_댓글을_모두_지우고_지운_수를_돌려준다() {
        when(comments.deleteAllByAuthorId(42L)).thenReturn(3);

        assertEquals(3, service.deleteAllByMember(42L));
        verify(comments).deleteAllByAuthorId(42L);
    }

    @Test
    void 댓글이_없으면_0() {
        when(comments.deleteAllByAuthorId(42L)).thenReturn(0);

        assertEquals(0, service.deleteAllByMember(42L));
    }

    @Test
    void 탈퇴_정리는_로그인_이용제한_관리자_검사를_하지_않는다() {
        // A의 탈퇴 절차(로그인한 사람 없음)가 부르므로 로그인 회원을 묻지 않는다
        when(comments.deleteAllByAuthorId(42L)).thenReturn(1);

        service.deleteAllByMember(42L);

        verify(account, never()).requireLoginMemberId();
        verify(admin, never()).requireAdmin();
    }

    @Test
    void 회원_ID가_없으면_아무것도_지우지_않는다() {
        assertEquals(0, service.deleteAllByMember(null));
        verify(comments, never()).deleteAllByAuthorId(any());
    }

    // ---- 작성자 닉네임·탈퇴 처리 중 회원 댓글 숨기기 (ACC-05-01, ACC-06-03) ----

    @Test
    void 댓글_닉네임은_20개를_한_번에_읽고_없으면_탈퇴한_회원() {
        when(comments.findFirstPage(eq(POST), any(), any(Limit.class))).thenReturn(List.of(comment(1, ME), comment(2, OTHER)));
        when(nicknames.namesOf(List.of(ME, OTHER))).thenReturn(Map.of(ME, "나그네"));

        List<CommentResponse> c = service.getComments(POST, null, null).content();

        assertEquals("나그네", c.get(0).authorNickname());
        assertEquals("탈퇴한 회원", c.get(1).authorNickname());
    }

    @Test
    void 탈퇴_처리_중_회원_ID를_목록과_댓글_수_조회에_넘긴다() {
        when(nicknames.withdrawnIdsForQuery()).thenReturn(Set.of(42L));
        when(comments.findFirstPage(eq(POST), eq(Set.of(42L)), any(Limit.class))).thenReturn(List.of(comment(1, ME)));
        when(comments.countShown(POST, Set.of(42L))).thenReturn(1L);

        PageResponse<CommentResponse> res = service.getComments(POST, null, null);

        assertEquals(1, res.content().size());
        assertEquals(1, res.totalElements()); // 탈퇴 처리 중 회원 댓글은 수에서도 빠짐
    }

    @Test
    void 쓴_댓글과_고친_댓글에도_내_닉네임() {
        when(nicknames.nameOf(ME)).thenReturn("나그네");

        assertEquals("나그네", service.write(POST, new CommentRequest("안녕하세요")).authorNickname());
    }

    // ---- PUB-08-05 알림함용 댓글 정보 (A가 부름) ----

    private PostComment commentWith(long commentId, Long postId, Long authorId, String content) {
        PostComment c = PostComment.write(postId, authorId, content);
        ReflectionTestUtils.setField(c, "commentId", commentId);
        return c;
    }

    @Test
    void 알림_정보는_게시물_ID_공개용_제목_앞_30자() {
        ReflectionTestUtils.setField(post, "postTitle", "도쿄 1박 2일 코스");
        String longText = "가".repeat(29) + "😀" + "넘치는 글자"; // 30자째가 이모지
        when(comments.findAllById(List.of(1L, 2L))).thenReturn(List.of(
                commentWith(1L, POST, OTHER, "짧은 댓글"), commentWith(2L, POST, OTHER, longText)));
        when(posts.findAllById(List.of(POST))).thenReturn(List.of(post));

        Map<Long, CommentNotice> r = service.findCommentNotices(List.of(1L, 2L));

        assertEquals(new CommentNotice(POST, "도쿄 1박 2일 코스", "짧은 댓글", false), r.get(1L));
        assertEquals("가".repeat(29) + "😀", r.get(2L).preview()); // 이모지를 1글자로 세고 반쪽으로 자르지 않음
        assertTrue(r.get(2L).truncated());
        verify(comments, times(1)).findAllById(any()); // 댓글마다 따로 읽지 않음
        verify(posts, times(1)).findAllById(any());
        verify(query, times(1)).isVisible(post); // 같은 게시물은 한 번만 판단
    }

    @Test
    void 지워진_댓글은_결과에_없다() {
        when(comments.findAllById(List.of(1L, 99L))).thenReturn(List.of(commentWith(1L, POST, OTHER, "남은 댓글")));
        when(posts.findAllById(List.of(POST))).thenReturn(List.of(post));

        Map<Long, CommentNotice> r = service.findCommentNotices(List.of(1L, 99L));

        assertTrue(r.containsKey(1L));
        assertFalse(r.containsKey(99L)); // A가 "삭제된 글이에요"
    }

    @Test
    void 볼_수_없는_게시물이면_제목과_미리보기가_null() {
        when(query.isVisible(post)).thenReturn(false); // 비공개·관리자 비공개·원래 여행 휴지통
        when(comments.findAllById(List.of(1L))).thenReturn(List.of(commentWith(1L, POST, OTHER, "댓글")));
        when(posts.findAllById(List.of(POST))).thenReturn(List.of(post));

        CommentNotice n = service.findCommentNotices(List.of(1L)).get(1L);

        assertEquals(POST, n.postId());
        assertNull(n.publicTitle());
        assertNull(n.preview());
        assertFalse(n.truncated());
    }

    @Test
    void 탈퇴_처리_중_회원_댓글은_미리보기만_null() {
        when(nicknames.withdrawnIdsForQuery()).thenReturn(Set.of(OTHER));
        ReflectionTestUtils.setField(post, "postTitle", "제목");
        when(comments.findAllById(List.of(1L))).thenReturn(List.of(commentWith(1L, POST, OTHER, "숨길 댓글")));
        when(posts.findAllById(List.of(POST))).thenReturn(List.of(post));

        CommentNotice n = service.findCommentNotices(List.of(1L)).get(1L);

        assertEquals("제목", n.publicTitle());
        assertNull(n.preview());
    }

    @Test
    void 빈_목록이면_DB를_부르지_않는다() {
        assertTrue(service.findCommentNotices(List.of()).isEmpty());
        assertTrue(service.findCommentNotices(null).isEmpty());
        verify(comments, never()).findAllById(any());
    }

    @Test
    void 미리보기_30자_경계() {
        assertEquals("가".repeat(30), PostCommentService.preview("가".repeat(30)));
        assertEquals("가".repeat(30), PostCommentService.preview("가".repeat(31)));
    }

    @Test
    void 관리자가_신고_처리로_지운_댓글은_결과에_없다_숨김_상태는_없음() {
        // PUB-09-02: 신고된 댓글은 숨기지 않고 관리자가 바로 행을 지운다 → 알림함에는 키가 없음(A가 "삭제된 글이에요")
        PostComment reported = commentWith(2L, POST, OTHER, "신고된 댓글");
        when(comments.findById(2L)).thenReturn(Optional.of(reported));
        service.deleteByAdmin(2L);
        verify(comments).delete(reported);

        when(comments.findAllById(List.of(1L, 2L))).thenReturn(List.of(commentWith(1L, POST, OTHER, "남은 댓글")));
        when(posts.findAllById(List.of(POST))).thenReturn(List.of(post));

        Map<Long, CommentNotice> r = service.findCommentNotices(List.of(1L, 2L));

        assertFalse(r.containsKey(2L));
        assertEquals("남은 댓글", r.get(1L).preview());
    }

    // ===== ADM-02-02 관리자 신고 상세의 댓글 지금 내용 (권한은 A) =====

    @Test
    void 관리자_댓글_미리보기는_내용_게시물_제목_작성자와_작성_시각_수정됨을_주고_없으면_빈_값() {
        PostComment c = comment(31, OTHER);
        ReflectionTestUtils.setField(c, "isEdited", true);
        PublicPost p = BeanUtils.instantiateClass(PublicPost.class);
        ReflectionTestUtils.setField(p, "postId", POST);
        ReflectionTestUtils.setField(p, "postTitle", "도쿄 3일");
        when(comments.findById(31L)).thenReturn(Optional.of(c));
        when(comments.findById(404L)).thenReturn(Optional.empty());
        when(posts.findById(POST)).thenReturn(Optional.of(p));
        when(nicknames.nameOf(OTHER)).thenReturn("나그네");

        CommentAdminPreviewResponse res = service.previewForAdmin(31L).orElseThrow();

        assertEquals("댓글 31", res.content());
        assertEquals(POST, res.postId());
        assertEquals("도쿄 3일", res.postTitle());
        assertEquals(OTHER, res.authorId());
        assertEquals("나그네", res.authorNickname());
        assertEquals(LocalDateTime.of(2026, 11, 1, 0, 0).plusMinutes(31), res.createdAt());
        assertEquals(true, res.edited());
        assertEquals(Optional.empty(), service.previewForAdmin(404L));
    }
}
