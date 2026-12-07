package com.planmate.community.service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.file.ImageFileChecker;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.AdminAccessChecker;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.community.entity.PublicPost;
import com.planmate.community.entity.PublicPostImage;
import com.planmate.community.repository.PublicPostImageRepository;
import com.planmate.community.repository.PublicPostRepository;

import lombok.RequiredArgsConstructor;

/**
 * 게시글 대표 사진을 DB(PUBLIC_POST_IMAGE)에 저장·교체·삭제하고 보여 준다 (PUB-01-01·02-05·03-01·04-01, 12/06 조장 결정).
 * - 형식(jpg·png·webp, 파일 앞부분 내용으로 판정)·크기(5MB) 검사는 공통 ImageFileChecker. 문구는 공통 IMAGE_INVALID_TYPE·IMAGE_TOO_LARGE.
 * - 사진 주소: /api/community/posts/{게시물 ID}/image?v={저장 시각}. 사진을 바꾸면 v가 바뀌어 예전 사진이 남아 보이지 않는다.
 * - 저장·삭제는 게시·수정과 같은 트랜잭션 안에서 부른다(사진 저장이 실패하면 글도 저장되지 않음).
 * - 보기: 공개 게시물(공개·관리자 비공개 아님·원래 여행이 휴지통 아님)은 누구나. 아니면 작성자와 관리자만.
 */
@Service
@RequiredArgsConstructor
public class PostImageService {

    static final String URL_PREFIX = "/api/community/posts/";
    private static final DateTimeFormatter VERSION = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    private final PublicPostImageRepository publicPostImageRepository;
    private final PublicPostRepository publicPostRepository;
    private final PublicPostQueryService publicPostQueryService; // 공개 게시물로 보이는지 (원래 여행 휴지통 포함)
    private final AccountStatusChecker accountStatusChecker; // A: 로그인 회원
    private final AdminAccessChecker adminAccessChecker; // A: 관리자 DB 재확인
    private final ImageFileChecker imageFileChecker; // 공통: 사진 형식·크기 검사

    /** 보여 줄 사진. openToAll이면 공개 게시물(누구나 볼 수 있음) */
    public record PostImage(byte[] data, String contentType, boolean openToAll) {
    }

    /**
     * 형식·크기 검사(공통 ImageFileChecker). DB에 아무것도 쓰기 전에 부른다.
     * 빈 파일 INVALID_INPUT, 5MB 넘음 IMAGE_TOO_LARGE, jpg·png·webp가 아님 IMAGE_INVALID_TYPE (이름·Content-Type은 믿지 않음).
     */
    public ImageFileChecker.CheckedImage check(MultipartFile file) {
        return imageFileChecker.check(file);
    }

    /** 사진 저장·교체 (게시·수정 트랜잭션 안). 새 사진 주소를 돌려준다 → PUBLIC_POST.POST_IMAGE_URL */
    @Transactional
    public String save(Long postId, ImageFileChecker.CheckedImage image) {
        LocalDateTime now = DateTimeUtil.now();
        publicPostImageRepository.deleteByPostId(postId); // 있으면 옛 사진을 먼저 지우고 새로 넣는다 (게시물당 1장)
        publicPostImageRepository.save(PublicPostImage.of(postId, image.data(), image.contentType(), now));
        return urlOf(postId, now);
    }

    /** 사진 빼기 (없으면 아무것도 안 함) */
    @Transactional
    public void remove(Long postId) {
        publicPostImageRepository.deleteByPostId(postId);
    }

    /**
     * 사진 보기 (GET /api/community/posts/{postId}/image, 비회원 가능).
     * 비공개·관리자 비공개·원래 여행 휴지통이면 작성자와 관리자만(관리자 신고 상세에서 숨긴 게시물 사진도 본다).
     * 막히면 "볼 수 없는 게시물이에요.", 게시물은 보이는데 사진이 없으면 RESOURCE_NOT_ACCESSIBLE.
     */
    @Transactional(readOnly = true)
    public PostImage load(Long postId) {
        PublicPost post = publicPostRepository.findById(postId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PUBLIC_POST_NOT_VISIBLE));
        boolean openToAll = publicPostQueryService.isVisible(post);
        if (!openToAll && !isAuthor(post) && !isAdmin()) {
            throw new BusinessException(ErrorCode.PUBLIC_POST_NOT_VISIBLE);
        }
        PublicPostImage image = publicPostImageRepository.findById(postId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        return new PostImage(image.getImageData(), image.getContentType(), openToAll);
    }

    static String urlOf(Long postId, LocalDateTime savedAt) {
        return URL_PREFIX + postId + "/image?v=" + VERSION.format(savedAt);
    }

    private boolean isAuthor(PublicPost post) {
        Long authorId = post.getAuthorId();
        return authorId != null && accountStatusChecker.findLoginMemberId().map(authorId::equals).orElse(false);
    }

    // 세션 권한이 관리자일 때만 A의 AdminAccessChecker로 DB 역할을 다시 확인한다
    // (일반 회원·비회원에게는 "관리자만" 대신 "볼 수 없는 게시물이에요."가 나가게)
    private boolean isAdmin() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean adminSession = auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        if (!adminSession) return false;
        adminAccessChecker.requireAdmin();
        return true;
    }
}
