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

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.response.PageResponse;
import com.planmate.community.dto.CommentRequest;
import com.planmate.community.dto.CommentResponse;
import com.planmate.community.service.PostCommentService;

/**
 * PUB-08 공개 댓글 주소 확인 (contracts/community.yaml). 서비스는 가짜로 둔다.
 */
@WebMvcTest(PostCommentController.class)
class PostCommentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PostCommentService commentService;

    private static CommentResponse comment(long id, String content) {
        return new CommentResponse(id, content, null, LocalDateTime.of(2026, 11, 27, 14, 5), false, true);
    }

    @Test
    @WithMockUser
    void 댓글_목록() throws Exception {
        given(commentService.getComments(100L, null, null)).willReturn(
                new PageResponse<>(List.of(comment(3, "<b>글자 그대로</b>")), 0, 20, 1, 1, false));

        mockMvc.perform(get("/api/community/posts/100/comments"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].content").value("<b>글자 그대로</b>"))
                .andExpect(jsonPath("$.data.content[0].mine").value(true))
                .andExpect(jsonPath("$.data.size").value(20));
    }

    @Test
    @WithMockUser
    void 댓글_작성() throws Exception {
        given(commentService.write(eq(100L), any(CommentRequest.class))).willReturn(comment(55, "저도 다녀왔어요"));

        mockMvc.perform(post("/api/community/posts/100/comments").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"저도 다녀왔어요\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.commentId").value(55));
    }

    @Test
    @WithMockUser
    void 십초_안에_또_쓰면_429와_남은_초() throws Exception {
        given(commentService.write(eq(100L), any(CommentRequest.class)))
                .willThrow(new BusinessException(ErrorCode.COMMENT_TOO_FAST, Duration.ofSeconds(7)));

        mockMvc.perform(post("/api/community/posts/100/comments").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"또\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "7"))
                .andExpect(jsonPath("$.message").value("잠시 후 다시 등록해 주세요."));
    }

    @Test
    @WithMockUser
    void 빈_내용은_400_서비스는_안_부름() throws Exception {
        mockMvc.perform(post("/api/community/posts/100/comments").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\" \"}"))
                .andExpect(status().isBadRequest());
        verify(commentService, never()).write(any(), any());
    }

    @Test
    @WithMockUser
    void 수정과_남의_댓글() throws Exception {
        given(commentService.edit(eq(3L), any(CommentRequest.class))).willReturn(comment(3, "고침"));
        given(commentService.edit(eq(8L), any(CommentRequest.class))).willThrow(new BusinessException(ErrorCode.COMMENT_EDIT_FORBIDDEN));

        mockMvc.perform(put("/api/community/comments/3").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"고침\"}"))
                .andExpect(jsonPath("$.data.content").value("고침"));
        mockMvc.perform(put("/api/community/comments/8").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"바꿈\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("내가 쓴 댓글만 고칠 수 있어요."));
    }

    @Test
    @WithMockUser
    void 삭제는_data_없음() throws Exception {
        mockMvc.perform(delete("/api/community/comments/3").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
        verify(commentService).delete(3L);
    }
}
