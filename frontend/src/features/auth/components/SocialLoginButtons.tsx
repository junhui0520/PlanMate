import { useEffect, useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { useToast } from '../../../shared/hooks/useToast';
import { socialLoginFailedMessage, startSocialLogin } from '../api/authApi';
import type { SocialProvider } from '../api/authApi';
// 각 회사 공식 배포 파일을 내용 수정 없이 그대로 둔다 (features/auth/assets)
import kakaoSymbol from '../assets/kakao-login-symbol.svg'; // 카카오 로그인 리소스 SVG/kakao_login_light.svg
import naverIcon from '../assets/naver-login-icon.png'; // NAVER_login_KR.zip NAVER_login_Light_KR_green_icon_H48.png

// 버튼 순서 (Figma A-01). Apple은 제외(11/29 결정, v34)
const PROVIDERS: readonly SocialProvider[] = ['kakao', 'naver', 'google'];

// 버튼 전체 문구 (각 회사 로그인 버튼 가이드의 기본 문구).
// 실패·취소 문구는 authApi의 SOCIAL_PROVIDER_LABELS("구글 로그인에 실패했어요")를 그대로 쓴다.
const BUTTON_LABELS: Readonly<Record<SocialProvider, string>> = {
  kakao: '카카오 로그인',
  naver: '네이버 로그인',
  google: 'Google 계정으로 로그인',
};

// 구글 공식 4색 "G" (Google 로그인 버튼 배포 SVG와 같은 path, 색·모양을 바꾸지 않음). 로고 20px
function GoogleLogo() {
  return (
    <svg width="20" height="20" viewBox="0 0 48 48" aria-hidden="true" focusable="false">
      <path
        fill="#EA4335"
        d="M24 9.5c3.54 0 6.71 1.22 9.21 3.6l6.85-6.85C35.9 2.38 30.47 0 24 0 14.62 0 6.51 5.38 2.56 13.22l7.98 6.19C12.43 13.72 17.74 9.5 24 9.5z"
      />
      <path
        fill="#4285F4"
        d="M46.98 24.55c0-1.57-.15-3.09-.38-4.55H24v9.02h12.94c-.58 2.96-2.26 5.48-4.78 7.18l7.73 6c4.51-4.18 7.09-10.36 7.09-17.65z"
      />
      <path
        fill="#FBBC05"
        d="M10.53 28.59c-.48-1.45-.76-2.99-.76-4.59s.27-3.14.76-4.59l-7.98-6.19C.92 16.46 0 20.12 0 24c0 3.88.92 7.54 2.56 10.78l7.97-6.19z"
      />
      <path
        fill="#34A853"
        d="M24 48c6.48 0 11.93-2.13 15.89-5.81l-7.73-6c-2.15 1.45-4.92 2.3-8.16 2.3-6.26 0-11.57-4.22-13.47-9.91l-7.98 6.19C6.51 42.62 14.62 48 24 48z"
      />
    </svg>
  );
}

// 버튼 왼쪽 로고. 카카오·네이버는 공식 파일 그대로(<img>), 구글은 공식 G SVG.
// 카카오·네이버 파일은 버튼 색과 같은 원 안에 로고가 있어서, 원은 안 보이고 말풍선·N만 보인다.
// 표시 크기·여백은 global.css pm-auth__social-logo (보이는 로고 기준으로 맞춤)
function ProviderLogo({ provider }: { provider: SocialProvider }) {
  return (
    <span className="pm-auth__social-logo">
      {provider === 'google' ? (
        <GoogleLogo />
      ) : (
        <img src={provider === 'kakao' ? kakaoSymbol : naverIcon} alt="" aria-hidden="true" />
      )}
    </span>
  );
}

export interface SocialLoginButtonsProps {
  returnTo: string | null; // 로그인 화면 주소의 returnTo 원문 (서버·콜백 화면이 허용 규칙으로 다시 거른다)
  disabled?: boolean; // 이메일 로그인 처리 중
}

/**
 * 소셜 로그인 버튼 3개 (Figma A-01, ACC-03-01). 문구·색·로고는 각 회사 가이드대로(global.css pm-auth__social-btn--*):
 * 카카오 로그인 디자인 가이드, 네이버 로그인 버튼 사용 가이드(BI), Google 로그인 브랜드 가이드.
 * 누르면 세 버튼을 모두 잠그고(중복 버튼 비활성) 서버에서 인증 주소를 받아 그 제공자 화면으로 이동한다.
 * 실패하면 잠금을 풀고 로그인 화면에 머문다. 인증 주소는 이동에만 쓰고 출력·저장하지 않는다.
 * 제공자 화면에서 뒤로 가기로 돌아오면(bfcache 복원) 잠금을 푼다 — 카카오는 동의 화면에 취소 버튼이 없다.
 */
export function SocialLoginButtons({ returnTo, disabled = false }: SocialLoginButtonsProps) {
  const toast = useToast();
  const [pending, setPending] = useState<SocialProvider | null>(null);

  useEffect(() => {
    const handlePageShow = (event: PageTransitionEvent) => {
      if (event.persisted) setPending(null);
    };
    window.addEventListener('pageshow', handlePageShow);
    return () => window.removeEventListener('pageshow', handlePageShow);
  }, []);

  const handleStart = async (provider: SocialProvider) => {
    if (pending !== null || disabled) return;
    setPending(provider);
    try {
      const { authorizationUrl } = await startSocialLogin(provider, returnTo);
      window.location.assign(authorizationUrl); // 페이지를 떠나므로 잠금은 그대로 둔다
    } catch (error) {
      setPending(null);
      // 서버 오류는 응답 문구 그대로(키 없음이면 그 제공자 실패 문구), 네트워크(status 0)·문구 없음은 제공자 실패 문구
      const serverMessage = error instanceof ApiError && error.status !== 0 ? error.message : '';
      toast.show({ message: serverMessage || socialLoginFailedMessage(provider), type: 'error' });
    }
  };

  return (
    <div className="pm-auth__social">
      {PROVIDERS.map((provider) => (
        <Button
          key={provider}
          variant="secondary"
          className={`pm-auth__wide pm-auth__social-btn pm-auth__social-btn--${provider}`}
          disabled={disabled || pending !== null}
          aria-busy={pending === provider || undefined}
          onClick={() => void handleStart(provider)}
        >
          <ProviderLogo provider={provider} />
          {BUTTON_LABELS[provider]}
        </Button>
      ))}
    </div>
  );
}
