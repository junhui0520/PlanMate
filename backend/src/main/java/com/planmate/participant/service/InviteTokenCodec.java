package com.planmate.participant.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 초대 링크 토큰 만들기·해시·암호화 (COL-01-01 A-P13). JDK 기본 기능만 쓴다(새 라이브러리 없음).
 * - 토큰: SecureRandom 32바이트(256비트) → base64url 패딩 없이 43자
 * - TOKEN_HASH: SHA-256 hex(64자) — 찾기용. 비밀키가 없어도 계산되므로 키가 없어도 초대 정보·참여는 된다
 * - TOKEN_CIPHERTEXT: AES-256-GCM(12바이트 IV + 암호문·태그)을 base64url로 — 소유자에게 다시 보여 주기용
 *   키는 INVITE_TOKEN_SECRET(planmate.invite.token-secret)을 SHA-256으로 줄인 32바이트
 * - 키가 비어 있으면 약한 기본 키로 대신하지 않고, 암호화·풀기만 INVITE_CREATE_FAILED + 운영 로그(값은 남기지 않음)
 * 토큰 원문·키·암호문은 로그·예외 메시지에 넣지 않는다.
 */
@Slf4j
@Component
public class InviteTokenCodec {

    static final int TOKEN_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    // base64url 패딩 없는 32바이트 = 43자
    private static final Pattern TOKEN_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{43}$");
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final SecureRandom random = new SecureRandom();
    private final SecretKey key; // 키가 비었으면 null

    public InviteTokenCodec(@Value("${planmate.invite.token-secret:}") String secret) {
        this.key = (secret == null || secret.isBlank())
                ? null
                : new SecretKeySpec(sha256(secret.getBytes(StandardCharsets.UTF_8)), "AES");
    }

    /** 새 토큰 (43자) */
    public String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return ENCODER.encodeToString(bytes);
    }

    /** 토큰 모양이 맞는지 (아니면 DB를 찾지 않고 '사용할 수 없는 링크') */
    public static boolean isWellFormed(String token) {
        return token != null && TOKEN_PATTERN.matcher(token).matches();
    }

    /** TOKEN_HASH: SHA-256 hex 소문자 64자 */
    public String hash(String token) {
        return HexFormat.of().formatHex(sha256(token.getBytes(StandardCharsets.UTF_8)));
    }

    /** 키가 있는지 미리 확인 (발급 때 기존 링크를 지우기 전에 부른다). 없으면 INVITE_CREATE_FAILED */
    public void requireKey() {
        if (key == null) {
            log.warn("INVITE_TOKEN_SECRET이 비어 있어 초대 링크를 만들거나 다시 보여 줄 수 없습니다");
            throw new BusinessException(ErrorCode.INVITE_CREATE_FAILED);
        }
    }

    /** TOKEN_CIPHERTEXT 만들기 */
    public String encrypt(String token) {
        requireKey();
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] sealed = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
            return ENCODER.encodeToString(ByteBuffer.allocate(IV_BYTES + sealed.length).put(iv).put(sealed).array());
        } catch (GeneralSecurityException e) {
            log.warn("초대 링크 토큰을 암호화하지 못했습니다: {}", e.getClass().getSimpleName());
            throw new BusinessException(ErrorCode.INVITE_CREATE_FAILED);
        }
    }

    /** TOKEN_CIPHERTEXT 풀기 (소유자 확인 뒤에만). 키가 바뀌었거나 값이 깨졌으면 INVITE_CREATE_FAILED */
    public String decrypt(String ciphertext) {
        return tryDecrypt(ciphertext).orElseThrow(() -> new BusinessException(ErrorCode.INVITE_CREATE_FAILED));
    }

    /**
     * COL-01-01 지금 링크 다시 보여 주기용. 키가 없거나, 다른 키로 만든 링크이거나(공용 DB), 값이 깨졌으면
     * 운영 로그(값 없이)만 남기고 빈 값. 화면은 링크 대신 안내 + [링크 폐기]로 빠져나온다.
     */
    public Optional<String> tryDecrypt(String ciphertext) {
        if (key == null) {
            log.warn("INVITE_TOKEN_SECRET이 비어 있어 초대 링크를 다시 보여 줄 수 없습니다");
            return Optional.empty();
        }
        try {
            byte[] all = DECODER.decode(ciphertext);
            if (all.length <= IV_BYTES) {
                throw new IllegalArgumentException("암호문 길이");
            }
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, all, 0, IV_BYTES));
            return Optional.of(new String(cipher.doFinal(all, IV_BYTES, all.length - IV_BYTES), StandardCharsets.UTF_8));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            log.warn("초대 링크 암호문을 풀지 못했습니다: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 없음", e); // JDK에 항상 있음
        }
    }
}
