package com.planmate.auth.client;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;

/** ACC-01-02·ACC-04-02 인증번호 메일 (메일 서버 없이) */
@ExtendWith(MockitoExtension.class)
class MailClientTest {

    @Mock
    private ObjectProvider<JavaMailSender> mailSenderProvider;

    @Mock
    private JavaMailSender mailSender;

    @Test
    void 메일_빈과_host가_있으면_설정됨() {
        given(mailSenderProvider.getIfAvailable()).willReturn(mailSender);
        assertThat(new MailClient(mailSenderProvider, "smtp.example.com", "").isConfigured()).isTrue();
    }

    @Test
    void host가_비었거나_메일_빈이_없으면_설정_안_됨() {
        given(mailSenderProvider.getIfAvailable()).willReturn(mailSender);
        assertThat(new MailClient(mailSenderProvider, "  ", "").isConfigured()).isFalse();

        given(mailSenderProvider.getIfAvailable()).willReturn(null);
        assertThat(new MailClient(mailSenderProvider, "smtp.example.com", "").isConfigured()).isFalse();
    }

    @Test
    void 재설정_메일은_재설정_제목과_본문으로_보낸다() {
        given(mailSenderProvider.getIfAvailable()).willReturn(mailSender);

        new MailClient(mailSenderProvider, "smtp.example.com", "noreply@example.com")
                .sendPasswordResetCode("user@example.com", "012345");

        SimpleMailMessage message = sent();
        assertThat(message.getTo()).containsExactly("user@example.com");
        assertThat(message.getFrom()).isEqualTo("noreply@example.com");
        assertThat(message.getSubject()).isEqualTo("[PlanMate] 비밀번호 재설정 인증번호");
        assertThat(message.getText()).isEqualTo(
                "PlanMate 비밀번호 재설정 인증번호: 012345\n5분 안에 입력해 주세요.\n요청하지 않았다면 이 메일을 무시해 주세요.");
    }

    @Test
    void 가입_메일은_그대로() {
        given(mailSenderProvider.getIfAvailable()).willReturn(mailSender);

        new MailClient(mailSenderProvider, "smtp.example.com", "").sendVerificationCode("user@example.com", "012345");

        SimpleMailMessage message = sent();
        assertThat(message.getSubject()).isEqualTo("[PlanMate] 이메일 인증번호");
        assertThat(message.getText()).isEqualTo("PlanMate 인증번호: 012345\n5분 안에 입력해 주세요.");
        assertThat(message.getFrom()).isNull();
    }

    @Test
    void 재설정_메일도_설정이_없거나_발송이_실패하면_SEND_FAILED() {
        given(mailSenderProvider.getIfAvailable()).willReturn(mailSender);
        assertThatThrownBy(() -> new MailClient(mailSenderProvider, "", "").sendPasswordResetCode("user@example.com", "012345"))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.VERIFICATION_SEND_FAILED);

        willThrow(new MailSendException("down")).given(mailSender).send(any(SimpleMailMessage.class));
        assertThatThrownBy(() -> new MailClient(mailSenderProvider, "smtp.example.com", "")
                .sendPasswordResetCode("user@example.com", "012345"))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(ErrorCode.VERIFICATION_SEND_FAILED);
    }

    private SimpleMailMessage sent() {
        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        return captor.getValue();
    }
}
