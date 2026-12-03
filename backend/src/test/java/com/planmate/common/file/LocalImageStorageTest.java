package com.planmate.common.file;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;

/**
 * 사진 저장소 (common/file, 12/04 팀 결정: jpg·png·webp, 1장 5MB). 임시 폴더에 실제로 저장해 본다.
 */
class LocalImageStorageTest {

    static final byte[] JPG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10, 'J', 'F', 'I', 'F', 0, 1};
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 0x0D};
    static final byte[] WEBP = {'R', 'I', 'F', 'F', 0x24, 0, 0, 0, 'W', 'E', 'B', 'P', 'V', 'P', '8', ' '};

    @TempDir
    Path tmp;

    private LocalImageStorage storage;

    @BeforeEach
    void setUp() {
        storage = new LocalImageStorage(tmp.toString());
    }

    private static MockMultipartFile file(String name, String contentType, byte[] body) {
        return new MockMultipartFile("file", name, contentType, body);
    }

    private Path pathOf(String url) {
        return tmp.resolve("images").resolve(url.substring("/api/images/".length()));
    }

    @Test
    void jpg_png_webp를_내용으로_알아보고_새_이름으로_저장한다() {
        String jpg = storage.store(ImageCategory.POST, file("내 사진.JPG", "image/jpeg", JPG));
        String png = storage.store(ImageCategory.POST, file("a.png", "image/png", PNG));
        // 이름이 .jpg여도 내용이 webp면 webp로 저장 (올린 이름·형식 값은 믿지 않음)
        String webp = storage.store(ImageCategory.PROFILE, file("x.jpg", "image/jpeg", WEBP));

        assertTrue(jpg.matches("/api/images/post/[0-9a-f-]{36}\\.jpg"), jpg);
        assertTrue(png.matches("/api/images/post/[0-9a-f-]{36}\\.png"), png);
        assertTrue(webp.matches("/api/images/profile/[0-9a-f-]{36}\\.webp"), webp);
        assertTrue(Files.isRegularFile(pathOf(jpg)));
    }

    @Test
    void 같은_사진을_두_번_올려도_이름이_겹치지_않는다() {
        String a = storage.store(ImageCategory.POST, file("a.jpg", "image/jpeg", JPG));
        String b = storage.store(ImageCategory.POST, file("a.jpg", "image/jpeg", JPG));

        assertNotEquals(a, b);
    }

    @Test
    void 다른_형식은_IMAGE_INVALID_TYPE() {
        byte[] gif = {'G', 'I', 'F', '8', '9', 'a', 0, 0, 0, 0, 0, 0};
        byte[] text = "<svg></svg>".getBytes();

        assertError(ErrorCode.IMAGE_INVALID_TYPE, () -> storage.store(ImageCategory.POST, file("a.gif", "image/gif", gif)));
        // 이름·형식 값을 jpg라고 속여도 내용이 아니면 거절
        assertError(ErrorCode.IMAGE_INVALID_TYPE, () -> storage.store(ImageCategory.POST, file("a.jpg", "image/jpeg", text)));
    }

    @Test
    void 오_MB를_넘으면_IMAGE_TOO_LARGE_딱_5MB는_된다() {
        byte[] exact = Arrays.copyOf(JPG, (int) ImageStorage.MAX_BYTES);
        byte[] over = Arrays.copyOf(JPG, (int) ImageStorage.MAX_BYTES + 1);

        storage.store(ImageCategory.POST, file("ok.jpg", "image/jpeg", exact));
        assertError(ErrorCode.IMAGE_TOO_LARGE, () -> storage.store(ImageCategory.POST, file("big.jpg", "image/jpeg", over)));
    }

    @Test
    void 빈_파일은_INVALID_INPUT() {
        assertError(ErrorCode.INVALID_INPUT, () -> storage.store(ImageCategory.POST, file("a.jpg", "image/jpeg", new byte[0])));
    }

    @Test
    void 있는지는_종류까지_맞아야_하고_우리_주소만_본다() {
        String url = storage.store(ImageCategory.POST, file("a.jpg", "image/jpeg", JPG));

        assertTrue(storage.exists(ImageCategory.POST, url));
        assertFalse(storage.exists(ImageCategory.PROFILE, url)); // 다른 종류
        assertFalse(storage.exists(ImageCategory.POST, url.replace("post", "profile")));
        assertFalse(storage.exists(ImageCategory.POST, "https://example.com/a.jpg"));
        assertFalse(storage.exists(ImageCategory.POST, "/api/images/post/../../secret.jpg"));
        assertFalse(storage.exists(ImageCategory.POST, null));
    }

    @Test
    void 읽기는_우리가_지은_이름만() {
        String url = storage.store(ImageCategory.POST, file("a.png", "image/png", PNG));
        String name = url.substring(url.lastIndexOf('/') + 1);

        assertEquals(MediaType.IMAGE_PNG, storage.load(ImageCategory.POST, name).orElseThrow().mediaType());
        assertTrue(storage.load(ImageCategory.POST, "../a.png").isEmpty());
        assertTrue(storage.load(ImageCategory.PROFILE, name).isEmpty());
    }

    @Test
    void 지우기는_우리_주소만_없어도_조용히() {
        String url = storage.store(ImageCategory.POST, file("a.jpg", "image/jpeg", JPG));

        storage.delete(url);
        assertFalse(Files.exists(pathOf(url)));
        storage.delete(url); // 이미 없음
        storage.delete("https://example.com/a.jpg");
        storage.delete(null);
    }

    @Test
    void 트랜잭션_안에서는_성공한_뒤에만_지운다() {
        String url = storage.store(ImageCategory.POST, file("a.jpg", "image/jpeg", JPG));
        TransactionSynchronizationManager.initSynchronization();
        try {
            storage.deleteAfterCommit(url);
            assertTrue(Files.exists(pathOf(url))); // 아직 안 지움

            // 되돌려지면(rollback) 그대로
            for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
                s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            assertTrue(Files.exists(pathOf(url)));

            // 성공하면 지움
            for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
                s.afterCommit();
            }
            assertFalse(Files.exists(pathOf(url)));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void 저장_폴더를_비워_두면_기본_폴더() {
        // UPLOAD_DIR= 처럼 빈 값이면 ./uploads (예외 없이 만들어짐)
        new LocalImageStorage(" ");
    }

    private static void assertError(ErrorCode code, Runnable action) {
        BusinessException e = assertThrows(BusinessException.class, action::run);
        assertEquals(code, e.getErrorCode());
    }
}
