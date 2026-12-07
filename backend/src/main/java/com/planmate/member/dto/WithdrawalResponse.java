package com.planmate.member.dto;

import com.planmate.member.entity.Member;
import com.planmate.member.entity.WithdrawalJob;

/**
 * 탈퇴 확정 결과 (ACC-06-03·04). 약속: contracts/member.yaml POST /api/members/me/withdrawal
 * - DONE: 탈퇴 완료. unlinkStatus = 소셜 연결 해제 결과(이메일 회원 NOT_NEEDED). authorizationUrl은 null
 * - PROVIDER_CHECK_REQUIRED: 네이버·구글 회원. 아직 탈퇴하지 않았고, 화면이 authorizationUrl(제공자 로그인)로 이동해 본인 계정을 확인하면
 *   콜백에서 탈퇴한다(contracts/auth.yaml callback WITHDRAWN). unlinkStatus는 null
 * - provider: 회원 가입 방식(EMAIL·KAKAO·NAVER·GOOGLE). 화면 안내의 제공자 이름에 쓴다
 */
public record WithdrawalResponse(Result result, String provider, String authorizationUrl, String unlinkStatus) {

    public enum Result { DONE, PROVIDER_CHECK_REQUIRED }

    public static WithdrawalResponse done(Member.Provider provider, WithdrawalJob.UnlinkStatus unlinkStatus) {
        return new WithdrawalResponse(Result.DONE, provider.name(), null, unlinkStatus.name());
    }

    public static WithdrawalResponse providerCheckRequired(Member.Provider provider, String authorizationUrl) {
        return new WithdrawalResponse(Result.PROVIDER_CHECK_REQUIRED, provider.name(), authorizationUrl, null);
    }

    // 인증 주소에는 state가 들어 있어 로그에 남기지 않는다
    @Override
    public String toString() {
        return "WithdrawalResponse[result=" + result + ", provider=" + provider + ", authorizationUrl="
                + (authorizationUrl == null ? null : "***") + ", unlinkStatus=" + unlinkStatus + "]";
    }
}
