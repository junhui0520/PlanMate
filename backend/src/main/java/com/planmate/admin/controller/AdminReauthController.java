package com.planmate.admin.controller;

import com.planmate.admin.dto.ReauthRequest;
import com.planmate.admin.service.ReauthService;
import com.planmate.common.response.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 본인 재확인 (ACC-07-03). 약속: contracts/admin.yaml
 * 이용 제한(ADM-01)·신고 처리(ADM-02)가 같이 쓰므로 회원 컨트롤러와 따로 둔다.
 */
@RestController
@RequestMapping("/api/admin/reauth")
@RequiredArgsConstructor
public class AdminReauthController {

    private final ReauthService reauthService;

    // ACC-07-03 비밀번호 확인 → 5분 동안 운영 조치 가능
    @PostMapping
    public ApiResponse<Void> reauth(@Valid @RequestBody ReauthRequest request) {
        reauthService.reauthenticate(request);
        return ApiResponse.ok();
    }
}
