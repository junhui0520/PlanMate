package com.planmate.community.controller;

import java.time.Duration;
import java.util.List;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.planmate.common.response.ApiResponse;
import com.planmate.common.response.PageResponse;
import com.planmate.community.dto.MyPostResponse;
import com.planmate.community.dto.CityOptionResponse;
import com.planmate.community.dto.PostCreateRequest;
import com.planmate.community.dto.PostCreateResponse;
import com.planmate.community.dto.PostDetailResponse;
import com.planmate.community.dto.PostListResponse;
import com.planmate.community.dto.PostPreviewResponse;
import com.planmate.community.dto.PostSearchRequest;
import com.planmate.community.dto.PostShareStatusResponse;
import com.planmate.community.dto.PostUpdateRequest;
import com.planmate.community.service.PostImageService;
import com.planmate.community.service.PublicPostQueryService;
import com.planmate.community.service.PublicPostService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * 공유·게시·비공개·목록·상세 요청 받기 (PUB-01~04). 약속: contracts/community.yaml
 * 로그인·권한·규칙 검사는 서비스가 한다.
 * 목록·상세·사진 GET은 비회원도 부른다(A SecurityConfig에서 허용). 그 밖의 주소는 로그인 필요.
 * 게시·수정은 multipart/form-data: 글 칸(title·intro·requestKey·imageAction) + 사진 파일 image(선택) (12/06 조장 결정).
 */
@RestController
@RequiredArgsConstructor
public class PublicPostController {

    private final PublicPostQueryService publicPostQueryService;
    private final PublicPostService publicPostService;
    private final PostImageService postImageService;

    // PUB-03-01·02·03 공개 여행 목록·검색·정렬 (10개씩, 마지막 카드 기준 이어 받기)
    @GetMapping("/api/community/posts")
    public ApiResponse<PageResponse<PostListResponse>> getPublicPosts(
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Long cityId,
            @RequestParam(required = false) Integer days,
            @RequestParam(required = false) Long after,
            @RequestParam(required = false) Integer page) {
        return ApiResponse.ok(publicPostQueryService.getPublicPosts(new PostSearchRequest(sort, q, cityId, days, after, page)));
    }

    // PUB-03-02 [도시 ▼] 목록: 지금 공개 중인 게시물의 도시만, 가나다순
    // 비회원 가능 (SecurityConfig 허용, #137)
    @GetMapping("/api/community/cities")
    public ApiResponse<List<CityOptionResponse>> getCityOptions() {
        return ApiResponse.ok(publicPostQueryService.getCityOptions());
    }

    // PUB-04-01·03 공개 여행 상세
    @GetMapping("/api/community/posts/{postId}")
    public ApiResponse<PostDetailResponse> getPublicPostDetail(@PathVariable Long postId) {
        return ApiResponse.ok(publicPostQueryService.getPublicPostDetail(postId));
    }

    // PUB-03-01·04-01 게시글 대표 사진 (DB). 공개 게시물은 누구나, 비공개·관리자 비공개면 작성자·관리자만 (12/06)
    // 주소의 ?v=는 사진을 바꿀 때마다 달라져서 캐시는 브라우저에만 1시간. 숨긴 게시물 사진은 저장하지 않게 한다
    @GetMapping("/api/community/posts/{postId}/image")
    public ResponseEntity<byte[]> getPostImage(@PathVariable Long postId) {
        PostImageService.PostImage image = postImageService.load(postId);
        CacheControl cache = image.openToAll() ? CacheControl.maxAge(Duration.ofHours(1)).cachePrivate() : CacheControl.noStore();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.contentType()))
                .cacheControl(cache)
                .header("X-Content-Type-Options", "nosniff")
                .body(image.data());
    }

    // PUB-01-01 공유하기 상태 (버튼·입력 칸)
    @GetMapping("/api/trips/{tripId}/post")
    public ApiResponse<PostShareStatusResponse> getShareStatus(@PathVariable Long tripId) {
        return ApiResponse.ok(publicPostService.getShareStatus(tripId));
    }

    // PUB-01-02 공개 미리보기
    @GetMapping("/api/trips/{tripId}/post-preview")
    public ApiResponse<PostPreviewResponse> getPreview(@PathVariable Long tripId) {
        return ApiResponse.ok(publicPostService.getPreview(tripId));
    }

    // PUB-01-03 게시 (글 + 사진 파일 한 번에)
    @PostMapping(value = "/api/trips/{tripId}/post", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<PostCreateResponse> publish(@PathVariable Long tripId, @Valid @ModelAttribute PostCreateRequest request,
                                                   @RequestPart(value = "image", required = false) MultipartFile image) {
        return ApiResponse.ok(publicPostService.publish(tripId, request, image));
    }

    // PUB-02-04 내 게시글 (10개씩)
    @GetMapping("/api/community/my-posts")
    public ApiResponse<PageResponse<MyPostResponse>> getMyPosts(
            @RequestParam(required = false) Long after,
            @RequestParam(required = false) Integer page) {
        return ApiResponse.ok(publicPostService.getMyPosts(after, page));
    }

    // PUB-02-05 공개용 제목·소개 수정 (응답은 고친 뒤의 공개 상세)
    // 글 + 사진 파일 한 번에, 사진은 imageAction으로 그대로·바꾸기·빼기
    @PutMapping(value = "/api/community/posts/{postId}/info", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<PostDetailResponse> updateInfo(@PathVariable Long postId, @Valid @ModelAttribute PostUpdateRequest request,
                                                      @RequestPart(value = "image", required = false) MultipartFile image) {
        return ApiResponse.ok(publicPostService.updateInfo(postId, request, image));
    }

    // PUB-02-02 비공개 전환 (응답 data 없음)
    @PatchMapping("/api/community/posts/{postId}/private")
    public ApiResponse<Void> makePrivate(@PathVariable Long postId) {
        publicPostService.makePrivate(postId);
        return ApiResponse.ok();
    }

    // PUB-02-06 내 게시글 삭제. 작성자 본인만, 되돌릴 수 없음 (응답 data 없음)
    @DeleteMapping("/api/community/posts/{postId}")
    public ApiResponse<Void> deletePost(@PathVariable Long postId) {
        publicPostService.delete(postId);
        return ApiResponse.ok();
    }
}
