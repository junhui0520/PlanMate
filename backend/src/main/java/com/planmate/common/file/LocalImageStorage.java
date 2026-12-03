package com.planmate.common.file;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;

import lombok.extern.slf4j.Slf4j;

/**
 * 서버 폴더에 사진을 저장한다 (ImageStorage 구현, 12/04).
 * 폴더: ${planmate.upload.dir}/images/{종류}/ (기본 ./uploads, git에 올리지 않음). 이름: UUID + 확장자(형식에서 정함).
 * 파일 이름·확장자는 올린 사람이 준 값을 쓰지 않는다(겹침·경로 조작 방지).
 */
@Slf4j
@Component
public class LocalImageStorage implements ImageStorage {

    static final String URL_PREFIX = "/api/images/";
    // 우리가 지은 이름만 받는다: UUID.jpg / .png / .webp
    private static final Pattern FILE_NAME = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.(jpg|png|webp)");
    private static final Pattern IMAGE_URL = Pattern.compile("/api/images/([a-z]+)/([^/]+)");

    private final Path root;

    public LocalImageStorage(@Value("${planmate.upload.dir:./uploads}") String uploadDir) {
        // 환경 변수를 비워 두면(UPLOAD_DIR=) 기본 폴더 ./uploads
        String dir = uploadDir == null || uploadDir.isBlank() ? "./uploads" : uploadDir.trim();
        this.root = Path.of(dir).toAbsolutePath().normalize().resolve("images");
    }

    @Override
    public String store(ImageCategory category, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        if (file.getSize() > MAX_BYTES) {
            throw new BusinessException(ErrorCode.IMAGE_TOO_LARGE);
        }
        String ext = detectExtension(file);
        String fileName = UUID.randomUUID() + "." + ext;
        Path dir = root.resolve(category.folder());
        try (InputStream in = file.getInputStream()) {
            Files.createDirectories(dir);
            Files.copy(in, dir.resolve(fileName), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("사진 저장 실패", e);
        }
        return URL_PREFIX + category.folder() + "/" + fileName;
    }

    @Override
    public boolean exists(ImageCategory category, String imageUrl) {
        return pathOf(imageUrl).filter(p -> p.getParent().equals(root.resolve(category.folder())))
                .map(Files::isRegularFile).orElse(false);
    }

    @Override
    public Optional<StoredImage> load(ImageCategory category, String fileName) {
        if (fileName == null || !FILE_NAME.matcher(fileName).matches()) return Optional.empty();
        Path path = root.resolve(category.folder()).resolve(fileName);
        if (!Files.isRegularFile(path)) return Optional.empty();
        return Optional.of(new StoredImage(new FileSystemResource(path), mediaTypeOf(fileName)));
    }

    @Override
    public void delete(String imageUrl) {
        pathOf(imageUrl).ifPresent(path -> {
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                // 파일을 못 지워도 원래 동작(저장)은 이미 끝났다. 남은 파일은 나중에 정리 (주소·이름은 로그에 남기지 않음)
                log.warn("사진 파일 삭제 실패: {}", e.getClass().getSimpleName());
            }
        });
    }

    // "/api/images/post/<이름>" → 실제 파일 경로 (우리 형식이 아니면 empty)
    private Optional<Path> pathOf(String imageUrl) {
        if (imageUrl == null) return Optional.empty();
        Matcher m = IMAGE_URL.matcher(imageUrl);
        if (!m.matches() || !FILE_NAME.matcher(m.group(2)).matches()) return Optional.empty();
        return ImageCategory.fromFolder(m.group(1))
                .filter(c -> c.folder().equals(m.group(1)))
                .map(c -> root.resolve(c.folder()).resolve(m.group(2)));
    }

    // 파일 앞부분 내용으로 형식 판정 (이름·Content-Type은 믿지 않음)
    private static String detectExtension(MultipartFile file) {
        byte[] head = new byte[12];
        int read;
        try (InputStream in = file.getInputStream()) {
            read = in.readNBytes(head, 0, head.length);
        } catch (IOException e) {
            throw new UncheckedIOException("사진 읽기 실패", e);
        }
        if (read >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF) {
            return "jpg";
        }
        if (read >= 8 && Arrays.equals(Arrays.copyOf(head, 8),
                new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'})) {
            return "png";
        }
        if (read >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') {
            return "webp";
        }
        throw new BusinessException(ErrorCode.IMAGE_INVALID_TYPE);
    }

    private static MediaType mediaTypeOf(String fileName) {
        if (fileName.endsWith(".png")) return MediaType.IMAGE_PNG;
        if (fileName.endsWith(".webp")) return MediaType.parseMediaType("image/webp");
        return MediaType.IMAGE_JPEG;
    }
}
