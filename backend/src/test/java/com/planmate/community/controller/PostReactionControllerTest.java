package com.planmate.community.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import com.planmate.community.dto.BookmarkResponse;
import com.planmate.community.dto.LikeResponse;
import com.planmate.community.dto.MyBookmarkResponse;
import com.planmate.community.service.PostBookmarkService;
import com.planmate.community.service.PostLikeService;

/**
 * PUB-05 좋아요·PUB-06 북마크 주소 확인 (contracts/community.yaml). 서비스는 가짜로 둔다.
 */
@WebMvcTest(PostReactionController.class)
class PostReactionControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PostLikeService likeService;

    @MockitoBean
    private PostBookmarkService bookmarkService;

    @Test
    @WithMockUser
    void 좋아요와_취소() throws Exception {
        given(likeService.like(100L)).willReturn(new LikeResponse(true, 13));
        given(likeService.unlike(100L)).willReturn(new LikeResponse(false, 12));

        mockMvc.perform(put("/api/community/posts/100/like").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.liked").value(true))
                .andExpect(jsonPath("$.data.likeCount").value(13));
        mockMvc.perform(delete("/api/community/posts/100/like").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.liked").value(false));
    }

    @Test
    @WithMockUser
    void 이용_제한이면_좋아요_문구로_403() throws Exception {
        given(likeService.like(100L)).willThrow(new BusinessException(ErrorCode.LIKE_RESTRICTED));

        mockMvc.perform(put("/api/community/posts/100/like").with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("이용 제한 중에는 좋아요를 누를 수 없어요."));
    }

    @Test
    @WithMockUser
    void 북마크_저장_해제와_200개_초과() throws Exception {
        given(bookmarkService.bookmark(100L)).willReturn(new BookmarkResponse(true));
        given(bookmarkService.unbookmark(100L)).willReturn(new BookmarkResponse(false));
        given(bookmarkService.bookmark(99L)).willThrow(new BusinessException(ErrorCode.BOOKMARK_LIMIT_EXCEEDED));

        mockMvc.perform(put("/api/community/posts/100/bookmark").with(csrf()))
                .andExpect(jsonPath("$.data.bookmarked").value(true));
        mockMvc.perform(delete("/api/community/posts/100/bookmark").with(csrf()))
                .andExpect(jsonPath("$.data.bookmarked").value(false));
        mockMvc.perform(put("/api/community/posts/99/bookmark").with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("북마크는 최대 200개까지 담을 수 있어요."));
    }

    @Test
    @WithMockUser
    void 내_북마크_목록() throws Exception {
        given(bookmarkService.getMyBookmarks(81L, 1)).willReturn(new PageResponse<>(List.of(
                new MyBookmarkResponse(80L, 501L, false, null, LocalDateTime.of(2026, 11, 25, 9, 0))), 1, 20, 25, 2, false));

        mockMvc.perform(get("/api/community/bookmarks").param("after", "81").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].visible").value(false))
                .andExpect(jsonPath("$.data.content[0].post").isEmpty())
                .andExpect(jsonPath("$.data.size").value(20));
    }

    @Test
    void 로그인하지_않으면_막힌다() throws Exception {
        mockMvc.perform(get("/api/community/bookmarks")).andExpect(status().isUnauthorized());
    }
}
