package com.planmate.member.controller;

import com.planmate.admin.entity.MemberRestriction;
import com.planmate.admin.service.MemberRestrictionService;
import com.planmate.common.config.WebConfig;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.exception.GlobalExceptionHandler;
import com.planmate.common.file.ImageFileChecker;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.SecurityConfig;
import com.planmate.common.security.SecurityErrorHandler;
import com.planmate.member.dto.HomeAddressRequest;
import com.planmate.member.dto.HomeAddressResponse;
import com.planmate.member.dto.MyInfoResponse;
import com.planmate.member.dto.MyRestrictionResponse;
import com.planmate.member.dto.ProfileUpdateRequest;
import com.planmate.member.service.HomeAddressLocator;
import com.planmate.member.service.HomeAddressService;
import com.planmate.member.service.MemberService;
import com.planmate.member.service.ProfileImageService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.ResultMatcher;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 내 정보 API (contracts/member.yaml)
 * - ACC-05-01 GET /api/members/me, PATCH /api/members/me/profile, PUT·GET /api/members/me/profile-image
 * - ACC-05-02 GET·PUT /api/members/me/home-address
 * 로그인 없음 401을 보려고 실제 보안 설정을 함께 띄운다.
 */
@WebMvcTest(MemberController.class)
@Import({SecurityConfig.class, SecurityErrorHandler.class, WebConfig.class, GlobalExceptionHandler.class})
class MemberControllerTest {

