package com.planmate.auth.client;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * 인증번호 메일 보내기 (ACC-01-02·ACC-04-02). 가입과 재설정은 제목·본문을 따로 쓴다(ACC-04-02 '목적별 템플릿 구분').
 * 메일 설정(spring.mail.host)이 없으면 연결을 시도하지 않고 발송 실패(VERIFICATION_SEND_FAILED)로 처리한다.
 * 로그에는 받는 주소·번호를 남기지 않고 예외 종류만 남긴다.
 */
@Slf4j
@Component
public class MailClient {

    private static final String SIGNUP_SUBJECT = "[PlanMate] 이메일 인증번호";
    private static final String RESET_SUBJECT = "[PlanMate] 비밀번호 재설정 인증번호";

    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final String host;
    private final String from;

    public MailClient(ObjectProvider<JavaMailSender> mailSenderProvider,
                      @Value("${spring.mail.host:}") String host,
                      @Value("${spring.mail.username:}") String from) {
        this.mailSenderProvider = mailSenderProvider;
        this.host = host;
        this.from = from;
    }

    /** 메일을 보낼 수 있는 설정인지 (메일 빈 있음 + host 비어 있지 않음). ACC-04-02는 이 값으로 503을 먼저 판정한다 */
    public boolean isConfigured() {
        return mailSenderProvider.getIfAvailable() != null && host != null && !host.isBlank();
    }

    /** 가입 인증번호 텍스트 메일 발송 (ACC-01-02). 실패하면 VERIFICATION_SEND_FAILED (발송 실패를 인증 성공으로 처리하지 않음, ACC-01-02 J) */
    public void sendVerificationCode(String email, String code) {
        send(email, SIGNUP_SUBJECT, "PlanMate 인증번호: " + code + "\n5분 안에 입력해 주세요.");
    }

    /** 비밀번호 재설정 인증번호 텍스트 메일 발송 (ACC-04-02). 실패 처리는 가입 메일과 같다 */
    public void sendPasswordResetCode(String email, String code) {
        send(email, RESET_SUBJECT, "PlanMate 비밀번호 재설정 인증번호: " + code
                + "\n5분 안에 입력해 주세요.\n요청하지 않았다면 이 메일을 무시해 주세요.");
    }

    private void send(String email, String subject, String text) {
        JavaMailSender mailSender = mailSenderProvider.getIfAvailable();
        if (mailSender == null || host == null || host.isBlank()) {
            log.warn("메일 설정이 없어 인증번호를 보내지 못함");
            throw new BusinessException(ErrorCode.VERIFICATION_SEND_FAILED);
        }

        SimpleMailMessage message = new SimpleMailMessage();
        if (from != null && !from.isBlank()) {
            message.setFrom(from);
        }
        message.setTo(email);
        message.setSubject(subject);
        message.setText(text);
        try {
            mailSender.send(message);
        } catch (MailException e) {
            log.warn("인증번호 메일 발송 실패: {}", e.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.VERIFICATION_SEND_FAILED);
        }
    }
}
