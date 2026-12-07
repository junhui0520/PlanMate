package com.planmate.member.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.file.ImageFileChecker;
import com.planmate.member.dto.MyInfoResponse;
import com.planmate.member.entity.Member;
import com.planmate.member.entity.MemberProfileImage;
import com.planmate.member.repository.MemberProfileImageRepository;
import com.planmate.member.repository.MemberRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** ProfileImageService 프로필 사진 검사·저장·보기 (ACC-05-01, 12/07 DB 저장, DB 없이). 형식·크기 판정은 ImageFileCheckerTest */
@ExtendWith(MockitoExtension.class)
class ProfileImageServiceTest {

    private static final Long MEMBER_ID = 7L;
    private static final byte[] JPG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x01};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0x00};
    private static final byte[] WEBP = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 0x00};

    @Mock
    private MemberProfileImageRepository memberProfileImageRepository;

    @Mock
    private MemberRepository memberRepository;

    @Mock
    private ImageFileChecker imageFileChecker;

    @InjectMocks
    private ProfileImageService service;

    // ===== check

    @Test
    void check는_공통_ImageFileChecker에_맡기고_결과를_그대로_돌려준다() {
        MockMultipartFile file = new MockMultipartFile("image", "photo", "image/png", PNG);
        ImageFileChecker.CheckedImage checked = new ImageFileChecker.CheckedImage(PNG, "image/png");
        given(imageFileChecker.check(file)).willReturn(checked);

        assertThat(service.check(file)).isSameAs(checked);
    }

    @Test
    void check_검사_오류도_그대로_올라간다() {
        given(imageFileChecker.check(null)).willThrow(new BusinessException(ErrorCode.INVALID_INPUT));

        assertCode(() -> service.check(null), ErrorCode.INVALID_INPUT);
    }

    // ===== save

    @Test
    void save_처음_올리면_행을_넣고_새_주소로_바꾼다() {
        Member member = member(null);
        given(memberRepository.findById(MEMBER_ID)).willReturn(Optional.of(member));

        MyInfoResponse info = service.save(MEMBER_ID, new ImageFileChecker.CheckedImage(PNG, "image/png"));

        ArgumentCaptor<MemberProfileImage> saved = ArgumentCaptor.forClass(MemberProfileImage.class);
        verify(memberProfileImageRepository).save(saved.capture());
        assertThat(saved.getValue().getMemberId()).isEqualTo(MEMBER_ID);
        assertThat(saved.getValue().getImageData()).isEqualTo(PNG);
        assertThat(saved.getValue().getContentType()).isEqualTo("image/png");
        assertThat(saved.getValue().getFileSize()).isEqualTo(PNG.length);

        String expected = ProfileImageService.urlOf(saved.getValue().getUpdatedAt());
        assertThat(expected).matches("/api/members/me/profile-image\\?v=\\d{17}");
        assertThat(info.profileImageUrl()).isEqualTo(expected);
        assertThat(member.getProfileImageUrl()).isEqualTo(expected);
        assertThat(member.getUpdatedAt()).isEqualTo(saved.getValue().getUpdatedAt());
    }

    @Test
    void save_바꾸면_옛_행을_먼저_지우고_새로_넣고_v가_바뀐다() {
        String oldUrl = ProfileImageService.urlOf(LocalDateTime.of(2026, 12, 7, 1, 2, 3));
        Member member = member(oldUrl);
        given(memberRepository.findById(MEMBER_ID)).willReturn(Optional.of(member));

        MyInfoResponse info = service.save(MEMBER_ID, new ImageFileChecker.CheckedImage(JPG, "image/jpeg"));

        InOrder order = inOrder(memberProfileImageRepository);
        order.verify(memberProfileImageRepository).deleteByMemberId(MEMBER_ID);
        order.verify(memberProfileImageRepository).save(any(MemberProfileImage.class));
        assertThat(info.profileImageUrl()).isNotEqualTo(oldUrl).startsWith(ProfileImageService.URL_PREFIX);
    }

    @Test
    void save_회원이_없으면_LOGIN_REQUIRED이고_아무것도_쓰지_않는다() {
        given(memberRepository.findById(MEMBER_ID)).willReturn(Optional.empty());

        assertCode(() -> service.save(MEMBER_ID, new ImageFileChecker.CheckedImage(PNG, "image/png")), ErrorCode.LOGIN_REQUIRED);
        verifyNoInteractions(memberProfileImageRepository);
    }

    // ===== load

    @Test
    void load_넘겨받은_로그인_회원의_행만_읽는다() {
        given(memberProfileImageRepository.findById(MEMBER_ID)).willReturn(Optional.of(
                MemberProfileImage.of(MEMBER_ID, WEBP, "image/webp", LocalDateTime.of(2026, 12, 7, 9, 0))));

        ProfileImageService.ProfileImage image = service.load(MEMBER_ID);

        assertThat(image.data()).isEqualTo(WEBP);
        assertThat(image.contentType()).isEqualTo("image/webp");
        verify(memberProfileImageRepository).findById(MEMBER_ID);
        verify(memberProfileImageRepository, never()).findById(8L); // 다른 회원 ID로는 부르지 않는다
    }

    @Test
    void load_사진이_없으면_RESOURCE_NOT_ACCESSIBLE() {
        given(memberProfileImageRepository.findById(anyLong())).willReturn(Optional.empty());

        assertCode(() -> service.load(MEMBER_ID), ErrorCode.RESOURCE_NOT_ACCESSIBLE);
    }

    // ===== 트랜잭션 조건

    @Test
    void save는_쓰기_load는_읽기_트랜잭션() throws NoSuchMethodException {
        Transactional save = ProfileImageService.class
                .getMethod("save", Long.class, ImageFileChecker.CheckedImage.class).getAnnotation(Transactional.class);
        Transactional load = ProfileImageService.class.getMethod("load", Long.class).getAnnotation(Transactional.class);
        assertThat(save).isNotNull();
        assertThat(save.readOnly()).isFalse();
        assertThat(load).isNotNull();
        assertThat(load.readOnly()).isTrue();
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(code);
    }

    private static Member member(String profileImageUrl) {
        Member member = Member.createEmailMember("가입시험_01", "user7@example.com", "{bcrypt}hash");
        ReflectionTestUtils.setField(member, "memberId", MEMBER_ID);
        ReflectionTestUtils.setField(member, "profileImageUrl", profileImageUrl);
        return member;
    }
}
