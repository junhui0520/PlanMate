package com.planmate.community.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.PageResponse;
import com.planmate.community.dto.CityOptionResponse;
import com.planmate.community.dto.MyPostResponse;
import com.planmate.community.dto.PostCreateRequest;
import com.planmate.community.dto.PostCreateResponse;
import com.planmate.community.dto.PostDetailResponse;
import com.planmate.community.dto.PostImageAction;
import com.planmate.community.dto.PostListResponse;
import com.planmate.community.dto.PostSearchRequest;
import com.planmate.community.dto.PostShareStatusResponse;
import com.planmate.community.dto.PostUpdateRequest;
import com.planmate.community.service.PostImageService;
import com.planmate.community.service.PublicPostQueryService;
import com.planmate.community.service.PublicPostService;

/**
 * PUB-01~04 공유·게시·비공개·목록·상세 주소 확인 (contracts/community.yaml). 서비스는 가짜로 둔다.
 */
@WebMvcTest(PublicPostController.class)
class PublicPostControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PublicPostQueryService queryService;

    @MockitoBean
    private PublicPostService postService;

    @MockitoBean
    private PostImageService imageService;

    private static final MockMultipartFile PNG = new MockMultipartFile("image", "a.png", "image/png", new byte[] {1, 2, 3});

    private static final LocalDateTime AT = LocalDateTime.of(2026, 11, 20, 10, 0);

    private static PostDetailResponse detail(String title) {
        return new PostDetailResponse(100L, title, "소개", null, null, null, null, null, 12, AT, null,
                new PostDetailResponse.Viewer(true, true, false, false, true), List.of());
    }

    @Test
    @WithMockUser
    void 목록은_검색_조건을_넘기고_PageResponse로_준다() throws Exception {
        given(queryService.getPublicPosts(new PostSearchRequest("LIKES", "도쿄", 1L, 4, 21L, 2))).willReturn(new PageResponse<>(
                List.of(new PostListResponse(20L, "도쿄 여행", null, null, null, null, 30, AT, null)), 2, 10, 24, 3, true));

        mockMvc.perform(get("/api/community/posts").param("sort", "LIKES").param("q", "도쿄").param("cityId", "1")
                        .param("days", "4").param("after", "21").param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].postId").value(20))
                .andExpect(jsonPath("$.data.content[0].likeCount").value(30))
                .andExpect(jsonPath("$.data.totalElements").value(24))
                .andExpect(jsonPath("$.data.hasNext").value(true))
                .andExpect(jsonPath("$.data.page").value(2));
    }

    @Test
    @WithMockUser
    void 목록_일수가_숫자가_아니면_400() throws Exception {
        mockMvc.perform(get("/api/community/posts").param("days", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
    }

    @Test
    @WithMockUser
    void 상세와_볼_수_없는_게시물() throws Exception {
        given(queryService.getPublicPostDetail(100L)).willReturn(detail("도쿄 3박 4일"));
        given(queryService.getPublicPostDetail(1L)).willThrow(new BusinessException(ErrorCode.PUBLIC_POST_NOT_VISIBLE));

        mockMvc.perform(get("/api/community/posts/100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("도쿄 3박 4일"))
                .andExpect(jsonPath("$.data.viewer.mine").value(true))
                .andExpect(jsonPath("$.data.schedule").isArray());
        mockMvc.perform(get("/api/community/posts/1"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("볼 수 없는 게시물이에요."));
    }

    @Test
    @WithMockUser
    void 공유_상태() throws Exception {
        given(postService.getShareStatus(2L)).willReturn(
                new PostShareStatusResponse(PostShareStatusResponse.Status.PRIVATE, 901L, "부산 겨울 바다", "광안리"));

        mockMvc.perform(get("/api/trips/2/post"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PRIVATE"))
                .andExpect(jsonPath("$.data.title").value("부산 겨울 바다"));
    }

    @Test
    @WithMockUser
    void 게시는_글과_사진을_multipart로_한_번에_받는다() throws Exception {
        given(postService.publish(eq(1L), any(PostCreateRequest.class), any())).willReturn(new PostCreateResponse(7L));

        mockMvc.perform(multipart("/api/trips/1/post").file(PNG).with(csrf())
                        .param("requestKey", "k-1").param("title", "도쿄 여행").param("intro", "첫 줄\n둘째 줄")
                        .param("imageAction", "REPLACE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.postId").value(7));
        verify(postService).publish(eq(1L), eq(new PostCreateRequest("k-1", "도쿄 여행", "첫 줄\n둘째 줄", PostImageAction.REPLACE)), eq(PNG));
    }

    @Test
    @WithMockUser
    void 사진_없이_게시하면_파일은_null() throws Exception {
        given(postService.publish(eq(1L), any(PostCreateRequest.class), any())).willReturn(new PostCreateResponse(7L));

        mockMvc.perform(multipart("/api/trips/1/post").with(csrf()).param("requestKey", "k-1").param("title", "도쿄"))
                .andExpect(status().isOk());
        verify(postService).publish(eq(1L), eq(new PostCreateRequest("k-1", "도쿄", null, null)), eq(null));
    }

    @Test
    @WithMockUser
    void 사진_처리_값이_틀리면_400_서비스는_안_부름() throws Exception {
        mockMvc.perform(multipart("/api/trips/1/post").with(csrf()).param("title", "도쿄").param("imageAction", "CHANGE"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        verify(postService, never()).publish(any(), any(), any());
    }

    @Test
    @WithMockUser
    void 게시를_JSON으로_보내면_400() throws Exception {
        mockMvc.perform(post("/api/trips/1/post").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requestKey\":\"k-1\",\"title\":\"도쿄\"}"))
                .andExpect(status().is4xxClientError());
        verify(postService, never()).publish(any(), any(), any());
    }

    @Test
    @WithMockUser
    void 게시_제목이_비면_기능정의서_문구로_400_서비스는_안_부름() throws Exception {
        mockMvc.perform(multipart("/api/trips/1/post").with(csrf()).param("requestKey", "k-1").param("title", "  "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.data.fieldErrors[0].message").value("공개용 제목을 입력해 주세요."));
        verify(postService, never()).publish(any(), any(), any());
    }

    @Test
    @WithMockUser
    void 이미_공개한_여행이면_409() throws Exception {
        given(postService.publish(eq(1L), any(PostCreateRequest.class), any())).willThrow(new BusinessException(ErrorCode.POST_ALREADY_PUBLIC));

        mockMvc.perform(multipart("/api/trips/1/post").with(csrf()).param("requestKey", "k-1").param("title", "도쿄"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("이미 공개한 여행이에요."));
    }

    @Test
    @WithMockUser
    void 내_게시글_목록() throws Exception {
        given(postService.getMyPosts(null, null)).willReturn(new PageResponse<>(List.of(new MyPostResponse(100L, 1L, "도쿄",
                PostShareStatusResponse.Status.PUBLIC, AT, null, 12, 3L, true)), 0, 10, 1, 1, false));

        mockMvc.perform(get("/api/community/my-posts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].status").value("PUBLIC"))
                .andExpect(jsonPath("$.data.content[0].commentCount").value(3));
    }

    @Test
    @WithMockUser
    void 제목_소개_수정은_고친_뒤의_상세를_준다() throws Exception {
        given(postService.updateInfo(eq(100L), any(PostUpdateRequest.class), any())).willReturn(detail("고친 제목"));

        mockMvc.perform(multipart(HttpMethod.PUT, "/api/community/posts/100/info").file(PNG).with(csrf())
                        .param("title", "고친 제목").param("imageAction", "REPLACE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("고친 제목"));
        verify(postService).updateInfo(eq(100L), eq(new PostUpdateRequest("고친 제목", null, PostImageAction.REPLACE)), eq(PNG));
    }

    @Test
    @WithMockUser
    void 수정에서_사진을_빼면_REMOVE_파일_없음() throws Exception {
        given(postService.updateInfo(eq(100L), any(PostUpdateRequest.class), any())).willReturn(detail("제목"));

        mockMvc.perform(multipart(HttpMethod.PUT, "/api/community/posts/100/info").with(csrf())
                        .param("title", "제목").param("intro", "소개").param("imageAction", "REMOVE"))
                .andExpect(status().isOk());
        verify(postService).updateInfo(eq(100L), eq(new PostUpdateRequest("제목", "소개", PostImageAction.REMOVE)), eq(null));
    }

    @Test
    @WithMockUser
    void 공개_게시물_사진은_형식대로_주고_브라우저에만_1시간_캐시() throws Exception {
        given(imageService.load(100L)).willReturn(new PostImageService.PostImage(new byte[] {9, 8}, "image/webp", true));

        mockMvc.perform(get("/api/community/posts/100/image").param("v", "20261206101010000"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/webp"))
                .andExpect(header().string("Cache-Control", "max-age=3600, private"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(content().bytes(new byte[] {9, 8}));
    }

    @Test
    @WithMockUser
    void 숨긴_게시물_사진을_작성자_관리자가_볼_때는_저장하지_않게() throws Exception {
        given(imageService.load(100L)).willReturn(new PostImageService.PostImage(new byte[] {1}, "image/png", false));

        mockMvc.perform(get("/api/community/posts/100/image"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    @WithMockUser
    void 볼_수_없는_게시물_사진은_404() throws Exception {
        given(imageService.load(100L)).willThrow(new BusinessException(ErrorCode.PUBLIC_POST_NOT_VISIBLE));

        mockMvc.perform(get("/api/community/posts/100/image"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("볼 수 없는 게시물이에요."));
    }

    @Test
    @WithMockUser
    void 비공개_전환은_data_없음() throws Exception {
        mockMvc.perform(patch("/api/community/posts/100/private").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isEmpty());
        verify(postService).makePrivate(100L);
    }

    @Test
    @WithMockUser
    void 게시글_삭제는_data_없음_CSRF_없으면_막힘() throws Exception {
        mockMvc.perform(delete("/api/community/posts/100").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isEmpty());
        verify(postService).delete(100L);

        mockMvc.perform(delete("/api/community/posts/101")).andExpect(status().isForbidden());
        verify(postService, never()).delete(101L);
    }

    @Test
    void 로그인하지_않으면_막힌다_A가_비회원_GET을_열기_전() throws Exception {
        mockMvc.perform(get("/api/community/posts")).andExpect(status().isUnauthorized());
    }

    @Test
    @WithMockUser
    void CSRF가_없으면_게시를_막는다() throws Exception {
        mockMvc.perform(multipart("/api/trips/1/post").param("requestKey", "k-1").param("title", "도쿄"))
                .andExpect(status().isForbidden());
        verify(postService, never()).publish(any(), any(), any());
    }

    @Test
    @WithMockUser
    void 도시_목록은_가나다순_그대로_준다() throws Exception {
        given(queryService.getCityOptions()).willReturn(List.of(new CityOptionResponse(3L, "강릉"), new CityOptionResponse(4L, "경주")));

        mockMvc.perform(get("/api/community/cities"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].cityId").value(3))
                .andExpect(jsonPath("$.data[0].name").value("강릉"))
                .andExpect(jsonPath("$.data[1].name").value("경주"));
    }
}
