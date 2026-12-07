import { useState } from 'react';
import type { FormEvent } from 'react';
import { useNavigate } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Loading } from '../../../shared/components/Loading';
import { useToast } from '../../../shared/hooks/useToast';
import { isValidPassword } from '../../../shared/utils/validation';
import { changePassword, SOCIAL_ACCOUNT_HELP } from '../api/authApi';
import { PasswordInput } from '../components/PasswordInput';
import { clearAuth, useAuth } from '../hooks/useAuth';
import './PasswordChangePage.css';

// ACC-04-01 문구 (규칙 문구는 A-02 가입·backend와 같음)
const MSG_PASSWORD = '비밀번호는 영문·숫자·특수문자를 모두 포함해 8~64자로 입력해 주세요.';
const MSG_PASSWORD_CONFIRM = '새 비밀번호와 확인값이 일치하지 않아요.';
const MSG_LOGOUT_NOTICE = '변경하면 모든 기기에서 로그아웃돼요.';
const MSG_CURRENT_MISMATCH = '현재 비밀번호가 일치하지 않아요.';
const MSG_SAME_AS_CURRENT = '현재 비밀번호와 다른 비밀번호를 입력해 주세요.';
const MSG_DONE = '비밀번호 변경 완료. 다시 로그인해 주세요.';
const MSG_ACCOUNT_UNAVAILABLE = '이용할 수 없는 계정이에요.';
const MSG_INVALID_INPUT = '입력값을 확인해 주세요.';
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';

type FieldName = 'currentPassword' | 'newPassword' | 'newPasswordConfirm';
type FieldErrors = Partial<Record<FieldName, string>>;

// 변경 400 fieldErrors의 field -> 화면 칸 (contracts/auth.yaml '필드 오류')
const SERVER_FIELD_MAP: Readonly<Record<string, FieldName>> = {
  currentPassword: 'currentPassword',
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
 * A-08 비밀번호 변경 화면 (/mypage/password, ACC-04-01). 왼쪽 마이페이지 메뉴는 MainLayout이 붙인다.
 * - 이메일 회원: 현재·새·확인 세 칸 + "변경하면 모든 기기에서 로그아웃돼요." + [취소] [변경].
 * - 소셜 회원(provider가 EMAIL이 아님): 폼 대신 각 서비스 계정 관리 안내(버튼 없음).
 * - 비로그인: 폼을 그대로 보이고, 제출하면 서버 401을 client.ts가 받아 로그인 화면으로 보낸다(AGENTS §7, ②).
 * 성공하면 서버가 모든 로그인을 끝내므로 화면 로그인 상태만 비우고 로그인 화면으로 간다(자동 로그인 없음).
 * TODO(ACC-05-01): 내 정보 화면의 [비밀번호 변경] 버튼(이메일 가입 회원만)
 */
export function PasswordChangePage() {
  const { status, member } = useAuth();
  const navigate = useNavigate();
  const toast = useToast();
  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [newPasswordConfirm, setNewPasswordConfirm] = useState('');
  const [errors, setErrors] = useState<FieldErrors>({});
  // 성공 뒤에도 true로 둔다(이동 전에 다시 누르지 않게)
  const [submitting, setSubmitting] = useState(false);

  if (status === 'loading') {
    return (
      <div className="pm-password">
        <h1 className="pm-password__title">비밀번호 변경</h1>
        <div className="pm-password__card">
          <Loading variant="line" />
        </div>
      </div>
    );
  }

  // 소셜 회원: 버튼 대신 각 서비스 계정 관리 안내 (ACC-04-01, ①)
  if (member && member.provider !== 'EMAIL') {
    return (
      <div className="pm-password">
        <h1 className="pm-password__title">비밀번호 변경</h1>
        <div className="pm-password__card">
          <p className="pm-auth__notice">{SOCIAL_ACCOUNT_HELP}</p>
        </div>
      </div>
    );
  }

  const setFieldError = (field: FieldName, message: string | undefined) => {
    setErrors((current) => ({ ...current, [field]: message }));
  };

  // ===== 현재 비밀번호: 서버 필드 오류가 보이는 동안 입력하면 지운다 =====
  const handleCurrentChange = (value: string) => {
    setCurrentPassword(value);
    if (errors.currentPassword) setFieldError('currentPassword', undefined);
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
    currentPassword !== '' &&
    passwordError(newPassword) === undefined &&
    passwordConfirmError(newPassword, newPasswordConfirm) === undefined &&
    !submitting;

  // 서버 필드 오류를 칸 아래에. 칸이 없는 오류가 있거나 목록이 비면 true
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
    setErrors((current) => ({
      currentPassword: current.currentPassword,
      newPassword: passwordError(newPassword),
      newPasswordConfirm: passwordConfirmError(newPassword, newPasswordConfirm),
    }));
    if (!canSubmit) return;

    setSubmitting(true);
    try {
      await changePassword({ currentPassword, newPassword, newPasswordConfirm });
      setCurrentPassword('');
      setNewPassword('');
      setNewPasswordConfirm('');
      clearAuth(); // 서버가 지금 기기를 포함한 모든 로그인을 이미 끝냄(화면 상태만 맞춘다)
      toast.show({ message: MSG_DONE, type: 'success' });
      navigate('/login', { replace: true });
    } catch (error) {
      setSubmitting(false);
      if (error instanceof ApiError && error.status === 401 && error.code === 'LOGIN_REQUIRED') {
        return; // client.ts가 "로그인이 필요해요." 뒤 로그인 화면으로 보낸다
      }
      if (isCode(error, 'CURRENT_PASSWORD_MISMATCH')) {
        toast.show({ message: MSG_CURRENT_MISMATCH, type: 'error' });
      } else if (isCode(error, 'PASSWORD_SAME_AS_CURRENT')) {
        toast.show({ message: MSG_SAME_AS_CURRENT, type: 'error' });
      } else if (isCode(error, 'INVALID_INPUT')) {
        if (applyServerFieldErrors(error)) toast.show({ message: MSG_INVALID_INPUT, type: 'error' });
      } else if (isCode(error, 'ACCOUNT_UNAVAILABLE')) {
        toast.show({ message: MSG_ACCOUNT_UNAVAILABLE, type: 'error' });
      } else {
        toast.show({ message: MSG_REQUEST_FAILED, type: 'error' });
      }
    }
  };

  return (
    <div className="pm-password">
      <h1 className="pm-password__title">비밀번호 변경</h1>
      <form className="pm-password__card" onSubmit={handleSubmit} noValidate>
        <PasswordInput
          label="현재 비밀번호"
          requiredMark
          placeholder="현재 비밀번호"
          autoComplete="current-password"
          value={currentPassword}
          onValueChange={handleCurrentChange}
          error={errors.currentPassword}
          disabled={submitting}
        />
        <PasswordInput
          label="새 비밀번호"
          requiredMark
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
          requiredMark
          placeholder="새 비밀번호 확인"
          autoComplete="new-password"
          value={newPasswordConfirm}
          onValueChange={handleConfirmChange}
          onBlur={handleConfirmBlur}
          error={errors.newPasswordConfirm}
          disabled={submitting}
        />
        {/* 디자인2 A-08: 주황 알약 안내 + 오른쪽 정렬 [취소] [변경] */}
        <p className="pm-password__notice">{MSG_LOGOUT_NOTICE}</p>
        <div className="pm-password__actions">
          <Button variant="secondary" onClick={() => navigate('/mypage')} disabled={submitting}>
            취소
          </Button>
          <Button type="submit" disabled={!canSubmit} loading={submitting}>
            변경
          </Button>
        </div>
      </form>
    </div>
  );
}
