import { useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { Navigate, useNavigate } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Input } from '../../../shared/components/Input';
import { Loading } from '../../../shared/components/Loading';
import { useToast } from '../../../shared/hooks/useToast';
import {
  isReservedNickname,
  isValidEmail,
  isValidNickname,
  isValidPassword,
  NICKNAME_MAX_CHARS,
} from '../../../shared/utils/validation';
import { EMPTY_HOME_ADDRESS, hasHomeAddress, toHomeAddressRequest } from '../../member/api/memberApi';
import type { HomeAddressFormValue } from '../../member/api/memberApi';
import { HomeAddressForm } from '../../member/components/HomeAddressForm';
import { confirmSignupCode, requestLimitedMessage, sendSignupCode, signup } from '../api/authApi';
import { EmailInput } from '../components/EmailInput';
import { PasswordInput } from '../components/PasswordInput';
import { VerificationCodeInput } from '../components/VerificationCodeInput';
import { getDefaultPath, useAuth } from '../hooks/useAuth';
import { useCountdown } from '../hooks/useCountdown';

// ACC-01-01 입력 규칙 문구 (backend SignupRequest와 같음)
const MSG_EMAIL = '이메일 주소를 확인해 주세요.';
const MSG_NICKNAME = '닉네임은 한글·영문·숫자·밑줄로 2~12자 입력해 주세요.';
const MSG_NICKNAME_RESERVED = '사용할 수 없는 닉네임이에요.';
const MSG_PASSWORD = '비밀번호는 영문·숫자·특수문자를 모두 포함해 8~64자로 입력해 주세요.';
const MSG_PASSWORD_CONFIRM = '비밀번호가 일치하지 않아요.';
// ACC-01-02 인증번호 받기
const MSG_SENT = '발송했어요'; // Figma A-02 상태 창 (마침표 없음)
// 429 문구는 authApi.requestLimitedMessage (비밀번호 찾기와 같이 씀)
const MSG_SEND_FAILED = '인증번호를 보내지 못했어요. 다시 시도해 주세요.';
// ACC-01-03 인증번호 확인
const MSG_VERIFIED = '이메일 인증이 완료됐어요.';
const MSG_CODE_MISMATCH = '인증번호가 일치하지 않아요.';
const MSG_CODE_EXPIRED = '인증 시간이 지났어요. 번호를 다시 받아 주세요.';
const MSG_ATTEMPTS_EXCEEDED = '입력 횟수를 초과했어요. 인증번호를 다시 받아 주세요.';
const MSG_ALREADY_REGISTERED = '이미 이메일로 가입한 계정이에요. 로그인하거나 비밀번호를 재설정해 주세요.';
// ACC-01-04 가입 완료
const MSG_SIGNUP_DONE = '가입이 완료됐어요. 로그인해 주세요.';
const MSG_RESTORED = '탈퇴 전 정보와 여행을 복원했어요.'; // A-U02 탈퇴 후 2주 안 재가입 (12/7 결정)
const MSG_INVALID_INPUT = '입력값을 확인해 주세요.';
const MSG_SIGNUP_FAILED = '가입을 완료하지 못했어요. 다시 시도해 주세요.';
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';
// ACC-05-02 집 주소 (필수, 12/4 결정). 안내는 Figma A-02 글자
const MSG_HOME_ADDRESS_REQUIRED = '집 주소를 입력해 주세요.';
const MSG_HOME_ADDRESS_NOT_LOCATED = '주소의 위치를 찾지 못했어요. 다시 입력해 주세요.'; // 서버 message가 없을 때만
const HINT_HOME_ADDRESS = '입력한 주소는 출발 안내의 출발 장소로 자동으로 채워져요.';

/*
 * 이메일 인증 진행 상태 (ACC-01-02·03). 하나로 관리한다.
 * idle -> sent(받기 성공) -> verified(확인 성공, 이메일 잠금). 이메일이 바뀌면 idle.
 * blocked: 서버가 만료·횟수 초과를 알려 [인증 확인]을 막은 상태 (다시 받으면 풀림)
 */
type EmailFlow =
  | { step: 'idle' }
  | { step: 'sent'; requestId: number; blocked: boolean }
  | { step: 'verified'; confirmToken: string };

