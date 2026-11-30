import { useEffect, useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { useToast } from '../../../shared/hooks/useToast';
import { SOCIAL_PROVIDER_LABELS, socialLoginFailedMessage, startSocialLogin } from '../api/authApi';
import type { SocialProvider } from '../api/authApi';

// 버튼 순서 (Figma A-01). Apple은 제외(11/29 결정, v34)
const PROVIDERS: readonly SocialProvider[] = ['kakao', 'naver', 'google'];

export interface SocialLoginButtonsProps {
  returnTo: string | null; // 로그인 화면 주소의 returnTo 원문 (서버·콜백 화면이 허용 규칙으로 다시 거른다)
  disabled?: boolean; // 이메일 로그인 처리 중
}

/**
 * 소셜 로그인 버튼 3개 (Figma A-01, ACC-03-01).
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
          className="pm-auth__wide"
          disabled={disabled || pending !== null}
          aria-busy={pending === provider || undefined}
          onClick={() => void handleStart(provider)}
        >
          {SOCIAL_PROVIDER_LABELS[provider]}로 시작하기
        </Button>
      ))}
    </div>
  );
}
