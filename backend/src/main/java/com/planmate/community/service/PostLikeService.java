package com.planmate.community.service;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.community.dto.LikeResponse;
import com.planmate.community.entity.PostLike;
import com.planmate.community.entity.PublicPost;
import com.planmate.community.repository.PostLikeRepository;
import com.planmate.community.repository.PublicPostRepository;

import lombok.RequiredArgsConstructor;

/**
 * 좋아요·취소 (PUB-05). 회원당 게시물 하나에 좋아요 하나.
 * 게시물 행을 잠그고(findByIdForUpdate) "있는지 확인 → 넣기·지우기 → 좋아요 수 바꾸기"를 한 번에 해서,
 * 빠르게 여러 번 눌러도 좋아요 수는 1만 바뀐다.
 * 권한: 로그인한 정상 회원(이용 제한 회원 불가). 내 게시물에도 좋아요 할 수 있다(PUB-04-03).
 * 탈퇴 정리(ACC-06-03)는 deleteAllByMember. A의 탈퇴 절차가 부른다(함수 이름은 A와 맞추기 전 제안).
 */
@Service
@RequiredArgsConstructor
public class PostLikeService {

    private final PublicPostRepository publicPostRepository;
    private final PostLikeRepository postLikeRepository;
    private final AccountStatusChecker accountStatusChecker;
    private final PublicPostQueryService publicPostQueryService;

    /**
     * PUB-05-01 좋아요. 대상은 공개 게시물만("볼 수 없는 게시물이에요.").
     * 이미 눌렀으면 그대로 성공(숫자 안 오름).
     */
    @Transactional
    public LikeResponse like(Long postId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        accountStatusChecker.requireCommunityWritable(memberId, ErrorCode.LIKE_RESTRICTED);
        PublicPost post = publicPostRepository.findByIdForUpdate(postId)
                .filter(publicPostQueryService::isVisible)
                .orElseThrow(() -> new BusinessException(ErrorCode.PUBLIC_POST_NOT_VISIBLE));

        if (!postLikeRepository.existsByPostIdAndMemberId(postId, memberId)) {
            postLikeRepository.save(PostLike.create(postId, memberId));
            post.increaseLikeCount(); // 좋아요순 정렬에 반영(PUB-03-03)
        }
        return new LikeResponse(true, post.getLikeCount());
    }

    /**
     * PUB-05-02 좋아요 취소. 좋아요가 없으면 그대로 성공(숫자 안 바뀜), 좋아요 수는 0 아래로 안 내려감.
     * 정한 내용(11/26): 취소는 게시물이 지금 보이는지 따지지 않는다(저장할 때만 공개 조건).
     * 게시물이 아예 없으면(영구 삭제) "볼 수 없는 게시물이에요."
     */
    @Transactional
    public LikeResponse unlike(Long postId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        accountStatusChecker.requireCommunityWritable(memberId, ErrorCode.COMMUNITY_FEATURE_RESTRICTED);
        PublicPost post = publicPostRepository.findByIdForUpdate(postId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PUBLIC_POST_NOT_VISIBLE));

        postLikeRepository.findByPostIdAndMemberId(postId, memberId).ifPresent(like -> {
            postLikeRepository.delete(like);
            post.decreaseLikeCount();
        });
        return new LikeResponse(false, post.getLikeCount());
    }

    /**
     * ACC-06-03·PUB-05-02 탈퇴: 그 회원의 좋아요를 모두 지우고, 게시물마다 좋아요 수를 1 줄인다(0 아래로 안 감).
     * 회원 행을 지울 때 DB가 좋아요 행은 같이 지우지만(ON DELETE CASCADE) 좋아요 수는 줄이지 않아서, 탈퇴할 때 D가 먼저 맞춘다.
     * 권한 검사 없음: A의 탈퇴 처리 안에서(같은 트랜잭션) 부른다. 게시물이 비공개·숨김이어도 지운다.
     * 돌려주는 값: 지운 좋아요 수
     */
    @Transactional
    public int deleteAllByMember(Long memberId) {
        List<PostLike> likes = postLikeRepository.findByMemberIdOrderByPostIdAsc(memberId);
        for (PostLike like : likes) {
            // 좋아요 누르기·취소와 같은 순서(게시물 행 잠금 → 좋아요 행 → 좋아요 수)로 처리해 수가 어긋나지 않게
            publicPostRepository.findByIdForUpdate(like.getPostId()).ifPresent(PublicPost::decreaseLikeCount);
            postLikeRepository.delete(like);
        }
        return likes.size();
    }
}
