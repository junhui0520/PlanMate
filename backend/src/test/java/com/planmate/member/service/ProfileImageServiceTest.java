package com.planmate.member.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.file.ImageStorage;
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
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** ProfileImageService 프로필 사진 검사·저장·보기 (ACC-05-01, 12/07 DB 저장, DB 없이) */
@ExtendWith(MockitoExtension.class)
class ProfileImageServiceTest {

    private static final Long MEMBER_ID = 7L;
    private static final byte[] JPG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x01};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0x00};
    private static final byte[] WEBP = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 0x00};
    private static final byte[] GIF = {'G', 'I', 'F', '8', '9', 'a', 0x01, 0x00};
    private static final String OLD_FILE_URL = "/api/images/profile/11111111-1111-1111-1111-111111111111.png";

    @Mock
    private MemberProfileImageRepository memberProfileImageRepository;

    @Mock
    private MemberRepository memberRepository;

    @Mock
    private ImageStorage imageStorage;

    @InjectMocks
    private ProfileImageService service;

    // ===== check

    @Test
    void check_jpg_png_webp는_내용으로_형식을_정한다() {
        assertThat(service.check(file(JPG, "image/png")).contentType()).isEqualTo("image/jpeg"); // 보낸 Content-Type은 믿지 않음
        assertThat(service.check(file(PNG, null)).contentType()).isEqualTo("image/png");
        assertThat(service.check(file(WEBP, "image/webp")).contentType()).isEqualTo("image/webp");
        assertThat(service.check(file(PNG, "image/png")).data()).isEqualTo(PNG);
    }

    @Test
    void check_gif나_이름만_jpg면_IMAGE_INVALID_TYPE() {
        assertCode(() -> service.check(file(GIF, "image/gif")), ErrorCode.IMAGE_INVALID_TYPE);
        assertCode(() -> service.check(new MockMultipartFile("image", "a.jpg", "image/jpeg", new byte[] {1, 2, 3, 4})),
                ErrorCode.IMAGE_INVALID_TYPE);
    }

    @Test
    void check_빈_파일이나_없으면_INVALID_INPUT() {
        assertCode(() -> service.check(file(new byte[0], "image/png")), ErrorCode.INVALID_INPUT);
        assertCode(() -> service.check(null), ErrorCode.INVALID_INPUT);
    }

    @Test
    void check_5MB까지_되고_넘으면_IMAGE_TOO_LARGE() {
        byte[] exact = new byte[(int) ProfileImageService.MAX_BYTES];
        System.arraycopy(PNG, 0, exact, 0, PNG.length);
        assertThat(service.check(file(exact, "image/png")).contentType()).isEqualTo("image/png");

        byte[] big = new byte[(int) ProfileImageService.MAX_BYTES + 1];
        System.arraycopy(PNG, 0, big, 0, PNG.length);
        assertCode(() -> service.check(file(big, "image/png")), ErrorCode.IMAGE_TOO_LARGE);
    }

    @Test
    void check_크기를_속인_파일도_내용_길이로_다시_막는다() throws IOException {
        MultipartFile lying = mock(MultipartFile.class);
        given(lying.isEmpty()).willReturn(false);
        given(lying.getSize()).willReturn(10L);
        given(lying.getBytes()).willReturn(new byte[(int) ProfileImageService.MAX_BYTES + 1]);

        assertCode(() -> service.check(lying), ErrorCode.IMAGE_TOO_LARGE);
    }

    // ===== save

    @Test
    void save_처음_올리면_행을_넣고_새_주소로_바꾼다() {
        Member member = member(null);
        given(memberRepository.findById(MEMBER_ID)).willReturn(Optional.of(member));

        MyInfoResponse info = service.save(MEMBER_ID, new ProfileImageService.CheckedImage(PNG, "image/png"));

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
        verify(imageStorage).deleteAfterCommit(null); // 옛 값 없음 (ImageStorage가 아무것도 하지 않음)
    }

    @Test
    void save_바꾸면_옛_행을_먼저_지우고_새로_넣고_v가_바뀐다() {
        String oldUrl = ProfileImageService.urlOf(LocalDateTime.of(2026, 12, 7, 1, 2, 3));
        Member member = member(oldUrl);
        given(memberRepository.findById(MEMBER_ID)).willReturn(Optional.of(member));

        MyInfoResponse info = service.save(MEMBER_ID, new ProfileImageService.CheckedImage(JPG, "image/jpeg"));

        InOrder order = inOrder(memberProfileImageRepository);
        order.verify(memberProfileImageRepository).deleteByMemberId(MEMBER_ID);
        order.verify(memberProfileImageRepository).save(any(MemberProfileImage.class));
        assertThat(info.profileImageUrl()).isNotEqualTo(oldUrl).startsWith(ProfileImageService.URL_PREFIX);
        verify(imageStorage).deleteAfterCommit(oldUrl); // 새 방식 주소는 ImageStorage가 자기 주소가 아니라 그냥 넘어감
        verify(imageStorage, never()).delete(any());
    }

    @Test
    void save_옛_값이_예전_파일_주소면_저장_성공_뒤_파일을_지운다() {
        given(memberRepository.findById(MEMBER_ID)).willReturn(Optional.of(member(OLD_FILE_URL)));

        service.save(MEMBER_ID, new ProfileImageService.CheckedImage(WEBP, "image/webp"));

        verify(imageStorage).deleteAfterCommit(OLD_FILE_URL);
        verify(imageStorage, never()).delete(any()); // 바로 지우지 않는다
    }

    @Test
    void save_회원이_없으면_LOGIN_REQUIRED이고_아무것도_쓰지_않는다() {
        given(memberRepository.findById(MEMBER_ID)).willReturn(Optional.empty());

        assertCode(() -> service.save(MEMBER_ID, new ProfileImageService.CheckedImage(PNG, "image/png")), ErrorCode.LOGIN_REQUIRED);
        verifyNoInteractions(memberProfileImageRepository, imageStorage);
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
                .getMethod("save", Long.class, ProfileImageService.CheckedImage.class).getAnnotation(Transactional.class);
        Transactional load = ProfileImageService.class.getMethod("load", Long.class).getAnnotation(Transactional.class);
        assertThat(save).isNotNull();
        assertThat(save.readOnly()).isFalse();
        assertThat(load).isNotNull();
        assertThat(load.readOnly()).isTrue();
    }

    private static MockMultipartFile file(byte[] data, String contentType) {
        return new MockMultipartFile("image", "photo", contentType, data);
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
