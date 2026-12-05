package com.planmate.community.service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.Map;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.PageResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.AdminAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.community.dto.AdminCommentDeletedResponse;
import com.planmate.community.dto.CommentNotice;
import com.planmate.community.dto.CommentAdminPreviewResponse;
import com.planmate.community.dto.CommentRequest;
import com.planmate.community.dto.CommentResponse;
import com.planmate.community.entity.PostComment;
import com.planmate.community.entity.PublicPost;
import com.planmate.community.repository.PostCommentRepository;
import com.planmate.community.repository.PublicPostRepository;
import com.planmate.notification.service.NotificationService;

import lombok.RequiredArgsConstructor;

/**
 * 공개 댓글 작성·목록·수정·삭제·새 댓글 알림 (PUB-08). 대댓글·멘션 없음.
 * 목록은 비회원도 볼 수 있고, 쓰기·고치기·지우기는 로그인한 정상 회원(이용 제한 회원 불가).
 * 관리자 댓글 삭제(PUB-09-02)는 deleteByAdmin. 탈퇴 2주 뒤 본인 댓글 삭제(ACC-06-03)는 deleteAllByMember
 * (A의 탈퇴 절차가 부른다, 함수 이름은 A와 맞추기 전 제안).
 */
@Service
@RequiredArgsConstructor
public class PostCommentService {

    static final int CONTENT_MAX = 500; // PUB-08-01 1~500자
    static final int PAGE_SIZE = 20; // PUB-08-02 20개씩
    static final Duration WRITE_INTERVAL = Duration.ofSeconds(10); // PUB-08-01 같은 회원 10초에 1개
    static final int NOTICE_PREVIEW_MAX = 30; // PUB-08-05 알림 미리보기 앞 30자

    private final PostCommentRepository postCommentRepository;
    private final PublicPostRepository publicPostRepository;
    private final AccountStatusChecker accountStatusChecker;
    private final PublicPostQueryService publicPostQueryService;
    private final AdminAccessChecker adminAccessChecker; // A: 관리자 다시 확인
    private final CommunityNicknames communityNicknames; // A: 작성자 닉네임·탈퇴 처리 중 회원
    private final NotificationService notificationService; // A: 새 댓글 알림 저장 (SUP-03-02)

    /**
     * ADM-02-02 관리자 신고 상세의 댓글 지금 내용 (A가 부름, 권한 검사는 A).
     * 게시물 공개 여부와 관계없이 보여 준다. 댓글이 지워졌으면 빈 값 → A가 "삭제된 대상".
     */
    @Transactional(readOnly = true)
    public Optional<CommentAdminPreviewResponse> previewForAdmin(Long commentId) {
        return postCommentRepository.findById(commentId)
                .map(c -> new CommentAdminPreviewResponse(c.getCommentId(), c.getContent(), c.getPostId(),
                        publicPostRepository.findById(c.getPostId()).map(PublicPost::getPostTitle).orElse(null),
                        c.getAuthorId(), communityNicknames.nameOf(c.getAuthorId()), c.getCreatedAt(),
                        Boolean.TRUE.equals(c.getIsEdited())));
    }

