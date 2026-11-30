import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { Navigate, useNavigate } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Loading } from '../../../shared/components/Loading';
import { useToast } from '../../../shared/hooks/useToast';
import { isValidPassword } from '../../../shared/utils/validation';
import { clearPasswordResetTicket, readPasswordResetTicket, resetPassword } from '../api/authApi';
import type { PasswordResetTicket } from '../api/authApi';
import { PasswordInput } from '../components/PasswordInput';
import { clearAuth, getDefaultPath, useAuth } from '../hooks/useAuth';

// ACC-04-03 문구 (규칙 문구는 A-02 가입·backend와 같음)
const MSG_PASSWORD = '비밀번호는 영문·숫자·특수문자를 모두 포함해 8~64자로 입력해 주세요.';
const MSG_PASSWORD_CONFIRM = '새 비밀번호와 확인값이 일치하지 않아요.';
const MSG_RESET_EXPIRED = '인증 시간이 지났어요. 처음부터 다시 진행해 주세요.';
const MSG_SAME_AS_CURRENT = '현재 비밀번호와 다른 비밀번호를 입력해 주세요.';
const MSG_CHANGE_FAILED = '비밀번호를 변경하지 못했어요. 다시 시도해 주세요.';
const MSG_DONE = '비밀번호 변경 완료. 다시 로그인해 주세요.';
const MSG_INVALID_INPUT = '입력값을 확인해 주세요.';
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';

type FieldName = 'newPassword' | 'newPasswordConfirm';
type FieldErrors = Partial<Record<FieldName, string>>;

// 재설정 400 fieldErrors의 field -> 화면 칸 (email·confirmToken은 칸 없음, contracts/auth.yaml '필드 오류')
const SERVER_FIELD_MAP: Readonly<Record<string, FieldName>> = {
  newPassword: 'newPassword',
  newPasswordConfirmed: 'newPasswordConfirm',
};

function passwordError(value: string): string | undefined {
  return isValidPassword(value) ? undefined : MSG_PASSWORD;
}

function passwordConfirmError(password: string, confirm: string): string | undefined {
  return password === confirm ? undefined : MSG_PASSWORD_CONFIRM;
}

function isCode(error: unknown, code: string): error is ApiError {
  return error instanceof ApiError && error.code === code;
}

/**
 * A-05 새 비밀번호 설정 화면 (/password/reset, ACC-04-03 2단계).
 * A-04에서 번호 확인에 성공해 화면 메모리에 확인값이 있을 때만 쓸 수 있다.
 * 없거나 만료면(새로고침·주소 직접 입력) "인증 시간이 지났어요. 처음부터 다시 진행해 주세요." -> /password/find.
 * 성공하면 확인값·입력값을 비우고 "비밀번호 변경 완료. 다시 로그인해 주세요." -> 로그인 화면(자동 로그인 없음).
 */
