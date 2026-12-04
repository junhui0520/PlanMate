import { useState } from 'react';
import type { FormEvent } from 'react';
import { Link, Navigate, useNavigate, useSearchParams } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Input } from '../../../shared/components/Input';
import { Loading } from '../../../shared/components/Loading';
import { useToast } from '../../../shared/hooks/useToast';
import { takeInviteReturnPath } from '../../participant/pendingInvite';
import { PasswordInput } from '../components/PasswordInput';
import { SocialLoginButtons } from '../components/SocialLoginButtons';
import { getDefaultPath, login, resolveReturnTo, useAuth } from '../hooks/useAuth';

// ACC-02-01 예외·오류 안내 문구 (Figma A-01 상태 창)
const MSG_LOGIN_FAILED = '이메일 또는 비밀번호를 확인해 주세요.';
const MSG_ATTEMPTS_LIMITED = '로그인 시도가 많아요. 잠시 후 다시 시도해 주세요.';
const MSG_ACCOUNT_UNAVAILABLE = '이용할 수 없는 계정이에요.';
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';

// 실패 응답 code → 안내 문구
function loginErrorMessage(error: unknown): string {
  if (!(error instanceof ApiError)) return MSG_REQUEST_FAILED;
  switch (error.code) {
    case 'LOGIN_FAILED':
    case 'INVALID_INPUT':
      return MSG_LOGIN_FAILED;
    case 'LOGIN_ATTEMPTS_LIMITED':
      return MSG_ATTEMPTS_LIMITED;
    case 'ACCOUNT_UNAVAILABLE':
      return MSG_ACCOUNT_UNAVAILABLE;
    default:
      return MSG_REQUEST_FAILED; // 500·네트워크(status 0)·두 번째 CSRF 거부
  }
}

/**
 * A-01 로그인 화면 (ACC-02-01).
 * 성공하면 허용된 returnTo 또는 기본 주소로 이동한다(결정 8). 성공 안내는 없고, 하려던 동작을 자동으로 실행하지 않는다.
 * 실패하면 이메일은 두고 비밀번호 칸만 비운다.
 */
export function LoginPage() {
  const { status, member } = useAuth();
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const toast = useToast();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  // 로그인 성공 뒤에도 true로 둔다(아래 '이미 로그인' 이동이 returnTo 이동보다 먼저 일어나지 않게)
  const [submitting, setSubmitting] = useState(false);

  if (status === 'loading') {
    return (
      <div className="pm-auth">
        <div className="pm-auth__card">
          <Loading variant="line" />
        </div>
      </div>
    );
  }
  // 로그인 상태로 /login에 오면 기본 주소로 (결정 8)
  if (member && !submitting) {
    return <Navigate to={getDefaultPath(member)} replace />;
  }

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (submitting) return;
    // 빈 칸이면 서버를 부르지 않는다 (이메일은 앞뒤 공백을 지우고 판단, 비밀번호는 trim하지 않음)
    if (email.trim() === '' || password === '') {
      toast.show({ message: MSG_LOGIN_FAILED, type: 'error' });
      return;
    }
    setSubmitting(true);
    try {
      const loggedIn = await login(email, password);
      // 초대 화면에서 온 로그인이면 그 초대 화면으로 먼저 (COL-02-01, sessionStorage)
      navigate(takeInviteReturnPath() ?? resolveReturnTo(searchParams.get('returnTo'), loggedIn), { replace: true });
    } catch (error) {
      setPassword('');
      setSubmitting(false);
      toast.show({ message: loginErrorMessage(error), type: 'error' });
    }
  };

  return (
    <div className="pm-auth">
      <form className="pm-auth__card" onSubmit={handleSubmit} noValidate>
        <h1 className="pm-auth__title">로그인</h1>
        <Input
          label="이메일"
          type="text"
          inputMode="email"
          placeholder="name@example.com"
          autoComplete="username"
          value={email}
          onValueChange={setEmail}
          disabled={submitting}
        />
        <PasswordInput
          label="비밀번호"
          placeholder="비밀번호"
          autoComplete="current-password"
          value={password}
          onValueChange={setPassword}
          disabled={submitting}
        />
        {/* 처리 중에는 잠그기만 하고 문구는 그대로 */}
        <Button type="submit" className="pm-auth__wide" loading={submitting}>
          로그인
        </Button>
        <div className="pm-auth__links">
          <Link to="/signup" className="pm-btn pm-btn--text">
            회원가입
          </Link>
          <span aria-hidden="true">|</span>
          <Link to="/password/find" className="pm-btn pm-btn--text">
            비밀번호 찾기
          </Link>
        </div>
        <hr className="pm-auth__divider" />
        <SocialLoginButtons returnTo={searchParams.get('returnTo')} disabled={submitting} />
      </form>
    </div>
  );
}