type FieldName = 'nickname' | 'email' | 'password' | 'passwordConfirm' | 'homeAddress';
type FieldErrors = Partial<Record<FieldName, string>>;

// 가입 400 fieldErrors의 field -> 화면 칸 (contracts/auth.yaml '필드 오류')
const SERVER_FIELD_MAP: Readonly<Record<string, FieldName>> = {
  email: 'email',
  password: 'password',
  passwordConfirmed: 'passwordConfirm',
  nickname: 'nickname',
  nicknameAllowed: 'nickname',
  // ACC-05-02 집 주소: 묶음 아래 한 줄
  homeAddress: 'homeAddress',
  'homeAddress.zipCode': 'homeAddress',
  'homeAddress.address': 'homeAddress',
  'homeAddress.addressDetail': 'homeAddress',
};

function nicknameError(value: string): string | undefined {
  if (!isValidNickname(value)) return MSG_NICKNAME;
  if (isReservedNickname(value)) return MSG_NICKNAME_RESERVED;
  return undefined;
}

function passwordError(value: string): string | undefined {
  return isValidPassword(value) ? undefined : MSG_PASSWORD;
}

// 확인 칸이 비어 있어도 불일치로 본다 (비밀번호도 비어 있을 때 통과하지 않게, ACC-01-01 "확인값과 완전 일치")
function passwordConfirmError(password: string, confirm: string): string | undefined {
  return confirm !== '' && password === confirm ? undefined : MSG_PASSWORD_CONFIRM;
}

function emailError(value: string): string | undefined {
  return isValidEmail(value) ? undefined : MSG_EMAIL;
}

// ACC-05-02 우편번호·기본 주소가 모두 있어야 한다 (나머지 주소는 선택)
function homeAddressError(value: HomeAddressFormValue): string | undefined {
  return hasHomeAddress(value) ? undefined : MSG_HOME_ADDRESS_REQUIRED;
}

function isCode(error: unknown, code: string): boolean {
  return error instanceof ApiError && error.code === code;
}

/**
 * A-02 회원가입 화면 (ACC-01-01~04).
 * 닉네임 -> 이메일·인증번호 -> 비밀번호·확인 -> 집 주소(ACC-05-02, 필수) -> 필수 동의 -> [가입 완료].
 * 비밀번호·확인값(confirmToken)은 이 화면 상태(메모리)에만 둔다(저장소·URL·로그에 두지 않음, ACC-01-01).
 * 가입 뒤 자동 로그인하지 않고 로그인 화면으로 보낸다.
 */