    private static final Long MEMBER_ID = 7L;
    private static final String IMAGE_URL = "/api/members/me/profile-image?v=20261207010203004";
    private static final byte[] JPG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0, 0x10};

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    @MockitoBean
    private HomeAddressService homeAddressService;

    @MockitoBean
    private HomeAddressLocator homeAddressLocator;

    @MockitoBean
    private MemberService memberService;

    @MockitoBean
    private MemberRestrictionService memberRestrictionService;

    @MockitoBean
    private ProfileImageService profileImageService;

    private static MockMultipartFile jpgPart() {
        return new MockMultipartFile("image", "a.jpg", "image/jpeg", JPG);
    }

    // ===== ADM-01-04 내 이용 제한 (커뮤니티 안내 띠)

    @Test
    @WithMockUser
    void GET_내_이용_제한은_사유와_기간만_주고_관리자_메모는_없다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(memberRestrictionService.findMyActive(MEMBER_ID)).willReturn(Optional.of(new MyRestrictionResponse(31L,
                MemberRestriction.Reason.SPAM, LocalDateTime.of(2026, 11, 9, 14, 0), LocalDateTime.of(2026, 11, 16, 14, 0))));

        mockMvc.perform(get("/api/members/me/restriction"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.restrictionId").value(31))
                .andExpect(jsonPath("$.data.reasonCode").value("SPAM"))
                .andExpect(jsonPath("$.data.startsAt").value("2026-11-09T14:00:00"))
                .andExpect(jsonPath("$.data.endsAt").value("2026-11-16T14:00:00"))
                .andExpect(jsonPath("$.data.adminNote").doesNotExist());
    }

    @Test
    @WithMockUser
    void GET_내_이용_제한이_없으면_data_null() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(memberRestrictionService.findMyActive(MEMBER_ID)).willReturn(Optional.empty());

        mockMvc.perform(get("/api/members/me/restriction"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    // ===== ACC-05-01 내 정보·프로필

    @Test
    @WithMockUser
    void GET_내_정보() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(memberService.findMyInfo(MEMBER_ID))
                .willReturn(new MyInfoResponse("가입시험_01", null, "EMAIL", "user+pm2@example.com"));

        mockMvc.perform(get("/api/members/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("가입시험_01"))
                .andExpect(jsonPath("$.data.profileImageUrl").isEmpty())
                .andExpect(jsonPath("$.data.provider").value("EMAIL"))
                .andExpect(jsonPath("$.data.email").value("user+pm2@example.com"));
    }

    @Test
    @WithMockUser
    void PATCH_보낸_값으로_수정하고_최신_내_정보를_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(memberService.updateProfile(eq(MEMBER_ID), any(ProfileUpdateRequest.class)))
                .willReturn(new MyInfoResponse("가입시험_02", null, "KAKAO", null));

        patchJson("{\"nickname\":\"가입시험_02\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("가입시험_02"))
                .andExpect(jsonPath("$.data.email").isEmpty())
                .andExpect(jsonPath("$.message").isEmpty());

        ArgumentCaptor<ProfileUpdateRequest> sent = ArgumentCaptor.forClass(ProfileUpdateRequest.class);
        verify(memberService).updateProfile(eq(MEMBER_ID), sent.capture());
        assertThat(sent.getValue().nickname()).isEqualTo("가입시험_02");
    }

    @Test
    @WithMockUser
    void PATCH_입력_오류는_400이고_서비스를_부르지_않는다() throws Exception {
        patchJson("{\"nickname\":\"a\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
                .andExpect(fieldMessage("nickname", "닉네임은 한글·영문·숫자·밑줄로 2~12자 입력해 주세요."));
        patchJson("{\"nickname\":\"Admin\"}")
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("nicknameAllowed", "사용할 수 없는 닉네임이에요."));

        verify(memberService, never()).updateProfile(any(), any());
    }

    @Test
    @WithMockUser
    void PATCH_예전_profileImageUrl_칸은_읽지_않아_닉네임_없이_서비스로_간다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(memberService.updateProfile(eq(MEMBER_ID), any(ProfileUpdateRequest.class)))
                .willThrow(new BusinessException(ErrorCode.INVALID_INPUT));

        patchJson("{\"profileImageUrl\":\"/api/images/profile/x.png\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));

        ArgumentCaptor<ProfileUpdateRequest> sent = ArgumentCaptor.forClass(ProfileUpdateRequest.class);
        verify(memberService).updateProfile(eq(MEMBER_ID), sent.capture());
        assertThat(sent.getValue().nickname()).isNull(); // 서비스가 닉네임 없음으로 INVALID_INPUT
    }

    // ===== ACC-05-01 프로필 사진 (DB, 12/07)

    @Test
    @WithMockUser
    void PUT_사진_올리기는_로그인_확인_뒤_검사하고_저장해_내_정보를_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        ImageFileChecker.CheckedImage checked = new ImageFileChecker.CheckedImage(JPG, "image/jpeg");
        given(profileImageService.check(any())).willReturn(checked);
        given(profileImageService.save(MEMBER_ID, checked))
                .willReturn(new MyInfoResponse("가입시험_01", IMAGE_URL, "EMAIL", "user+pm2@example.com"));

        mockMvc.perform(multipart(HttpMethod.PUT, "/api/members/me/profile-image").file(jpgPart()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.profileImageUrl").value(IMAGE_URL))
                .andExpect(jsonPath("$.message").isEmpty());

        InOrder order = inOrder(accountStatusChecker, profileImageService);
        order.verify(accountStatusChecker).requireLoginMemberId();
        order.verify(profileImageService).check(any());
        order.verify(profileImageService).save(MEMBER_ID, checked);
    }

    @Test
    @WithMockUser
    void PUT_검사에_걸리면_서버_문구이고_저장하지_않는다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(profileImageService.check(any())).willThrow(new BusinessException(ErrorCode.IMAGE_INVALID_TYPE));

        mockMvc.perform(multipart(HttpMethod.PUT, "/api/members/me/profile-image").file(jpgPart()).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("IMAGE_INVALID_TYPE"))
                .andExpect(jsonPath("$.message").value("jpg·png·webp 사진만 올릴 수 있어요."));
        verify(profileImageService, never()).save(any(), any());
    }

    @Test
    @WithMockUser
    void PUT_파일_칸이_없으면_INVALID_INPUT() throws Exception {
        mockMvc.perform(multipart(HttpMethod.PUT, "/api/members/me/profile-image").with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
        verify(profileImageService, never()).save(any(), any());
    }

    @Test
    @WithMockUser
    void GET_내_사진은_형식_캐시_nosniff_헤더와_바이트() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(profileImageService.load(MEMBER_ID)).willReturn(new ProfileImageService.ProfileImage(JPG, "image/jpeg"));

        mockMvc.perform(get("/api/members/me/profile-image").param("v", "20261207010203004"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/jpeg"))
                .andExpect(header().string("Cache-Control", "max-age=3600, private"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(content().bytes(JPG));
    }

    @Test
    @WithMockUser
    void GET_사진이_없으면_RESOURCE_NOT_ACCESSIBLE() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(profileImageService.load(MEMBER_ID)).willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        mockMvc.perform(get("/api/members/me/profile-image"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.data.code").value("RESOURCE_NOT_ACCESSIBLE"));
    }

    @Test
    void 로그인_안_하면_사진_올리기와_보기_401() throws Exception {
        mockMvc.perform(multipart(HttpMethod.PUT, "/api/members/me/profile-image").file(jpgPart()).with(csrf()))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/members/me/profile-image")).andExpect(status().isUnauthorized());
        verify(profileImageService, never()).save(any(), any());
        verify(profileImageService, never()).load(any());
    }

    // ===== ACC-05-02 집 주소

    @Test
    @WithMockUser
    void GET_집_주소가_있으면_세_값() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(homeAddressService.find(MEMBER_ID))
                .willReturn(Optional.of(new HomeAddressResponse("04524", "서울 중구 세종대로 110", null)));

        mockMvc.perform(get("/api/members/me/home-address"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.zipCode").value("04524"))
                .andExpect(jsonPath("$.data.address").value("서울 중구 세종대로 110"))
                .andExpect(jsonPath("$.data.addressDetail").isEmpty());
    }

    @Test
    @WithMockUser
    void GET_집_주소가_없으면_data_null() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(homeAddressService.find(MEMBER_ID)).willReturn(Optional.empty());

        mockMvc.perform(get("/api/members/me/home-address"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    @WithMockUser
    void PUT_위치_확인_뒤_저장하고_저장한_값을_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(homeAddressService.save(eq(MEMBER_ID), any(HomeAddressRequest.class)))
                .willReturn(new HomeAddressResponse("04524", "서울 중구 세종대로 110", "101동"));

        putJson("{\"zipCode\":\"04524\",\"address\":\"서울 중구 세종대로 110\",\"addressDetail\":\" 101동 \"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.zipCode").value("04524"))
                .andExpect(jsonPath("$.data.addressDetail").value("101동"))
                .andExpect(jsonPath("$.message").isEmpty());

        InOrder order = inOrder(homeAddressLocator, homeAddressService);
        ArgumentCaptor<HomeAddressRequest> located = ArgumentCaptor.forClass(HomeAddressRequest.class);
        order.verify(homeAddressLocator).requireLocated(located.capture());
        order.verify(homeAddressService).save(eq(MEMBER_ID), any(HomeAddressRequest.class));
        assertThat(located.getValue().addressDetail()).isEqualTo("101동");
    }

    @Test
    @WithMockUser
    void PUT_입력_오류는_400이고_위치_확인도_저장도_하지_않는다() throws Exception {
        putJson("{\"zipCode\":\" \",\"address\":\"\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
                .andExpect(fieldMessage("zipCode", "집 주소를 입력해 주세요."))
                .andExpect(fieldMessage("address", "집 주소를 입력해 주세요."))
                .andExpect(jsonPath("$.data.fieldErrors", hasSize(2)));
        putJson("{\"zipCode\":\"1234\",\"address\":\"서울\",\"addressDetail\":\"" + "가".repeat(201) + "\"}")
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("zipCode", "입력값을 확인해 주세요."))
                .andExpect(fieldMessage("addressDetail", "입력값을 확인해 주세요."));

        verify(homeAddressLocator, never()).requireLocated(any());
        verify(homeAddressService, never()).save(any(), any());
    }

    private ResultActions patchJson(String body) throws Exception {
        return mockMvc.perform(patch("/api/members/me/profile").with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions putJson(String body) throws Exception {
        return mockMvc.perform(put("/api/members/me/home-address").with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static ResultMatcher fieldMessage(String field, String message) {
        return jsonPath("$.data.fieldErrors[?(@.field == '" + field + "')].message").value(hasItem(message));
    }
}
