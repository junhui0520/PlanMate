import { useEffect, useState } from 'react';
import { Navigate, useLocation, useNavigate, useParams } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Loading } from '../../../shared/components/Loading';
import { useToast } from '../../../shared/hooks/useToast';
import { takeInviteReturnPath } from '../../participant/pendingInvite';
import {
  isSocialProvider,
  socialLoginCallback,
  socialLoginCanceledMessage,
  socialLoginFailedMessage,
} from '../api/authApi';
import type { LoginResponse, SocialProvider } from '../api/authApi';
import { applyLogin, resolveReturnTo } from '../hooks/useAuth';

// 콜백 주소에서 한 번만 읽는 값. 메모리에만 두고 출력·저장하지 않는다
interface CallbackParams {
  code: string | null;
  state: string | null;
  error: string | null;
}

type CallbackOutcome =
  | { kind: 'loggedIn'; member: LoginResponse; returnTo: string | null }
  | { kind: 'signupRequired' }
  | { kind: 'failed'; message: string };

/*
 * 같은 콜백은 한 번만 처리한다 (ACC-03-01 인가 코드·state 일회 사용, StrictMode effect 두 번 실행 대비).
 * 키는 제공자 + code(없으면 error 값). 결과로 토스트·이동을 한 뒤 바로 지운다.
 */
const callbackOutcomes = new Map<string, Promise<CallbackOutcome>>();

function readCallbackParams(search: string): CallbackParams {
  const query = new URLSearchParams(search);
  return { code: query.get('code'), state: query.get('state'), error: query.get('error') };
}

function callbackKey(provider: SocialProvider, params: CallbackParams): string {
  return `${provider}|${params.code ?? ''}|${params.error ?? ''}`;
}

// 콜백 하나를 처리해 결과를 만든다. 취소·제공자 오류·값 없음은 서버를 부르지 않는다
function resolveCallback(provider: SocialProvider, params: CallbackParams): Promise<CallbackOutcome> {
  if (params.error === 'access_denied') {
    return Promise.resolve({ kind: 'failed', message: socialLoginCanceledMessage(provider) });
  }
  if (params.error || !params.code || !params.state) {
    return Promise.resolve({ kind: 'failed', message: socialLoginFailedMessage(provider) });
  }
  return socialLoginCallback(provider, params.code, params.state).then(
    (response): CallbackOutcome => {
      if (response.result === 'SIGNUP_REQUIRED') return { kind: 'signupRequired' };
      if (response.member) return { kind: 'loggedIn', member: response.member, returnTo: response.returnTo };
      return { kind: 'failed', message: socialLoginFailedMessage(provider) };
    },
    (error: unknown): CallbackOutcome => {
      // 서버 문구 그대로(그 제공자 실패, "이용할 수 없는 계정이에요." 등), 네트워크·문구 없음은 제공자 실패 문구
      const serverMessage = error instanceof ApiError && error.status !== 0 ? error.message : '';
      return { kind: 'failed', message: serverMessage || socialLoginFailedMessage(provider) };
    },
  );
}

function getCallbackOutcome(provider: SocialProvider, params: CallbackParams): Promise<CallbackOutcome> {
  const key = callbackKey(provider, params);
  let outcome = callbackOutcomes.get(key);
  if (!outcome) {
    outcome = resolveCallback(provider, params);
    callbackOutcomes.set(key, outcome);
  }
  return outcome;
}

/**
 * 소셜 인증 복귀 화면 (/oauth/callback/:provider, 레이아웃 없음, ACC-03-01). Figma 디자인이 없어 Loading만 보여 준다.
 * - code·state·error는 첫 렌더에 한 번만 읽고 바로 주소창에서 지운다(기록·새로고침에 남지 않게).
 * - error=access_denied(사용자 취소): 서버를 부르지 않고 "{제공자} 로그인을 취소했어요." → 로그인 화면.
 * - 그 밖의 error·값 없음: "{제공자} 로그인에 실패했어요. 다시 시도해 주세요." → 로그인 화면.
 * - LOGGED_IN: 로그인 상태에 넣고 허용된 returnTo 또는 기본 주소로. SIGNUP_REQUIRED: 소셜 최초 가입 화면으로.
 * 이 화면은 로그인 상태(useAuth)를 읽지 않아 '이미 로그인' 이동이 먼저 일어나지 않는다(4.2-28).
 */
export function OAuthCallbackPage() {
  const { provider } = useParams();
  const location = useLocation();
  const navigate = useNavigate();
  const toast = useToast();
  // 첫 렌더 주소에서 한 번만 읽는다(지운 뒤 다시 읽지 않음)
  const [params] = useState<CallbackParams>(() => readCallbackParams(location.search));
  const knownProvider = isSocialProvider(provider) ? provider : null;

  // 주소창에서 code·state·error 지우기
  const hasQuery = location.search !== '';
  useEffect(() => {
    if (knownProvider && hasQuery) navigate({ pathname: location.pathname, search: '' }, { replace: true });
  }, [knownProvider, hasQuery, location.pathname, navigate]);

  useEffect(() => {
    if (!knownProvider) return;
    let active = true;
    const key = callbackKey(knownProvider, params);
    void getCallbackOutcome(knownProvider, params).then((outcome) => {
      // 정리된 effect(StrictMode 첫 실행 등)는 아무것도 하지 않고, 지금 effect 하나만 토스트·이동한다
      if (!active) return;
      callbackOutcomes.delete(key);
      if (outcome.kind === 'loggedIn') {
        applyLogin(outcome.member);
        // 초대 화면에서 온 로그인이면 그 초대 화면으로 먼저 (COL-02-01, sessionStorage)
        navigate(takeInviteReturnPath() ?? resolveReturnTo(outcome.returnTo, outcome.member), { replace: true });
      } else if (outcome.kind === 'signupRequired') {
        navigate('/signup/social', { replace: true });
      } else {
        toast.show({ message: outcome.message, type: 'error' });
        navigate('/login', { replace: true });
      }
    });
    return () => {
      active = false;
    };
  }, [knownProvider, params, navigate, toast]);

  if (!knownProvider) {
    return <Navigate to="/login" replace />;
  }

  return (
    <div className="pm-auth" aria-busy="true">
      <div className="pm-auth__card">
        <Loading variant="line" />
      </div>
    </div>
  );
}
