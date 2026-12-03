package com.planmate.common.file;

import java.time.Duration;

import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;

import lombok.RequiredArgsConstructor;

/**
 * 사진 올리기·보기 (공통, 12/04). 약속: contracts/image.yaml
 * - POST /api/images (로그인 필요): 사진 1장을 저장하고 주소를 돌려준다. 아직 어디에도 연결되지 않은 상태.
 *   각 기능이 저장 요청에 이 주소를 넣으면 그때 연결된다(게시글 PUB-01-01·02-05, 프로필 ACC-05-01).
 * - GET /api/images/{종류}/{파일 이름} (비회원 가능, SecurityConfig): 사진 내용. 이름이 바뀌지 않으므로 오래 캐시.
 * TODO(공통): 올리고 어디에도 연결하지 않은 사진 정리 작업은 아직 없음
 */
@RestController
@RequiredArgsConstructor
public class ImageController {

    private final ImageStorage imageStorage;
    private final AccountStatusChecker accountStatusChecker;

    @PostMapping("/api/images")
    public ApiResponse<ImageUploadResponse> upload(@RequestParam("file") MultipartFile file,
                                                   @RequestParam("category") String category) {
        accountStatusChecker.requireLoginMemberId();
        ImageCategory type = ImageCategory.fromFolder(category)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INPUT));
        return ApiResponse.ok(new ImageUploadResponse(imageStorage.store(type, file)));
    }

    @GetMapping("/api/images/{category}/{fileName}")
    public ResponseEntity<Resource> view(@PathVariable String category, @PathVariable String fileName) {
        return ImageCategory.fromFolder(category)
                .filter(c -> c.folder().equals(category))
                .flatMap(c -> imageStorage.load(c, fileName))
                .map(img -> ResponseEntity.ok()
                        .contentType(img.mediaType())
                        .cacheControl(CacheControl.maxAge(Duration.ofDays(30)).cachePublic())
                        .header("X-Content-Type-Options", "nosniff")
                        .body(img.resource()))
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
    }
}
