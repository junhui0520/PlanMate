package com.planmate.auth.controller;

import com.planmate.auth.dto.PasswordChangeRequest;
import com.planmate.auth.dto.PasswordResetRequest;
import com.planmate.auth.dto.SignupRequest;
import com.planmate.auth.dto.SignupResponse;
import com.planmate.auth.dto.VerificationConfirmResponse;
import com.planmate.auth.dto.VerificationSendResponse;
import com.planmate.auth.repository.LoginAttemptRepository;
import com.planmate.auth.service.AuthHasher;
import com.planmate.auth.service.LoginService;
import com.planmate.auth.service.PasswordService;
import com.planmate.auth.service.SignupService;
import com.planmate.collab.service.SyncService;
import com.planmate.common.config.WebConfig;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.SecurityConfig;
import com.planmate.common.security.SecurityErrorHandler;
import com.planmate.common.security.SessionPolicyFilter;
import com.planmate.member.dto.HomeAddressRequest;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.member.service.HomeAddressLocator;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.MapSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ACC-01-02·03·04 가입·인증, ACC-02-01·02 로그인·로그아웃, ACC-04-01~03 비밀번호 변경·재설정
 * API 응답 모양·입력 검사·요청 제한·CSRF·세션.
 * 가입·비밀번호 서비스는 가짜, 로그인 서비스는 실제 객체(세션·CSRF 처리를 보려고)이고 저장소·체커만 가짜.
 */
@WebMvcTest(AuthController.class)
@Import({SecurityConfig.class, SecurityErrorHandler.class, WebConfig.class, LoginService.class})
class AuthControllerTest {

    private static final String LOGIN_EMAIL = "user@example.com";
    private static final String LOGIN_PASSWORD = "Abcd1234!";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private SignupService signupService;

    @MockitoBean
    private MemberRepository memberRepository;

    @MockitoBean
    private LoginAttemptRepository loginAttemptRepository;

    @MockitoBean
    private AuthHasher authHasher;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    @MockitoBean
    private PasswordService passwordService;

    // 실제 LoginService가 받는 세션 저장소 (ACC-04 모든 로그인 끝내기)
    @MockitoBean
    private FindByIndexNameSessionRepository<MapSession> sessionRepository;

    // 실제 LoginService가 받는 B 실시간 연결 서비스 (ACC-04 모든 로그인 끝내기 때 연결 닫기)
    @MockitoBean
    private SyncService syncService;

    // 가입 집 주소 위치 확인 (ACC-05-02)
    @MockitoBean
    private HomeAddressLocator homeAddressLocator;

    // ===== ACC-04-02·03 비밀번호 재설정 =====

