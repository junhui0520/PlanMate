package com.planmate.member.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.file.ImageStorage;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.member.dto.MyInfoResponse;
import com.planmate.member.entity.Member;
import com.planmate.member.entity.MemberProfileImage;
import com.planmate.member.repository.MemberProfileImageRepository;
import com.planmate.member.repository.MemberRepository;

import lombok.RequiredArgsConstructor;

/**
 * 프로필 사진을 DB(MEMBER_PROFILE_IMAGE)에 저장·교체하고 보여 준다 (ACC-05-01, 12/07). D 게시물 사진(PostImageService)과 같은 모양.
 * - 형식(jpg·png·webp, 파일 앞부분 내용으로 판정)·크기(5MB) 검사. 문구는 공통 IMAGE_INVALID_TYPE·IMAGE_TOO_LARGE.
 * - 사진 주소: /api/members/me/profile-image?v={저장 시각}. 사진을 바꾸면 v가 바뀌어 예전 사진이 남아 보이지 않는다.
 * - 보기: 로그인 회원 본인 사진만(주소에 회원 ID가 없어 남의 사진은 부를 수 없다).
 * - 사진 삭제는 없다(정의서에 없음). 회원 행이 지워지면 DB가 사진 행도 지운다(FK ON DELETE CASCADE).
 * 형식 판정은 D PostImageService.detectContentType과 같다(다른 파트 파일이라 복사, 나중에 common/file로 합칠 수 있음).
 */
@Service
@RequiredArgsConstructor
public class ProfileImageService {

    static final long MAX_BYTES = 5L * 1024 * 1024; // 12/04 팀 결정 1장 5MB (화면 IMAGE_MAX_BYTES와 같은 값)
    static final String URL_PREFIX = "/api/members/me/profile-image?v=";
    private static final DateTimeFormatter VERSION = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    private final MemberProfileImageRepository memberProfileImageRepository;
    private final MemberRepository memberRepository;
    private final ImageStorage imageStorage; // 공통: 예전 방식(/api/images/profile/…) 사진 파일 지우기 (새 주소는 그냥 넘어감)

    /** 검사를 통과한 사진 (내용·형식) */
    public record CheckedImage(byte[] data, String contentType) {
    }

    /** 보여 줄 사진 */
    public record ProfileImage(byte[] data, String contentType) {
    }

    /**
     * 형식·크기 검사. DB에 아무것도 쓰기 전에 부른다.
     * 빈 파일 INVALID_INPUT, 5MB 넘음 IMAGE_TOO_LARGE, jpg·png·webp가 아님 IMAGE_INVALID_TYPE (이름·Content-Type은 믿지 않음).
     */
    public CheckedImage check(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        if (file.getSize() > MAX_BYTES) {
            throw new BusinessException(ErrorCode.IMAGE_TOO_LARGE);
        }
        byte[] data;
        try {
            data = file.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("사진 읽기 실패", e);
        }
        if (data.length == 0) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        if (data.length > MAX_BYTES) {
            throw new BusinessException(ErrorCode.IMAGE_TOO_LARGE);
        }
        return new CheckedImage(data, detectContentType(data));
    }

    /**
     * ACC-05-01 프로필 사진 저장·교체 (PUT /api/members/me/profile-image). 회원 ID는 컨트롤러가 로그인 세션으로 정해 넘긴다.
     * 옛 사진 행을 지우고 새로 넣은 뒤 MEMBER.PROFILE_IMAGE_URL을 새 주소로 바꾼다.
     * 옛 값이 예전 방식 파일(/api/images/profile/…)이면 저장이 성공(commit)한 뒤 그 파일을 지운다.
     * 회원 행이 없으면 LOGIN_REQUIRED (MemberService와 같은 방식). 성공 문구는 없다.
     */
    @Transactional
    public MyInfoResponse save(Long memberId, CheckedImage image) {
        Member member = memberRepository.findById(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.LOGIN_REQUIRED));
        LocalDateTime now = DateTimeUtil.now();
        String oldUrl = member.getProfileImageUrl();

        memberProfileImageRepository.deleteByMemberId(memberId); // 있으면 옛 사진을 먼저 지우고 새로 넣는다 (회원당 1장)
        memberProfileImageRepository.save(MemberProfileImage.of(memberId, image.data(), image.contentType(), now));
        member.changeProfileImage(urlOf(now), now);

        imageStorage.deleteAfterCommit(oldUrl); // 예전 방식 파일만 지움. null·새 주소는 ImageStorage가 아무것도 하지 않는다
        return MyInfoResponse.from(member);
    }

    /** ACC-05-01 내 프로필 사진 보기 (GET /api/members/me/profile-image). 사진이 없으면 RESOURCE_NOT_ACCESSIBLE */
    @Transactional(readOnly = true)
    public ProfileImage load(Long memberId) {
        MemberProfileImage image = memberProfileImageRepository.findById(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        return new ProfileImage(image.getImageData(), image.getContentType());
    }

    static String urlOf(LocalDateTime savedAt) {
        return URL_PREFIX + VERSION.format(savedAt);
    }

    // 파일 앞부분 내용으로 형식 판정: jpg(FF D8 FF) · png(89 PNG 0D 0A 1A 0A) · webp(RIFF....WEBP)
    static String detectContentType(byte[] head) {
        if (head.length >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (head.length >= 8 && Arrays.equals(Arrays.copyOf(head, 8),
                new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'})) {
            return "image/png";
        }
        if (head.length >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') {
            return "image/webp";
        }
        throw new BusinessException(ErrorCode.IMAGE_INVALID_TYPE);
    }
}
