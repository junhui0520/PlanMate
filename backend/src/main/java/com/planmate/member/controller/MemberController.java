package com.planmate.member.controller;

import com.planmate.admin.service.MemberRestrictionService;
import com.planmate.common.file.ImageFileChecker;
import com.planmate.common.response.ApiResponse;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.member.dto.HomeAddressRequest;
import com.planmate.member.dto.HomeAddressResponse;
import com.planmate.member.dto.MyInfoResponse;
import com.planmate.member.dto.MyRestrictionResponse;
import com.planmate.member.dto.ProfileUpdateRequest;
import com.planmate.member.service.HomeAddressLocator;
import com.planmate.member.service.HomeAddressService;
import com.planmate.member.service.MemberService;
import com.planmate.member.service.ProfileImageService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;

/**
 * 내 정보 (ACC-05), 내 커뮤니티 이용 제한 (ADM-01-04 안내 띠). 약속: contracts/member.yaml
 * 로그인 회원 본인만 쓴다. 이용 제한 회원도 쓸 수 있다(이용 제한은 커뮤니티에만 적용).
 * 프로필 사진은 multipart로 올리고 DB(MEMBER_PROFILE_IMAGE)에 둔다(12/07). 보기 GET도 로그인 필요(img 태그에 세션 쿠키가 같이 감).
 */
@RestController
@RequestMapping("/api/members/me")
@RequiredArgsConstructor
public class MemberController {

    private final AccountStatusChecker accountStatusChecker;
    private final HomeAddressService homeAddressService;
    private final HomeAddressLocator homeAddressLocator;
    private final MemberService memberService;
    private final ProfileImageService profileImageService; // ACC-05-01 프로필 사진 (DB)
    private final MemberRestrictionService memberRestrictionService; // ADM-01-04 내 이용 제한 (A admin)

    // ACC-05-01 내 정보 (닉네임·프로필 사진·가입 방식·이메일 가입 회원의 이메일)
    @GetMapping
    public ApiResponse<MyInfoResponse> getMyInfo() {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(memberService.findMyInfo(memberId));
    }

    // ACC-05-01 닉네임 수정: 입력 검사 → 로그인 확인 → 저장. "닉네임 변경 완료"는 화면이 띄운다
    @PatchMapping("/profile")
    public ApiResponse<MyInfoResponse> updateProfile(@Valid @RequestBody ProfileUpdateRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(memberService.updateProfile(memberId, request));
    }

    // ACC-05-01 프로필 사진 올리기·바꾸기 (multipart, 파일 칸 image): 로그인 확인 → 형식·크기 검사 → DB 저장. 성공 문구 없음
    @PutMapping(value = "/profile-image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<MyInfoResponse> uploadProfileImage(@RequestPart("image") MultipartFile image) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        ImageFileChecker.CheckedImage checked = profileImageService.check(image);
        return ApiResponse.ok(profileImageService.save(memberId, checked));
    }

    // ACC-05-01 내 프로필 사진 (DB). 본인 것만. 주소의 ?v=는 사진을 바꿀 때마다 달라져서 캐시는 브라우저에만 1시간
    @GetMapping("/profile-image")
    public ResponseEntity<byte[]> getProfileImage() {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        ProfileImageService.ProfileImage image = profileImageService.load(memberId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(image.contentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .body(image.data());
    }

    // ACC-05-02 내 집 주소. 등록 전(옛 회원)이면 data null
    @GetMapping("/home-address")
    public ApiResponse<HomeAddressResponse> getHomeAddress() {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(homeAddressService.find(memberId).orElse(null));
    }

    // ADM-01-04 내 커뮤니티 이용 제한 (커뮤니티 안내 띠). 지금 제한이 없으면 data null. 관리자 메모는 주지 않는다
    @GetMapping("/restriction")
    public ApiResponse<MyRestrictionResponse> getMyRestriction() {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        return ApiResponse.ok(memberRestrictionService.findMyActive(memberId).orElse(null));
    }

    // ACC-05-02 집 주소 등록·수정: 입력 검사 → 로그인 확인 → 위치 확인(트랜잭션 밖) → 저장. "저장 완료"는 화면이 띄운다
    @PutMapping("/home-address")
    public ApiResponse<HomeAddressResponse> saveHomeAddress(@Valid @RequestBody HomeAddressRequest request) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        homeAddressLocator.requireLocated(request);
        return ApiResponse.ok(homeAddressService.save(memberId, request));
    }
}