export function SignupPage() {
  const { status, member } = useAuth();
  const navigate = useNavigate();
  const toast = useToast();
  const validity = useCountdown(); // 인증번호 유효 시간 (05:00)
  const resendWait = useCountdown(); // 다시 받기 대기 (60초)

  const [nickname, setNickname] = useState('');
  const [email, setEmail] = useState('');
  const [code, setCode] = useState('');
  const [password, setPassword] = useState('');
  const [passwordConfirm, setPasswordConfirm] = useState('');
  const [homeAddress, setHomeAddress] = useState<HomeAddressFormValue>(EMPTY_HOME_ADDRESS);
  const [termsAgreed, setTermsAgreed] = useState(false);
  const [privacyAgreed, setPrivacyAgreed] = useState(false);
  const [errors, setErrors] = useState<FieldErrors>({});
  const [flow, setFlow] = useState<EmailFlow>({ step: 'idle' });
  const [sending, setSending] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  // 이메일이 바뀌면 올린다. 늦게 온 받기·확인 응답(바뀌기 전 이메일)은 버린다
  const flowGenRef = useRef(0);

  if (status === 'loading') {
    return (
      <div className="pm-auth">
        <div className="pm-auth__card pm-auth__card--wide">
          <Loading variant="line" />
        </div>
      </div>
    );
  }
  // 로그인 상태로 /signup에 오면 기본 주소로 (결정 8)
  if (member) {
    return <Navigate to={getDefaultPath(member)} replace />;
  }

  const setFieldError = (field: FieldName, message: string | undefined) => {
    setErrors((current) => ({ ...current, [field]: message }));
  };

  // 인증 상태를 처음으로 (요청 번호·코드·타이머를 지운다). 진행 중이던 받기·확인 응답은 버린다
  const resetFlow = () => {
    flowGenRef.current += 1;
    setFlow({ step: 'idle' });
    setSending(false);
    setConfirming(false);
    setCode('');
    validity.reset();
    resendWait.reset();
  };

  // ===== 닉네임 (ACC-01-01): blur·가입 때 검사(비어 있어도 형식 안내), 오류가 보이는 동안은 입력마다 다시 검사 =====
  const handleNicknameChange = (value: string) => {
    setNickname(value);
    if (errors.nickname) setFieldError('nickname', nicknameError(value));
  };

  const handleNicknameBlur = () => {
    setFieldError('nickname', nicknameError(nickname));
  };

  // ===== 이메일 (ACC-01-01): 바뀌면 인증을 처음부터 =====
  const handleEmailChange = (value: string) => {
    setEmail(value);
    if (flow.step !== 'idle' || sending || confirming) resetFlow();
    if (errors.email) setFieldError('email', emailError(value));
  };

  const handleEmailBlur = () => {
    if (email !== '') setFieldError('email', emailError(email));
  };

  // [이메일 변경]: 인증 취소 후 다시 입력
  const handleEmailEdit = () => {
    resetFlow();
  };

  // ===== [인증번호 받기]·[다시 받기] (ACC-01-02) =====
  const handleSend = async () => {
    if (sending || resendWait.isRunning || flow.step === 'verified') return;
    const formatError = emailError(email);
    if (formatError) {
      setFieldError('email', formatError); // 요청을 보내지 않는다
      return;
    }
    const gen = flowGenRef.current;
    setSending(true);
    try {
      const result = await sendSignupCode(email);
      if (gen !== flowGenRef.current) return;
      setFlow({ step: 'sent', requestId: result.requestId, blocked: false });
      setCode('');
      validity.start(result.expiresInSeconds);
      resendWait.start(result.resendAfterSeconds);
      toast.show({ message: MSG_SENT, type: 'success' });
    } catch (error) {
      if (gen !== flowGenRef.current) return;
      // 실패해도 이전 상태(요청 번호·타이머)는 그대로 둔다
      if (isCode(error, 'VERIFICATION_REQUEST_LIMITED') && error instanceof ApiError) {
        toast.show({ message: requestLimitedMessage(error.retryAfterSeconds), type: 'error' });
      } else if (isCode(error, 'VERIFICATION_SEND_FAILED')) {
        toast.show({ message: MSG_SEND_FAILED, type: 'error' });
      } else if (isCode(error, 'INVALID_INPUT')) {
        setFieldError('email', MSG_EMAIL);
      } else {
        toast.show({ message: MSG_REQUEST_FAILED, type: 'error' });
      }
    } finally {
      if (gen === flowGenRef.current) setSending(false);
    }
  };

  // ===== [인증 확인] (ACC-01-03) =====
  const codeExpired = flow.step === 'sent' && !validity.isRunning; // 유효 타이머가 00:00
  const canConfirm = flow.step === 'sent' && !flow.blocked && !codeExpired && code.length === 6 && !confirming;

  const handleConfirm = async () => {
    if (!canConfirm || flow.step !== 'sent') return;
    const gen = flowGenRef.current;
    const { requestId } = flow;
    setConfirming(true);
    try {
      const result = await confirmSignupCode(requestId, code);
      if (gen !== flowGenRef.current) return;
      setFlow({ step: 'verified', confirmToken: result.confirmToken });
      setCode('');
      validity.reset();
      setFieldError('email', undefined);
      toast.show({ message: MSG_VERIFIED, type: 'success' });
    } catch (error) {
      if (gen !== flowGenRef.current) return;
      if (isCode(error, 'VERIFICATION_CODE_MISMATCH') || isCode(error, 'INVALID_INPUT')) {
        setCode(''); // 코드 칸만 비우고 sent 유지
        toast.show({ message: MSG_CODE_MISMATCH, type: 'error' });
      } else if (isCode(error, 'VERIFICATION_EXPIRED')) {
        setFlow({ step: 'sent', requestId, blocked: true });
        toast.show({ message: MSG_CODE_EXPIRED, type: 'error' });
      } else if (isCode(error, 'VERIFICATION_ATTEMPTS_EXCEEDED')) {
        setFlow({ step: 'sent', requestId, blocked: true });
        toast.show({ message: MSG_ATTEMPTS_EXCEEDED, type: 'error' });
      } else if (error instanceof ApiError && error.status === 409) {
        resetFlow();
        toast.show({ message: MSG_ALREADY_REGISTERED, type: 'error' });
      } else {
        toast.show({ message: MSG_REQUEST_FAILED, type: 'error' });
      }
    } finally {
      if (gen === flowGenRef.current) setConfirming(false);
    }
  };

  // ===== 비밀번호·확인 (ACC-01-01): blur·가입 때 검사(비어 있어도 안내), 오류가 보이는 동안은 입력마다 다시 검사 =====
  const handlePasswordChange = (value: string) => {
    setPassword(value);
    if (errors.password) setFieldError('password', passwordError(value));
    if (errors.passwordConfirm) setFieldError('passwordConfirm', passwordConfirmError(value, passwordConfirm));
  };

  const handlePasswordBlur = () => {
    setFieldError('password', passwordError(password));
  };

  const handlePasswordConfirmChange = (value: string) => {
    setPasswordConfirm(value);
    if (errors.passwordConfirm) setFieldError('passwordConfirm', passwordConfirmError(password, value));
  };

  const handlePasswordConfirmBlur = () => {
    setFieldError('passwordConfirm', passwordConfirmError(password, passwordConfirm));
  };

  // ===== 집 주소 (ACC-05-02): 포커스가 묶음 밖으로 나갈 때·가입 때 검사, 오류가 보이는 동안은 바뀔 때마다 다시 검사 =====
  const handleHomeAddressChange = (next: HomeAddressFormValue) => {
    setHomeAddress(next);
    if (errors.homeAddress) setFieldError('homeAddress', homeAddressError(next));
  };

  const handleHomeAddressBlur = () => {
    setFieldError('homeAddress', homeAddressError(homeAddress));
  };

  // ===== [가입 완료] (ACC-01-04) =====
  const canSubmit =
    nicknameError(nickname) === undefined &&
    flow.step === 'verified' &&
    passwordError(password) === undefined &&
    passwordConfirmError(password, passwordConfirm) === undefined &&
    homeAddressError(homeAddress) === undefined &&
    termsAgreed &&
    privacyAgreed &&
    !submitting;

  // 서버 필드 오류를 칸 아래에. 칸이 없는 오류(confirmToken·requiredAgreed 등)가 있거나 목록이 비면 true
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
    // 가입 때 다시 검사 (버튼이 막혀 있어도 Enter 등으로 들어오는 경우 대비)
    const nextErrors: FieldErrors = {
      nickname: nicknameError(nickname),
      email: flow.step === 'verified' ? undefined : emailError(email),
      password: passwordError(password),
      passwordConfirm: passwordConfirmError(password, passwordConfirm),
      homeAddress: homeAddressError(homeAddress),
    };
    setErrors(nextErrors);
    if (!canSubmit || flow.step !== 'verified') return;

    setSubmitting(true);
    try {
      const result = await signup({
        email, // 입력 그대로 (서버가 정규화)
        confirmToken: flow.confirmToken,
        password,
        passwordConfirm,
        nickname,
        requiredAgreed: true,
        homeAddress: toHomeAddressRequest(homeAddress),
      });
      setPassword('');
      setPasswordConfirm('');
      // A-U02 탈퇴 후 2주 안 재가입이면 가입 완료 안내 대신 복원 안내 (둘 다 성공 3초 뒤 로그인 화면)
      toast.show({ message: result.restored ? MSG_RESTORED : MSG_SIGNUP_DONE, type: 'success' });
      navigate('/login', { replace: true });
    } catch (error) {
      setSubmitting(false);
      if (isCode(error, 'INVALID_INPUT') && error instanceof ApiError) {
        if (applyServerFieldErrors(error)) toast.show({ message: MSG_INVALID_INPUT, type: 'error' });
      } else if (isCode(error, 'HOME_ADDRESS_NOT_LOCATED') && error instanceof ApiError) {
        // ACC-05-02 위치 확인 실패: 묶음 아래에 서버 문구 그대로
        setFieldError('homeAddress', error.message || MSG_HOME_ADDRESS_NOT_LOCATED);
      } else if (isCode(error, 'VERIFICATION_EXPIRED')) {
        resetFlow();
        toast.show({ message: MSG_CODE_EXPIRED, type: 'error' });
      } else if (error instanceof ApiError && error.status === 409) {
        toast.show({ message: MSG_ALREADY_REGISTERED, type: 'error' });
      } else {
        toast.show({ message: MSG_SIGNUP_FAILED, type: 'error' });
      }
    }
  };

  const verified = flow.step === 'verified';
  const emailAction = verified ? (
    <Button variant="secondary" onClick={handleEmailEdit} disabled={submitting}>
      이메일 변경
    </Button>
  ) : (
    <Button variant="secondary" onClick={handleSend} disabled={sending || resendWait.isRunning || submitting}>
      {flow.step === 'sent' ? '다시 받기' : '인증번호 받기'}
    </Button>
  );

  return (
    <div className="pm-auth">
      <form className="pm-auth__card pm-auth__card--wide" onSubmit={handleSubmit} noValidate>
        <h1 className="pm-auth__title">회원가입</h1>
        <Input
          label="닉네임"
          placeholder="닉네임"
          autoComplete="nickname"
          value={nickname}
          onValueChange={handleNicknameChange}
          onBlur={handleNicknameBlur}
          maxChars={NICKNAME_MAX_CHARS}
          showCount
          overflow="block"
          error={errors.nickname}
          disabled={submitting}
          requiredMark
        />
        <EmailInput
          requiredMark
          onValueChange={handleEmailChange}
          onBlur={handleEmailBlur}
          disabled={verified || submitting}
          error={errors.email}
          action={emailAction}
        />
        {!verified && (
          <VerificationCodeInput
            requiredMark
            value={code}
            onValueChange={setCode}
            remainingSeconds={flow.step === 'sent' ? validity.remainingSeconds : undefined}
            disabled={flow.step !== 'sent' || submitting}
            error={codeExpired ? MSG_CODE_EXPIRED : undefined}
            action={
              <Button variant="secondary" onClick={handleConfirm} disabled={!canConfirm}>
                인증 확인
              </Button>
            }
          />
        )}
        <PasswordInput
          label="비밀번호"
          placeholder="비밀번호"
          autoComplete="new-password"
          value={password}
          onValueChange={handlePasswordChange}
          onBlur={handlePasswordBlur}
          error={errors.password}
          disabled={submitting}
          requiredMark
        />
        <PasswordInput
          label="비밀번호 확인"
          placeholder="비밀번호 확인"
          autoComplete="new-password"
          value={passwordConfirm}
          onValueChange={handlePasswordConfirmChange}
          onBlur={handlePasswordConfirmBlur}
          error={errors.passwordConfirm}
          disabled={submitting}
          requiredMark
        />
        {/* 집 주소 (ACC-05-02, 필수. 나머지 주소만 선택) */}
        <HomeAddressForm
          label="집 주소"
          requiredMark
          value={homeAddress}
          onChange={handleHomeAddressChange}
          onBlur={handleHomeAddressBlur}
          error={errors.homeAddress}
          hint={HINT_HOME_ADDRESS}
          zipPlaceholder="우편번호"
          addressPlaceholder="기본 주소 ([주소 검색]으로 채움)"
          disabled={submitting}
        />
        {/* 필수 동의 (ACC-01-01). TODO(A-U01): 약관 [보기] 내용 확정 뒤 추가 */}
        <div className="pm-auth__agree">
          <label className="pm-auth__check">
            <input
              type="checkbox"
              checked={termsAgreed}
              onChange={(event) => setTermsAgreed(event.target.checked)}
              disabled={submitting}
            />
            [필수] 이용약관
          </label>
          <label className="pm-auth__check">
            <input
              type="checkbox"
              checked={privacyAgreed}
              onChange={(event) => setPrivacyAgreed(event.target.checked)}
              disabled={submitting}
            />
            [필수] 개인정보 수집·이용
          </label>
        </div>
        <Button
          type="submit"
          className="pm-auth__wide"
          disabled={!canSubmit}
          loading={submitting}
          loadingText="가입 중..."
        >
          가입 완료
        </Button>
      </form>
    </div>
  );
}
