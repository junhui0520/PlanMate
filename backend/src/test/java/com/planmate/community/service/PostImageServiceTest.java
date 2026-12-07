package com.planmate.community.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.BeanUtils;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.file.ImageFileChecker;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.AdminAccessChecker;
import com.planmate.community.entity.PublicPost;
import com.planmate.community.entity.PublicPostImage;
import com.planmate.community.repository.PublicPostImageRepository;
import com.planmate.community.repository.PublicPostRepository;

/**
 * 게시글 대표 사진 DB 저장·보기 (PUB-01-01·02-05·03-01·04-01, 12/06 조장 결정).
 * DB·A 체커·공개 여부 판단·사진 검사는 가짜(Mock)로 둔다. 형식·크기 판정은 ImageFileCheckerTest.
 */
class PostImageServiceTest {

    private static final Long AUTHOR = 1L;
    private static final Long POST = 7L;
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0x00};
    private static final byte[] WEBP = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 0x00};

    private PublicPostImageRepository images;
    private PublicPostRepository posts;
    private PublicPostQueryService query;
    private AccountStatusChecker account;
    private AdminAccessChecker admin;
    private ImageFileChecker checker;
    private PostImageService service;

    @BeforeEach
    void setUp() {
        images = mock(PublicPostImageRepository.class);
        posts = mock(PublicPostRepository.class);
        query = mock(PublicPostQueryService.class);
        account = mock(AccountStatusChecker.class);
        admin = mock(AdminAccessChecker.class);
        checker = mock(ImageFileChecker.class);
        when(account.findLoginMemberId()).thenReturn(Optional.empty()); // 기본: 비회원
        service = new PostImageService(images, posts, query, account, admin, checker);
    }

    @AfterEach
    void clearLogin() {
        SecurityContextHolder.clearContext();
    }

    private static void assertError(ErrorCode code, Executable action) {
        assertEquals(code, assertThrows(BusinessException.class, action).getErrorCode());
    }

    private static MockMultipartFile file(byte[] data, String contentType) {
        return new MockMultipartFile("image", "photo", contentType, data);
    }

    // ---- 형식·크기 검사 (공통 ImageFileChecker에 맡김) ----

    @Test
    void 검사는_공통_ImageFileChecker에_맡기고_결과를_그대로_돌려준다() {
        MockMultipartFile file = file(PNG, "image/png");
        ImageFileChecker.CheckedImage checked = new ImageFileChecker.CheckedImage(PNG, "image/png");
        when(checker.check(file)).thenReturn(checked);

        assertSame(checked, service.check(file));
    }

    @Test
    void 검사_오류도_그대로_올라간다() {
        when(checker.check(any())).thenThrow(new BusinessException(ErrorCode.IMAGE_INVALID_TYPE));

        assertError(ErrorCode.IMAGE_INVALID_TYPE, () -> service.check(file(PNG, "image/png")));
    }

    // ---- 저장·빼기 ----

    @Test
    void 저장은_옛_사진을_지운_뒤_새로_넣고_주소에_저장_시각을_붙인다() {
        String url = service.save(POST, new ImageFileChecker.CheckedImage(PNG, "image/png"));

        InOrder order = inOrder(images);
        order.verify(images).deleteByPostId(POST);
        ArgumentCaptor<PublicPostImage> saved = ArgumentCaptor.forClass(PublicPostImage.class);
        order.verify(images).save(saved.capture());
        assertEquals(POST, saved.getValue().getPostId());
        assertArrayEquals(PNG, saved.getValue().getImageData());
        assertEquals("image/png", saved.getValue().getContentType());
        assertEquals(PNG.length, saved.getValue().getFileSize());
        assertTrue(url.matches("/api/community/posts/7/image\\?v=\\d{17}"), url);
    }

    @Test
    void 주소의_v는_저장_시각_밀리초까지() {
        assertEquals("/api/community/posts/7/image?v=20261206093005123",
                PostImageService.urlOf(POST, LocalDateTime.of(2026, 12, 6, 9, 30, 5, 123_000_000)));
    }

    @Test
    void 빼기는_사진_행만_지운다() {
        service.remove(POST);
        verify(images).deleteByPostId(POST);
    }

    // ---- 보기 (12/06 조장 결정: 비공개·관리자 비공개면 작성자·관리자만) ----

    private PublicPost post(boolean visible) {
        PublicPost p = BeanUtils.instantiateClass(PublicPost.class);
        ReflectionTestUtils.setField(p, "postId", POST);
        ReflectionTestUtils.setField(p, "authorId", AUTHOR);
        when(posts.findById(POST)).thenReturn(Optional.of(p));
        when(query.isVisible(p)).thenReturn(visible);
        when(images.findById(POST)).thenReturn(Optional.of(
                PublicPostImage.of(POST, WEBP, "image/webp", LocalDateTime.of(2026, 12, 6, 9, 0))));
        return p;
    }

    private static void loginAs(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "member", null, List.of(new SimpleGrantedAuthority(role))));
    }

    @Test
    void 공개_게시물_사진은_비회원도_본다() {
        post(true);

        PostImageService.PostImage image = service.load(POST);

        assertArrayEquals(WEBP, image.data());
        assertEquals("image/webp", image.contentType());
        assertTrue(image.openToAll());
        verify(admin, never()).requireAdmin();
    }

    @Test
    void 비공개_관리자_비공개_게시물_사진은_비회원_다른_회원에게_막힌다() {
        post(false);
        assertError(ErrorCode.PUBLIC_POST_NOT_VISIBLE, () -> service.load(POST)); // 비회원

        when(account.findLoginMemberId()).thenReturn(Optional.of(2L));
        loginAs("ROLE_USER");
        assertError(ErrorCode.PUBLIC_POST_NOT_VISIBLE, () -> service.load(POST)); // 다른 회원: "관리자만" 문구가 아님
        verify(admin, never()).requireAdmin();
        verify(images, never()).findById(any());
    }

    @Test
    void 숨긴_게시물_사진도_작성자는_본다() {
        post(false);
        when(account.findLoginMemberId()).thenReturn(Optional.of(AUTHOR));

        PostImageService.PostImage image = service.load(POST);

        assertFalse(image.openToAll());
        verify(admin, never()).requireAdmin();
    }

    @Test
    void 숨긴_게시물_사진도_관리자는_DB_역할을_다시_확인한_뒤_본다() {
        post(false);
        when(account.findLoginMemberId()).thenReturn(Optional.of(99L));
        loginAs("ROLE_ADMIN");

        PostImageService.PostImage image = service.load(POST);

        assertFalse(image.openToAll());
        verify(admin).requireAdmin();
    }

    @Test
    void 관리자_세션이어도_DB에서_관리자가_아니면_막힌다() {
        post(false);
        loginAs("ROLE_ADMIN");
        when(admin.requireAdmin()).thenThrow(new BusinessException(ErrorCode.ADMIN_ONLY));

        assertError(ErrorCode.ADMIN_ONLY, () -> service.load(POST));
    }

    @Test
    void 없는_게시물은_볼_수_없는_게시물_사진이_없으면_RESOURCE_NOT_ACCESSIBLE() {
        when(posts.findById(99L)).thenReturn(Optional.empty());
        assertError(ErrorCode.PUBLIC_POST_NOT_VISIBLE, () -> service.load(99L));

        post(true);
        when(images.findById(POST)).thenReturn(Optional.empty());
        assertError(ErrorCode.RESOURCE_NOT_ACCESSIBLE, () -> service.load(POST));
    }
}