    @Test
    void 재설정_번호_받기_성공_응답_이메일은_정규화해서_넘긴다() throws Exception {
        given(passwordService.sendResetCode(eq("user+pm@example.com"), anyString()))
                .willReturn(new VerificationSendResponse(9L, 300, 60));

        postJson("/api/auth/password-reset/verification-codes", "{\"email\":\"  User+PM@Example.COM \"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.requestId").value(9))
                .andExpect(jsonPath("$.data.expiresInSeconds").value(300))
                .andExpect(jsonPath("$.data.resendAfterSeconds").value(60))
                .andExpect(jsonPath("$.message").isEmpty());
        verify(signupService, never()).sendCode(anyString(), anyString());
    }

    @Test
    void 재설정_번호_받기_잘못된_이메일은_email_필드_오류() throws Exception {
        postJson("/api/auth/password-reset/verification-codes", "{\"email\":\"not-an-email\"}")
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("email", "이메일 주소를 확인해 주세요."));
        verify(passwordService, never()).sendResetCode(anyString(), anyString());
    }

    @Test
    void 재설정_메일_설정이_없으면_503_RESET_MAIL_UNAVAILABLE() throws Exception {
        given(passwordService.sendResetCode(anyString(), anyString()))
                .willThrow(new BusinessException(ErrorCode.RESET_MAIL_UNAVAILABLE));

        postJson("/api/auth/password-reset/verification-codes", "{\"email\":\"user@example.com\"}")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.data.code").value("RESET_MAIL_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("현재 인증 메일을 보내기 어려워요. 잠시 후 다시 시도해 주세요."));
    }

    @Test
    void 재설정_요청_제한이면_429와_Retry_After_헤더() throws Exception {
        given(passwordService.sendResetCode(anyString(), anyString()))
                .willThrow(new BusinessException(ErrorCode.VERIFICATION_REQUEST_LIMITED, Duration.ofSeconds(42)));

        postJson("/api/auth/password-reset/verification-codes", "{\"email\":\"user@example.com\"}")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "42"))
                .andExpect(jsonPath("$.data.code").value("VERIFICATION_REQUEST_LIMITED"));
    }

    @Test
    void 재설정_번호_확인_성공_응답() throws Exception {
        given(passwordService.confirmResetCode(9L, "012345")).willReturn(new VerificationConfirmResponse("reset-token", 300));

        postJson("/api/auth/password-reset/verification-codes/confirm", "{\"requestId\":9,\"code\":\"012345\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.confirmToken").value("reset-token"))
                .andExpect(jsonPath("$.data.confirmExpiresInSeconds").value(300));
        verify(signupService, never()).confirmCode(any(), any());
    }

    @Test
    void 재설정_번호가_틀리면_400_RESET_CODE_MISMATCH() throws Exception {
        given(passwordService.confirmResetCode(9L, "999999")).willThrow(new BusinessException(ErrorCode.RESET_CODE_MISMATCH));

        postJson("/api/auth/password-reset/verification-codes/confirm", "{\"requestId\":9,\"code\":\"999999\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("RESET_CODE_MISMATCH"))
                .andExpect(jsonPath("$.message").value("인증번호를 확인해 주세요."));
    }

    @Test
    void 재설정_성공하면_그_회원의_세션을_모두_지우고_200() throws Exception {
        given(passwordService.resetPassword(any(PasswordResetRequest.class))).willReturn(1L);
        given(sessionRepository.findByPrincipalName("1"))
                .willReturn(Map.of("s-a", new MapSession("s-a"), "s-b", new MapSession("s-b")));
        MockHttpSession anonymous = new MockHttpSession();

        mockMvc.perform(post("/api/auth/password-reset").with(csrf()).session(anonymous)
                        .contentType(MediaType.APPLICATION_JSON).content(resetBody("Newpass12#", "Newpass12#")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.message").isEmpty());

        ArgumentCaptor<PasswordResetRequest> request = ArgumentCaptor.forClass(PasswordResetRequest.class);
        verify(passwordService).resetPassword(request.capture());
        assertThat(request.getValue().email()).isEqualTo("user@example.com"); // 정규화
        verify(sessionRepository).deleteById("s-a");
        verify(sessionRepository).deleteById("s-b");
        verify(syncService).disconnectMember(1L); // 열린 실시간 연결도 닫음
        assertThat(anonymous.isInvalid()).isFalse(); // 비로그인 요청의 세션은 건드리지 않음
    }

    @Test
    void 재설정이_실패하면_세션을_건드리지_않는다() throws Exception {
        given(passwordService.resetPassword(any(PasswordResetRequest.class)))
                .willThrow(new BusinessException(ErrorCode.PASSWORD_SAME_AS_CURRENT));

        postJson("/api/auth/password-reset", resetBody("Newpass12#", "Newpass12#"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("PASSWORD_SAME_AS_CURRENT"))
                .andExpect(jsonPath("$.message").value("현재 비밀번호와 다른 비밀번호를 입력해 주세요."));
        verify(sessionRepository, never()).findByPrincipalName(anyString());
    }

    @Test
    void 재설정_입력_오류는_칸별_이름과_문구로_나온다() throws Exception {
        postJson("/api/auth/password-reset",
                "{\"email\":\"bad\",\"confirmToken\":\"\",\"newPassword\":\"short\",\"newPasswordConfirm\":\"other\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
                .andExpect(fieldMessage("email", "이메일 주소를 확인해 주세요."))
                .andExpect(fieldMessage("confirmToken", "입력값을 확인해 주세요."))
                .andExpect(fieldMessage("newPassword", "비밀번호는 영문·숫자·특수문자를 모두 포함해 8~64자로 입력해 주세요."))
                .andExpect(fieldMessage("newPasswordConfirmed", "새 비밀번호와 확인값이 일치하지 않아요."));
        verify(passwordService, never()).resetPassword(any());
    }

    @Test
    void 재설정_새_비밀번호에_공백이_있으면_newPassword_필드_오류() throws Exception {
        postJson("/api/auth/password-reset", resetBody("Newpass 12#", "Newpass 12#"))
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("newPassword", "비밀번호는 영문·숫자·특수문자를 모두 포함해 8~64자로 입력해 주세요."));
    }

    // ===== ACC-04-01 로그인 상태 비밀번호 변경 =====

    @Test
    void 변경_성공하면_지금_세션과_다른_세션을_모두_끝내고_새_CSRF_쿠키() throws Exception {
        given(passwordService.changePassword(any(PasswordChangeRequest.class))).willReturn(1L);
        given(accountStatusChecker.findLoginMemberId()).willReturn(Optional.of(1L));
        given(sessionRepository.findByPrincipalName("1")).willReturn(Map.of("other-device", new MapSession("other-device")));
        MockHttpSession current = new MockHttpSession();

        MvcResult result = mockMvc.perform(post("/api/auth/password/change").with(csrf()).session(current)
                        .contentType(MediaType.APPLICATION_JSON).content(changeBody("Abcd1234!", "Newpass12#", "Newpass12#")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.message").isEmpty())
                .andExpect(cookie().exists("XSRF-TOKEN"))
                .andReturn();

        assertThat(current.isInvalid()).isTrue();
        assertThat(result.getRequest().getSession(false)).isNull();
        verify(sessionRepository).deleteById("other-device");
        verify(syncService).disconnectMember(1L); // 열린 실시간 연결도 닫음
    }

    @Test
    void 비로그인으로_변경하면_401_LOGIN_REQUIRED() throws Exception {
        given(passwordService.changePassword(any(PasswordChangeRequest.class)))
                .willThrow(new BusinessException(ErrorCode.LOGIN_REQUIRED));

        postJson("/api/auth/password/change", changeBody("Abcd1234!", "Newpass12#", "Newpass12#"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.data.code").value("LOGIN_REQUIRED"))
                .andExpect(jsonPath("$.message").value("로그인이 필요해요."));
        verify(sessionRepository, never()).findByPrincipalName(anyString());
    }

    @Test
    void 현재_비밀번호가_틀리면_400_CURRENT_PASSWORD_MISMATCH_세션_유지() throws Exception {
        given(passwordService.changePassword(any(PasswordChangeRequest.class)))
                .willThrow(new BusinessException(ErrorCode.CURRENT_PASSWORD_MISMATCH));
        MockHttpSession current = new MockHttpSession();

        mockMvc.perform(post("/api/auth/password/change").with(csrf()).session(current)
                        .contentType(MediaType.APPLICATION_JSON).content(changeBody("Wrong123!", "Newpass12#", "Newpass12#")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("CURRENT_PASSWORD_MISMATCH"))
                .andExpect(jsonPath("$.message").value("현재 비밀번호가 일치하지 않아요."));
        assertThat(current.isInvalid()).isFalse();
    }

    @Test
    void 변경_입력_오류는_칸별_이름과_문구로_나온다() throws Exception {
        postJson("/api/auth/password/change", changeBody("", "short", "other"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
                .andExpect(fieldMessage("currentPassword", "입력값을 확인해 주세요."))
                .andExpect(fieldMessage("newPassword", "비밀번호는 영문·숫자·특수문자를 모두 포함해 8~64자로 입력해 주세요."))
                .andExpect(fieldMessage("newPasswordConfirmed", "새 비밀번호와 확인값이 일치하지 않아요."));

        postJson("/api/auth/password/change", changeBody("A1!" + "a".repeat(62), "Newpass12#", "Newpass12#"))
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("currentPassword", "입력값을 확인해 주세요."));
        verify(passwordService, never()).changePassword(any());
    }

    @Test
    void 변경_CSRF_없으면_403() throws Exception {
        mockMvc.perform(post("/api/auth/password/change")
                        .contentType(MediaType.APPLICATION_JSON).content(changeBody("Abcd1234!", "Newpass12#", "Newpass12#")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.code").value("CSRF_TOKEN_INVALID"));
        verify(passwordService, never()).changePassword(any());
    }

    @Test
    void 비밀번호_DTO의_toString은_값을_가린다() {
        String reset = new PasswordResetRequest("user@example.com", "reset-token", "Newpass12#", "Newpass12#").toString();
        assertThat(reset).doesNotContain("user@example.com", "reset-token", "Newpass12#");

        String change = new PasswordChangeRequest("Abcd1234!", "Newpass12#", "Newpass12#").toString();
        assertThat(change).doesNotContain("Abcd1234!", "Newpass12#");
    }

    // ===== ACC-01 가입 =====

    @Test
    void 인증번호_받기_성공_응답_이메일은_정규화해서_넘긴다() throws Exception {
        given(signupService.sendCode(eq("user+trip@example.com"), anyString()))
                .willReturn(new VerificationSendResponse(7L, 300, 60));

        postJson("/api/auth/signup/verification-codes", "{\"email\":\"  User+Trip@Example.COM \"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.requestId").value(7))
                .andExpect(jsonPath("$.data.expiresInSeconds").value(300))
                .andExpect(jsonPath("$.data.resendAfterSeconds").value(60))
                .andExpect(jsonPath("$.message").isEmpty());
    }

    @Test
    void 인증번호_확인_성공_응답() throws Exception {
        given(signupService.confirmCode(7L, "012345")).willReturn(new VerificationConfirmResponse("token-abc", 300));

        postJson("/api/auth/signup/verification-codes/confirm", "{\"requestId\":7,\"code\":\"012345\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.confirmToken").value("token-abc"))
                .andExpect(jsonPath("$.data.confirmExpiresInSeconds").value(300))
                .andExpect(jsonPath("$.message").isEmpty());
    }

    @Test
    void 가입_성공_응답은_restored_false이고_message는_비어_있다() throws Exception {
        given(signupService.signup(any(SignupRequest.class))).willReturn(new SignupResponse(false));

        postJson("/api/auth/signup", signupBody("user@example.com", "Abcd1234!", "Abcd1234!", "여행자_1", true))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.restored").value(false))
                .andExpect(jsonPath("$.message").isEmpty());
        verify(signupService).signup(any(SignupRequest.class));
    }

    @Test
    void 탈퇴_후_2주_안_재가입이면_restored_true() throws Exception {
        given(signupService.signup(any(SignupRequest.class))).willReturn(new SignupResponse(true));

        postJson("/api/auth/signup", signupBody("user@example.com", "Abcd1234!", "Abcd1234!", "여행자_1", true))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.restored").value(true));
    }

    // ===== ACC-05-02 가입 집 주소 =====

    @Test
    void 가입에_집_주소가_없으면_homeAddress_필드_오류이고_위치_확인도_가입도_하지_않는다() throws Exception {
        postJson("/api/auth/signup", """
                {"email":"user@example.com","confirmToken":"token","password":"Abcd1234!","passwordConfirm":"Abcd1234!","nickname":"여행자_1","requiredAgreed":true}
                """)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
                .andExpect(fieldMessage("homeAddress", "집 주소를 입력해 주세요."));
        verify(homeAddressLocator, never()).requireLocated(any());
        verify(signupService, never()).signup(any());
    }

    @Test
    void 가입_집_주소_칸_오류는_homeAddress_점_칸_이름이고_빈_우편번호는_문구_하나() throws Exception {
        postJson("/api/auth/signup", signupBodyWithHome("{\"zipCode\":\"  \",\"address\":\"\",\"addressDetail\":null}"))
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("homeAddress.zipCode", "집 주소를 입력해 주세요."))
                .andExpect(fieldMessage("homeAddress.address", "집 주소를 입력해 주세요."))
                .andExpect(jsonPath("$.data.fieldErrors[?(@.field == 'homeAddress.zipCode')]", hasSize(1)));
        postJson("/api/auth/signup", signupBodyWithHome("{\"zipCode\":\"1234\",\"address\":\"서울 중구 세종대로 110\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("homeAddress.zipCode", "입력값을 확인해 주세요."));
        verify(signupService, never()).signup(any());
    }

    @Test
    void 가입은_집_주소_위치_확인을_가입_서비스보다_먼저_부른다() throws Exception {
        postJson("/api/auth/signup", signupBody("user@example.com", "Abcd1234!", "Abcd1234!", "여행자_1", true))
                .andExpect(status().isOk());

        InOrder order = inOrder(homeAddressLocator, signupService);
        ArgumentCaptor<HomeAddressRequest> home = ArgumentCaptor.forClass(HomeAddressRequest.class);
        order.verify(homeAddressLocator).requireLocated(home.capture());
        order.verify(signupService).signup(any(SignupRequest.class));
        assertThat(home.getValue().zipCode()).isEqualTo("04524");
        assertThat(home.getValue().address()).isEqualTo("서울 중구 세종대로 110");
        assertThat(home.getValue().addressDetail()).isNull(); // 빈 나머지 주소는 null
    }

    @Test
    void 집_주소_위치_확인에_실패하면_가입_서비스를_부르지_않는다() throws Exception {
        willThrow(new BusinessException(ErrorCode.HOME_ADDRESS_NOT_LOCATED)).given(homeAddressLocator).requireLocated(any());

        postJson("/api/auth/signup", signupBody("user@example.com", "Abcd1234!", "Abcd1234!", "여행자_1", true))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("HOME_ADDRESS_NOT_LOCATED"))
                .andExpect(jsonPath("$.message").value("주소의 위치를 찾지 못했어요. 다시 입력해 주세요."));
        verify(signupService, never()).signup(any());
    }

    @Test
    void 잘못된_이메일은_email_필드_오류() throws Exception {
        postJson("/api/auth/signup/verification-codes", "{\"email\":\"not-an-email\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
                .andExpect(fieldMessage("email", "이메일 주소를 확인해 주세요."));
        verify(signupService, never()).sendCode(anyString(), anyString());
    }

    @Test
    void 인증번호가_6자리_숫자가_아니면_code_필드_오류() throws Exception {
        postJson("/api/auth/signup/verification-codes/confirm", "{\"requestId\":7,\"code\":\"12a45\"}")
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("code", "인증번호가 일치하지 않아요."));
    }

    @Test
    void 가입_입력_오류는_칸별_이름과_문구로_나온다() throws Exception {
        postJson("/api/auth/signup", signupBody("bad", "short", "different", "a", false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
                .andExpect(fieldMessage("email", "이메일 주소를 확인해 주세요."))
                .andExpect(fieldMessage("password", "비밀번호는 영문·숫자·특수문자를 모두 포함해 8~64자로 입력해 주세요."))
                .andExpect(fieldMessage("passwordConfirmed", "비밀번호가 일치하지 않아요."))
                .andExpect(fieldMessage("nickname", "닉네임은 한글·영문·숫자·밑줄로 2~12자 입력해 주세요."))
                .andExpect(fieldMessage("requiredAgreed", "입력값을 확인해 주세요."));
        verify(signupService, never()).signup(any());
    }

    @Test
    void 비밀번호에_공백이나_한글이_있으면_password_필드_오류() throws Exception {
        postJson("/api/auth/signup", signupBody("user@example.com", "Abcd 1234!", "Abcd 1234!", "여행자_1", true))
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("password", "비밀번호는 영문·숫자·특수문자를 모두 포함해 8~64자로 입력해 주세요."));
        postJson("/api/auth/signup", signupBody("user@example.com", "Abcd1234!가", "Abcd1234!가", "여행자_1", true))
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("password", "비밀번호는 영문·숫자·특수문자를 모두 포함해 8~64자로 입력해 주세요."));
    }

    @Test
    void 예약어_닉네임은_대소문자_무시하고_nicknameAllowed_필드_오류() throws Exception {
        postJson("/api/auth/signup", signupBody("user@example.com", "Abcd1234!", "Abcd1234!", "AdMin", true))
                .andExpect(status().isBadRequest())
                .andExpect(fieldMessage("nicknameAllowed", "사용할 수 없는 닉네임이에요."));
    }

    @Test
    void 요청_제한이면_429와_Retry_After_헤더() throws Exception {
        given(signupService.sendCode(anyString(), anyString()))
                .willThrow(new BusinessException(ErrorCode.VERIFICATION_REQUEST_LIMITED, Duration.ofSeconds(42)));

        postJson("/api/auth/signup/verification-codes", "{\"email\":\"user@example.com\"}")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "42"))
                .andExpect(jsonPath("$.data.code").value("VERIFICATION_REQUEST_LIMITED"))
                .andExpect(jsonPath("$.message").value("잠시 후 다시 요청해 주세요."));
    }

    @Test
    void CSRF_없이_POST하면_403_CSRF_TOKEN_INVALID() throws Exception {
        mockMvc.perform(post("/api/auth/signup/verification-codes")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"user@example.com\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.code").value("CSRF_TOKEN_INVALID"));
        verify(signupService, never()).sendCode(anyString(), anyString());
    }

    // ===== ACC-02-01 로그인 =====

    @Test
    void 로그인_성공_응답과_세션_교체_새_세션에_로그인_정보_새_CSRF_쿠키() throws Exception {
        givenMember(Member.SystemRole.USER, Member.Status.ACTIVE);
        MockHttpSession oldSession = new MockHttpSession();
        oldSession.setAttribute("OLD_ATTRIBUTE", "old");

        MvcResult result = mockMvc.perform(post("/api/auth/login").with(csrf()).session(oldSession)
                        .contentType(MediaType.APPLICATION_JSON).content(loginBody(LOGIN_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.memberId").value(1))
                .andExpect(jsonPath("$.data.nickname").value("테스트용"))
                .andExpect(jsonPath("$.data.systemRole").value("USER"))
                .andExpect(jsonPath("$.data.provider").value("EMAIL")) // ACC-04-01 화면 분기용
                .andExpect(jsonPath("$.message").isEmpty())
                .andExpect(cookie().exists("XSRF-TOKEN"))
                .andReturn();

        assertThat(oldSession.isInvalid()).isTrue();
        HttpSession newSession = result.getRequest().getSession(false);
        assertThat(newSession).isNotNull().isNotSameAs(oldSession);
        assertThat(newSession.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)).isNotNull();
        assertThat(newSession.getAttribute(SessionPolicyFilter.LOGIN_AT_ATTRIBUTE)).isInstanceOf(Long.class);
        assertThat(newSession.getAttribute("OLD_ATTRIBUTE")).isNull(); // 이전 세션 속성은 넘기지 않음
        assertThat(result.getResponse().getHeaders("Set-Cookie")).filteredOn(c -> c.startsWith("XSRF-TOKEN=")).hasSize(1);
    }

    @Test
    void 관리자는_로그인할_때부터_무활동_15분() throws Exception {
        givenMember(Member.SystemRole.ADMIN, Member.Status.ACTIVE);

        MvcResult result = mockMvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(loginBody(LOGIN_PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.systemRole").value("ADMIN"))
                .andReturn();

        assertThat(result.getRequest().getSession(false).getMaxInactiveInterval()).isEqualTo(900);
    }

    @Test
    void 로그인_실패는_401_LOGIN_FAILED() throws Exception {
        given(memberRepository.findByEmailNormalized(LOGIN_EMAIL)).willReturn(Optional.empty());

        postJson("/api/auth/login", loginBody(LOGIN_PASSWORD))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data.code").value("LOGIN_FAILED"))
                .andExpect(jsonPath("$.message").value("이메일 또는 비밀번호를 확인해 주세요."));
    }

    @Test
    void 로그인_시도가_많으면_429_LOGIN_ATTEMPTS_LIMITED_Retry_After_없음() throws Exception {
        given(loginAttemptRepository.countByIpHashAndAttemptedAtAfter(any(), any())).willReturn(50L);

        postJson("/api/auth/login", loginBody(LOGIN_PASSWORD))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().doesNotExist("Retry-After"))
                .andExpect(jsonPath("$.data.code").value("LOGIN_ATTEMPTS_LIMITED"))
                .andExpect(jsonPath("$.message").value("로그인 시도가 많아요. 잠시 후 다시 시도해 주세요."));
    }

    @Test
    void 탈퇴_회원은_403_ACCOUNT_UNAVAILABLE() throws Exception {
        givenMember(Member.SystemRole.USER, Member.Status.WITHDRAWN);

        postJson("/api/auth/login", loginBody(LOGIN_PASSWORD))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.code").value("ACCOUNT_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("이용할 수 없는 계정이에요."));
    }

    @Test
    void 빈_칸_로그인은_400_INVALID_INPUT() throws Exception {
        postJson("/api/auth/login", "{\"email\":\"\",\"password\":\"\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"))
                .andExpect(fieldMessage("email", "이메일 또는 비밀번호를 확인해 주세요."))
                .andExpect(fieldMessage("password", "이메일 또는 비밀번호를 확인해 주세요."));
        verify(loginAttemptRepository, never()).save(any());
    }

    // ===== ACC-02-02 로그아웃 =====

    @Test
    void 로그아웃하면_세션을_무효화하고_200() throws Exception {
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(post("/api/auth/logout").with(csrf()).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(cookie().exists("XSRF-TOKEN"));
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void 세션이_없어도_로그아웃은_200() throws Exception {
        mockMvc.perform(post("/api/auth/logout").with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void CSRF_없이_로그아웃하면_403() throws Exception {
        MockHttpSession session = new MockHttpSession();

        mockMvc.perform(post("/api/auth/logout").session(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.data.code").value("CSRF_TOKEN_INVALID"));
        assertThat(session.isInvalid()).isFalse();
    }

    // ===== 로그인 상태·CSRF 토큰 =====

    @Test
    void 비로그인이면_me의_data는_null() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void 로그인_세션이면_me는_내_요약() throws Exception {
        given(accountStatusChecker.findLoginMemberId()).willReturn(Optional.of(1L));
        given(memberRepository.findById(1L)).willReturn(Optional.of(member(Member.SystemRole.USER, Member.Status.ACTIVE)));

        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.memberId").value(1))
                .andExpect(jsonPath("$.data.nickname").value("테스트용"))
                .andExpect(jsonPath("$.data.systemRole").value("USER"))
                .andExpect(jsonPath("$.data.provider").value("EMAIL"));
    }

    @Test
    void csrf_토큰_발급은_204_본문_없음() throws Exception {
        mockMvc.perform(get("/api/auth/csrf"))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
    }

    // ===== 도우미 =====

    private void givenMember(Member.SystemRole role, Member.Status status) {
        given(memberRepository.findByEmailNormalized(LOGIN_EMAIL)).willReturn(Optional.of(member(role, status)));
    }

    private Member member(Member.SystemRole role, Member.Status status) {
        Member member = Member.createEmailMember("테스트용", LOGIN_EMAIL, passwordEncoder.encode(LOGIN_PASSWORD));
        ReflectionTestUtils.setField(member, "memberId", 1L);
        ReflectionTestUtils.setField(member, "systemRole", role);
        ReflectionTestUtils.setField(member, "status", status);
        return member;
    }

    private static String loginBody(String password) {
        return "{\"email\":\" User@Example.com \",\"password\":\"" + password + "\"}";
    }

    private ResultActions postJson(String url, String body) throws Exception {
        return mockMvc.perform(post(url).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static org.springframework.test.web.servlet.ResultMatcher fieldMessage(String field, String message) {
        return jsonPath("$.data.fieldErrors[?(@.field == '" + field + "')].message").value(hasItem(message));
    }

    private static String resetBody(String newPassword, String newPasswordConfirm) {
        return """
                {"email":" User@Example.com ","confirmToken":"reset-token","newPassword":"%s","newPasswordConfirm":"%s"}
                """.formatted(newPassword, newPasswordConfirm);
    }

    private static String changeBody(String currentPassword, String newPassword, String newPasswordConfirm) {
        return """
                {"currentPassword":"%s","newPassword":"%s","newPasswordConfirm":"%s"}
                """.formatted(currentPassword, newPassword, newPasswordConfirm);
    }

    // 가입 기본 집 주소 (ACC-05-02 필수, 나머지 주소는 비움)
    private static final String HOME_ADDRESS_JSON =
            "{\"zipCode\":\"04524\",\"address\":\"서울 중구 세종대로 110\",\"addressDetail\":\" \"}";

    private static String signupBody(String email, String password, String passwordConfirm, String nickname,
                                     boolean requiredAgreed) {
        return """
                {"email":"%s","confirmToken":"token","password":"%s","passwordConfirm":"%s","nickname":"%s","requiredAgreed":%s,"homeAddress":%s}
                """.formatted(email, password, passwordConfirm, nickname, requiredAgreed, HOME_ADDRESS_JSON);
    }

    private static String signupBodyWithHome(String homeAddressJson) {
        return """
                {"email":"user@example.com","confirmToken":"token","password":"Abcd1234!","passwordConfirm":"Abcd1234!","nickname":"여행자_1","requiredAgreed":true,"homeAddress":%s}
                """.formatted(homeAddressJson);
    }
}
