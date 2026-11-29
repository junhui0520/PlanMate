package com.planmate.community.controller;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.PageResponse;
import com.planmate.community.dto.PostDetailResponse;
import com.planmate.community.dto.PostListResponse;
import com.planmate.community.dto.PostSearchRequest;
import com.planmate.community.service.PublicPostQueryService;

/**
 * PUB-03·04 공개 목록·상세 주소 확인 (contracts/community.yaml). 서비스는 가짜로 둔다.
 */
@WebMvcTest(PublicPostController.class)
class PublicPostControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PublicPostQueryService queryService;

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
    void 로그인하지_않으면_막힌다_A가_비회원_GET을_열기_전() throws Exception {
        mockMvc.perform(get("/api/community/posts")).andExpect(status().isUnauthorized());
    }
}
