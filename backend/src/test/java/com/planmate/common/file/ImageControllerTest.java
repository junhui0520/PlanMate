package com.planmate.common.file;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.config.WebConfig;
import com.planmate.common.exception.GlobalExceptionHandler;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.SecurityConfig;
import com.planmate.common.security.SecurityErrorHandler;

/**
 * 사진 올리기·보기 주소 (common/file, contracts/image.yaml). 저장소는 가짜.
 * 실제 SecurityConfig를 불러 사진 보기 GET이 비회원에게 열렸는지까지 확인한다.
 */
@WebMvcTest(ImageController.class)
@Import({SecurityConfig.class, SecurityErrorHandler.class, WebConfig.class, GlobalExceptionHandler.class})
class ImageControllerTest {

    private static final String NAME = "11111111-1111-1111-1111-111111111111.jpg";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ImageStorage imageStorage;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    private static MockMultipartFile jpg() {
        return new MockMultipartFile("file", "a.jpg", "image/jpeg", LocalImageStorageTest.JPG);
    }

    @Test
    @WithMockUser
    void 올리면_사진_주소를_준다() throws Exception {
        given(imageStorage.store(any(), any())).willReturn("/api/images/post/" + NAME);

        mockMvc.perform(multipart("/api/images").file(jpg()).param("category", "post").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.imageUrl").value("/api/images/post/" + NAME));
        verify(imageStorage).store(org.mockito.ArgumentMatchers.eq(ImageCategory.POST), any());
        verify(accountStatusChecker).requireLoginMemberId();
    }

    @Test
    @WithMockUser
    void 형식이_틀리면_저장소_오류를_그대로_준다() throws Exception {
        given(imageStorage.store(any(), any())).willThrow(new BusinessException(ErrorCode.IMAGE_INVALID_TYPE));

        mockMvc.perform(multipart("/api/images").file(jpg()).param("category", "post").with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("IMAGE_INVALID_TYPE"))
                .andExpect(jsonPath("$.message").value("jpg·png·webp 사진만 올릴 수 있어요."));
    }

    @Test
    @WithMockUser
    void 종류가_없거나_틀리면_INVALID_INPUT() throws Exception {
        mockMvc.perform(multipart("/api/images").file(jpg()).param("category", "trip").with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        mockMvc.perform(multipart("/api/images").param("category", "post").with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        verify(imageStorage, never()).store(any(), any());
    }

    @Test
    void 비회원은_올릴_수_없다() throws Exception {
        mockMvc.perform(multipart("/api/images").file(jpg()).param("category", "post").with(csrf()))
                .andExpect(status().isUnauthorized());
        verify(imageStorage, never()).store(any(), any());
    }

    @Test
    void 사진_보기는_비회원도_되고_오래_캐시() throws Exception {
        given(imageStorage.load(ImageCategory.POST, NAME)).willReturn(Optional.of(
                new ImageStorage.StoredImage(new ByteArrayResource(LocalImageStorageTest.JPG), MediaType.IMAGE_JPEG)));

        mockMvc.perform(get("/api/images/post/" + NAME))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_JPEG))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("max-age=2592000")));
    }

    @Test
    void 없는_사진은_404() throws Exception {
        given(imageStorage.load(ImageCategory.POST, NAME)).willReturn(Optional.empty());

        mockMvc.perform(get("/api/images/post/" + NAME)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/images/trip/" + NAME)).andExpect(status().isNotFound());
    }
}
