package com.planmate.common.file;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.io.UncheckedIOException;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;

/**
 * 사진 형식·크기 검사 (12/04 팀 결정: jpg·png·webp, 1장 5MB). 게시글 사진(PUB-01-01·02-05)·프로필 사진(ACC-05-01) 공통.
 * 예전 ProfileImageServiceTest·PostImageServiceTest의 형식·크기 경우를 모두 옮겼다.
 */
class ImageFileCheckerTest {

    private static final byte[] JPG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x01};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0x00};
    private static final byte[] WEBP = {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P', 0x00};
    private static final byte[] GIF = {'G', 'I', 'F', '8', '9', 'a', 0x01, 0x00};

    private final ImageFileChecker checker = new ImageFileChecker();

    // ---- 형식 ----

    @Test
    void jpg_png_webp는_파일_내용으로_형식을_정한다() {
        assertThat(checker.check(file(JPG, "image/png")).contentType()).isEqualTo("image/jpeg"); // 보낸 Content-Type은 믿지 않음
        assertThat(checker.check(file(PNG, null)).contentType()).isEqualTo("image/png");
        assertThat(checker.check(file(WEBP, "image/webp")).contentType()).isEqualTo("image/webp");
        assertThat(checker.check(file(PNG, "image/png")).data()).isEqualTo(PNG);
    }

    @Test
    void gif나_이름만_jpg_png인_파일은_IMAGE_INVALID_TYPE() {
        assertCode(() -> checker.check(file(GIF, "image/gif")), ErrorCode.IMAGE_INVALID_TYPE);
        assertCode(() -> checker.check(new MockMultipartFile("image", "a.png", "image/png", new byte[] {'G', 'I', 'F', '8', '9', 'a'})),
                ErrorCode.IMAGE_INVALID_TYPE);
        assertCode(() -> checker.check(new MockMultipartFile("image", "a.jpg", "image/jpeg", new byte[] {1, 2, 3, 4})),
                ErrorCode.IMAGE_INVALID_TYPE);
        assertCode(() -> checker.check(file(new byte[] {'h', 'i'}, "text/plain")), ErrorCode.IMAGE_INVALID_TYPE); // 3바이트보다 짧음
    }

    // ---- 빈 파일·크기 ----

    @Test
    void 빈_파일이나_없으면_INVALID_INPUT() {
        assertCode(() -> checker.check(file(new byte[0], "image/png")), ErrorCode.INVALID_INPUT);
        assertCode(() -> checker.check(null), ErrorCode.INVALID_INPUT);
    }

    @Test
    void 딱_5MB는_통과하고_넘으면_IMAGE_TOO_LARGE() {
        byte[] exact = new byte[(int) ImageFileChecker.MAX_BYTES];
        System.arraycopy(PNG, 0, exact, 0, PNG.length);
        assertThat(checker.check(file(exact, "image/png")).contentType()).isEqualTo("image/png");

        byte[] big = new byte[(int) ImageFileChecker.MAX_BYTES + 1];
        System.arraycopy(PNG, 0, big, 0, PNG.length);
        assertCode(() -> checker.check(file(big, "image/png")), ErrorCode.IMAGE_TOO_LARGE);
    }

    @Test
    void 크기를_속인_파일도_내용_길이로_다시_막는다() throws IOException {
        MultipartFile lying = mock(MultipartFile.class);
        given(lying.isEmpty()).willReturn(false);
        given(lying.getSize()).willReturn(10L);
        given(lying.getBytes()).willReturn(new byte[(int) ImageFileChecker.MAX_BYTES + 1]);

        assertCode(() -> checker.check(lying), ErrorCode.IMAGE_TOO_LARGE);
    }

    @Test
    void 파일을_읽지_못하면_UncheckedIOException() throws IOException {
        MultipartFile broken = mock(MultipartFile.class);
        given(broken.isEmpty()).willReturn(false);
        given(broken.getSize()).willReturn(10L);
        given(broken.getBytes()).willThrow(new IOException("읽기 실패"));

        assertThatThrownBy(() -> checker.check(broken)).isInstanceOf(UncheckedIOException.class);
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
}