export function PasswordResetPage() {
  const { status, member } = useAuth();
  const navigate = useNavigate();
  const toast = useToast();
  // 처음 그릴 때 한 번만 읽는다 (읽기는 지우지 않음)
  const [ticket] = useState<PasswordResetTicket | null>(() => readPasswordResetTicket());
  const [newPassword, setNewPassword] = useState('');
  const [newPasswordConfirm, setNewPasswordConfirm] = useState('');
  const [errors, setErrors] = useState<FieldErrors>({});
  // 성공 뒤에도 true로 둔다(이동 전에 다시 누르지 않게)
  const [submitting, setSubmitting] = useState(false);
  // 확인값 없음 안내는 한 번만 (StrictMode에서 효과가 두 번 실행돼도)
  const missingHandledRef = useRef(false);

  const missingTicket = status === 'ready' && member === null && ticket === null;
  useEffect(() => {
    if (!missingTicket || missingHandledRef.current) return;
    missingHandledRef.current = true;
    toast.show({ message: MSG_RESET_EXPIRED, type: 'error' });
    navigate('/password/find', { replace: true });
  }, [missingTicket, navigate, toast]);

  const loadingCard = (
    <div className="pm-auth">
      <div className="pm-auth__card pm-auth__card--social">
        <Loading variant="line" />
      </div>
    </div>
  );

  if (status === 'loading') return loadingCard;
  // 로그인 상태로 오면 기본 주소로 (결정 8, ⑩)
  if (member) {
    return <Navigate to={getDefaultPath(member)} replace />;
  }
  if (!ticket) return loadingCard; // 위 효과가 /password/find로 보낸다

  const setFieldError = (field: FieldName, message: string | undefined) => {
    setErrors((current) => ({ ...current, [field]: message }));
  };

  // 확인값이 끝났을 때: 비우고 처음부터 (RESET_EXPIRED·만료)
  const restartFromFind = () => {
    clearPasswordResetTicket();
    toast.show({ message: MSG_RESET_EXPIRED, type: 'error' });
    navigate('/password/find', { replace: true });
  };

  // ===== 새 비밀번호·확인 (A-F01): blur·제출 때 검사, 오류가 보이는 동안은 입력마다 다시 검사 (A-02와 같음) =====
  const handleNewPasswordChange = (value: string) => {
    setNewPassword(value);
    if (errors.newPassword) setFieldError('newPassword', passwordError(value));
    if (errors.newPasswordConfirm) setFieldError('newPasswordConfirm', passwordConfirmError(value, newPasswordConfirm));
  };

  const handleNewPasswordBlur = () => {
    if (newPassword !== '') setFieldError('newPassword', passwordError(newPassword));
  };

  const handleConfirmChange = (value: string) => {
    setNewPasswordConfirm(value);
    if (errors.newPasswordConfirm) setFieldError('newPasswordConfirm', passwordConfirmError(newPassword, value));
  };

  const handleConfirmBlur = () => {
    if (newPasswordConfirm !== '') {
      setFieldError('newPasswordConfirm', passwordConfirmError(newPassword, newPasswordConfirm));
    }
  };

  const canSubmit =
    passwordError(newPassword) === undefined &&
    passwordConfirmError(newPassword, newPasswordConfirm) === undefined &&
    !submitting;

  // 서버 필드 오류를 칸 아래에. 칸이 없는 오류(email·confirmToken)가 있거나 목록이 비면 true
  const applyServerFieldErrors = (error: ApiError): boolean => {
    const next: FieldErrors = {};
    let unmapped = error.fieldErrors.length === 0;
    for (const fieldError of error.fieldErrors) {
      const field = SERVER_FIELD_MAP[fieldError.field];
      if (field) {
        next[field] ??= fieldError.message;
      } else {
        unmapped = true;
      }
    }
    setErrors((current) => ({ ...current, ...next }));
    return unmapped;
  };

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (submitting) return;
    // 제출 때 다시 검사 (버튼이 막혀 있어도 Enter 등으로 들어오는 경우 대비)
    const nextErrors: FieldErrors = {
      newPassword: passwordError(newPassword),
      newPasswordConfirm: passwordConfirmError(newPassword, newPasswordConfirm),
    };
    setErrors(nextErrors);
    if (!canSubmit) return;
    // 5분이 지났으면 서버를 부르지 않고 처음부터
    const current = readPasswordResetTicket();
    if (!current) {
      restartFromFind();
      return;
    }

    setSubmitting(true);
    try {
      await resetPassword({
        email: current.email,
        confirmToken: current.confirmToken,
        newPassword,
        newPasswordConfirm,
      });
      clearPasswordResetTicket();
      setNewPassword('');
      setNewPasswordConfirm('');
      clearAuth(); // 서버가 그 회원의 모든 로그인을 이미 끝냄(화면 상태만 맞춘다)
      toast.show({ message: MSG_DONE, type: 'success' });
      navigate('/login', { replace: true });
    } catch (error) {
      setSubmitting(false);
      if (isCode(error, 'RESET_EXPIRED')) {
        restartFromFind();
      } else if (isCode(error, 'PASSWORD_SAME_AS_CURRENT')) {
        toast.show({ message: MSG_SAME_AS_CURRENT, type: 'error' }); // 확인값은 그대로(5분 안 다시 시도)
      } else if (isCode(error, 'PASSWORD_CHANGE_FAILED')) {
        toast.show({ message: MSG_CHANGE_FAILED, type: 'error' });
      } else if (isCode(error, 'INVALID_INPUT')) {
        if (applyServerFieldErrors(error)) toast.show({ message: MSG_INVALID_INPUT, type: 'error' });
      } else {
        toast.show({ message: MSG_REQUEST_FAILED, type: 'error' });
      }
    }
  };

  return (
    <div className="pm-auth">
      <form className="pm-auth__card pm-auth__card--social" onSubmit={handleSubmit} noValidate>
        <h1 className="pm-auth__title">새 비밀번호 설정</h1>
        <PasswordInput
          label="새 비밀번호"
          placeholder="새 비밀번호"
          autoComplete="new-password"
          value={newPassword}
          onValueChange={handleNewPasswordChange}
          onBlur={handleNewPasswordBlur}
          error={errors.newPassword}
          disabled={submitting}
        />
        <PasswordInput
          label="새 비밀번호 확인"
          placeholder="새 비밀번호 확인"
          autoComplete="new-password"
          value={newPasswordConfirm}
          onValueChange={handleConfirmChange}
          onBlur={handleConfirmBlur}
          error={errors.newPasswordConfirm}
          disabled={submitting}
        />
        {/* 처리 중에는 잠그기만 하고 문구는 그대로 */}
        <Button type="submit" className="pm-auth__wide" disabled={!canSubmit} loading={submitting}>
          비밀번호 변경
        </Button>
      </form>
    </div>
  );
}