    /**
     * PUB-08-02 댓글 목록: 작성 시각 오래된 순 20개, 마지막 댓글(after) 다음부터 이어 받기.
     * 볼 수 없는 게시물이면 댓글도 보이지 않는다("볼 수 없는 게시물이에요.").
     * page는 화면이 몇 번째로 불렀는지(0부터) 그대로 돌려준다. totalElements는 이 게시물의 댓글 수.
     * ACC-06-03 탈퇴 처리 중 회원의 댓글은 목록·댓글 수에서 뺀다. 작성자 닉네임은 A에서 20개를 한 번에 읽는다.
     */
    @Transactional(readOnly = true)
    public PageResponse<CommentResponse> getComments(Long postId, Long after, Integer page) {
        Long viewerId = accountStatusChecker.findLoginMemberId().orElse(null);
        visiblePost(postId);
        if (page != null && page < 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        Limit limit = Limit.of(PAGE_SIZE + 1); // 1개 더 읽어 다음이 있는지 확인
        Set<Long> hidden = communityNicknames.withdrawnIdsForQuery();
        List<PostComment> rows;
        if (after == null) {
            rows = postCommentRepository.findFirstPage(postId, hidden, limit);
        } else {
            // 이어 받기 기준은 이 게시물의 댓글만 (지워졌거나 다른 게시물 댓글이면 INVALID_INPUT)
            PostComment last = postCommentRepository.findById(after)
                    .filter(c -> c.getPostId().equals(postId))
                    .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INPUT));
            rows = postCommentRepository.findNextPage(postId, hidden, last.getCreatedAt(), last.getCommentId(), limit);
        }
        boolean hasNext = rows.size() > PAGE_SIZE;
        List<PostComment> shown = rows.stream().limit(PAGE_SIZE).toList();
        Map<Long, String> names = communityNicknames.namesOf(shown.stream().map(PostComment::getAuthorId).toList());
        List<CommentResponse> content = shown.stream()
                .map(c -> CommentResponse.of(c, viewerId, CommunityNicknames.nameIn(names, c.getAuthorId())))
                .toList();
        long total = postCommentRepository.countShown(postId, hidden);
        int totalPages = (int) ((total + PAGE_SIZE - 1) / PAGE_SIZE);
        return new PageResponse<>(content, page == null ? 0 : page, PAGE_SIZE, total, totalPages, hasNext);
    }

    /**
     * PUB-08-01 댓글 작성. 공개 게시물에만, 같은 회원은 10초에 1개("잠시 후 다시 등록해 주세요.", 남은 시간은 Retry-After).
     * 성공하면 게시물 작성자에게 새 댓글 알림(PUB-08-05). 받는 사람 고르기·본인 댓글 빼기는 A가 한다.
     */
    @Transactional
    public CommentResponse write(Long postId, CommentRequest req) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        accountStatusChecker.requireCommunityWritable(memberId, ErrorCode.COMMENT_RESTRICTED);
        PublicPost post = visiblePost(postId);
        String content = checkContent(req.content());

        LocalDateTime now = DateTimeUtil.now();
        LocalDateTime last = postCommentRepository.findLastWrittenAt(memberId);
        if (last != null && last.plus(WRITE_INTERVAL).isAfter(now)) {
            throw new BusinessException(ErrorCode.COMMENT_TOO_FAST, Duration.between(now, last.plus(WRITE_INTERVAL)));
        }

        PostComment saved = postCommentRepository.save(PostComment.write(postId, memberId, content));
        notifyNewComment(post, saved);
        return CommentResponse.of(saved, memberId, communityNicknames.nameOf(memberId));
    }

    /**
     * PUB-08-03 본인 댓글 수정 → "수정됨". 볼 수 없는 게시물의 댓글은 고칠 수 없다.
     * 정한 내용(11/27): 이미 지워진 댓글이면 공통 "이미 삭제되었거나 볼 수 없는 내용이에요."
     */
    @Transactional
    public CommentResponse edit(Long commentId, CommentRequest req) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        accountStatusChecker.requireCommunityWritable(memberId, ErrorCode.COMMENT_EDIT_RESTRICTED);
        PostComment comment = findComment(commentId);
        if (!memberId.equals(comment.getAuthorId())) {
            throw new BusinessException(ErrorCode.COMMENT_EDIT_FORBIDDEN);
        }
        visiblePost(comment.getPostId());
        comment.edit(checkContent(req.content()));
        return CommentResponse.of(comment, memberId, communityNicknames.nameOf(memberId));
    }

    /**
     * PUB-08-04 본인 댓글 삭제(되돌릴 수 없음). 게시물 작성자도 남의 댓글은 못 지운다(신고로 처리).
     * 정한 내용(11/27): 삭제는 게시물이 지금 보이는지 따지지 않는다(북마크 해제와 같음).
     */
    @Transactional
    public void delete(Long commentId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        accountStatusChecker.requireCommunityWritable(memberId, ErrorCode.COMMUNITY_FEATURE_RESTRICTED);
        PostComment comment = findComment(commentId);
        if (!memberId.equals(comment.getAuthorId())) {
            throw new BusinessException(ErrorCode.COMMENT_DELETE_FORBIDDEN);
        }
        postCommentRepository.delete(comment);
    }

    /**
     * PUB-09-02 신고된 댓글 관리자 삭제 (A의 ADM-02-03 신고 처리 DELETE가 부른다).
     * 숨기지 않고 바로 행을 지운다(되돌릴 수 없음, 작성자도 볼 수 없음). 신고·조치 행의 댓글 ID는 DB가 비운다.
     * 게시물 상태와 관계없이 지운다. 없는 댓글이면 RESOURCE_NOT_ACCESSIBLE → A는 '대상 없음으로 종료(TARGET_GONE)'.
     * 관리자 검사: A가 부르기 전에 확인하지만 여기서도 다시 확인한다(본인 재확인은 A 몫).
     */
    @Transactional
    public AdminCommentDeletedResponse deleteByAdmin(Long commentId) {
        adminAccessChecker.requireAdmin();
        PostComment comment = findComment(commentId);
        postCommentRepository.delete(comment);
        return new AdminCommentDeletedResponse(comment.getCommentId(), comment.getPostId(), comment.getAuthorId());
    }

    /**
     * ACC-06-03 탈퇴 2주 뒤: 그 회원이 쓴 댓글을 모두 지운다(되돌릴 수 없음). 어느 게시물이든, 게시물 상태와 관계없이.
     * A가 회원 행을 지우기 직전에 같은 트랜잭션 안에서 부른다(회원 행을 먼저 지우면 작성자가 비어 누구 댓글인지 알 수 없음).
     * 댓글 수는 따로 저장하지 않고 볼 때마다 세므로 함께 줄어든다. 신고·조치 행의 댓글 ID는 DB가 비운다(ON DELETE SET NULL).
     * 2주 보관 중 숨기기는 이 함수가 아니다(목록·댓글 수에서 빼는 것은 getComments·countShown).
     * 권한 검사 없음. 돌려주는 값: 지운 댓글 수
     */
    @Transactional
    public int deleteAllByMember(Long memberId) {
        if (memberId == null) {
            return 0;
        }
        return postCommentRepository.deleteAllByAuthorId(memberId);
    }

    /**
     * PUB-08-05 새 댓글 알림: A의 NotificationService에 게시물 작성자·댓글 쓴 회원·댓글 ID만 넘긴다(D는 부르기만 함).
     * 본인 게시물에 본인 댓글·작성자 없음·탈퇴 처리 중 작성자는 A가 걸러 보내지 않는다.
     * 미리보기 "'{공개용 제목}'에 새 댓글: {앞 30자}..."는 A가 보여 줄 때 원문에서 읽는다.
     * A가 댓글 저장이 커밋된 뒤에 저장하고, 실패해도 댓글 등록은 실패시키지 않는다(AGENTS §6).
     */
    private void notifyNewComment(PublicPost post, PostComment comment) {
        notificationService.notifyPostComment(post.getAuthorId(), comment.getAuthorId(), comment.getCommentId());
    }

    /**
     * PUB-08-05 알림함용(A가 부름): 댓글 ID들 → 그 댓글의 게시물 ID·공개용 제목·앞 30자 미리보기.
     * - 지워진 댓글(없는 ID)은 결과에 넣지 않는다 → A가 "삭제된 글이에요"를 보여 준다.
     * - 게시물이 지금 볼 수 없으면(비공개·관리자 비공개·원래 여행 휴지통) 제목·미리보기 모두 null.
     * - 탈퇴 처리 중(2주 보관) 회원의 댓글은 다른 사람에게 보이지 않으므로(ACC-06-03) 미리보기만 null.
     * - 미리보기는 원문 앞 30자(이모지 1글자), 넘으면 truncated = true.
     * 권한 검사 없음(A가 따로 함). 댓글·게시물은 한 번에 읽고, 휴지통 여부는 공개 중인 게시물마다 한 번만 묻는다.
     */
    @Transactional(readOnly = true)
    public Map<Long, CommentNotice> findCommentNotices(Collection<Long> commentIds) {
        if (commentIds == null || commentIds.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = commentIds.stream().filter(Objects::nonNull).distinct().toList();
        List<PostComment> comments = ids.isEmpty() ? List.of() : postCommentRepository.findAllById(ids);
        if (comments.isEmpty()) {
            return Map.of();
        }
        Map<Long, PublicPost> posts = new HashMap<>();
        publicPostRepository.findAllById(comments.stream().map(PostComment::getPostId).distinct().toList())
                .forEach(post -> posts.put(post.getPostId(), post));
        Map<Long, Boolean> visible = new HashMap<>(); // 게시물마다 한 번만 판단
        Set<Long> hidden = communityNicknames.withdrawnIdsForQuery(); // 탈퇴 처리 중 회원 (없으면 -1 하나)

        Map<Long, CommentNotice> result = new HashMap<>();
        for (PostComment comment : comments) {
            PublicPost post = posts.get(comment.getPostId());
            boolean shown = post != null
                    && visible.computeIfAbsent(post.getPostId(), id -> publicPostQueryService.isVisible(post));
            if (!shown) {
                result.put(comment.getCommentId(), new CommentNotice(comment.getPostId(), null, null, false));
                continue;
            }
            boolean authorHidden = comment.getAuthorId() != null && hidden.contains(comment.getAuthorId());
            String preview = authorHidden ? null : preview(comment.getContent());
            boolean truncated = preview != null && preview.length() < comment.getContent().length();
            result.put(comment.getCommentId(), new CommentNotice(post.getPostId(), post.getPostTitle(), preview, truncated));
        }
        return Map.copyOf(result);
    }

    // PUB-08-05 댓글 원문 앞 30자 (이모지 1글자, 줄바꿈 포함 원문 그대로)
    static String preview(String content) {
        if (content == null) {
            return null;
        }
        int count = content.codePointCount(0, content.length());
        return count <= NOTICE_PREVIEW_MAX ? content
                : content.substring(0, content.offsetByCodePoints(0, NOTICE_PREVIEW_MAX));
    }

    private PostComment findComment(Long commentId) {
        return postCommentRepository.findById(commentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
    }

    // 공개 게시물(공개·관리자 숨김 아님·원래 여행 휴지통 아님)만
    private PublicPost visiblePost(Long postId) {
        Optional<PublicPost> post = publicPostRepository.findById(postId).filter(publicPostQueryService::isVisible);
        return post.orElseThrow(() -> new BusinessException(ErrorCode.PUBLIC_POST_NOT_VISIBLE));
    }

    /**
     * PUB-08-01 댓글 내용: 줄바꿈만 허용하고 다른 제어문자는 공백 1칸, 앞뒤 공백 제거.
     * 비거나 500자(이모지 1글자) 넘으면 INVALID_INPUT(화면에서 막는 값).
     */
    static String checkContent(String raw) {
        String content = raw == null ? "" : raw.replace("\r\n", "\n").replace('\r', '\n')
                .replaceAll("[\\p{Cc}&&[^\\n]]+", " ")
                .strip();
        if (content.isEmpty() || content.codePointCount(0, content.length()) > CONTENT_MAX) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return content;
    }
}
