import { useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { Navigate, useNavigate } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Loading } from '../../../shared/components/Loading';
import { useToast } from '../../../shared/hooks/useToast';
import { isValidEmail } from '../../../shared/utils/validation';
import {
  confirmPasswordResetCode,
  requestLimitedMessage,
  savePasswordResetTicket,
  sendPasswordResetCode,
  SOCIAL_ACCOUNT_HELP,
} from '../api/authApi';
import { EmailInput } from '../components/EmailInput';
import { VerificationCodeInput } from '../components/VerificationCodeInput';
import { getDefaultPath, useAuth } from '../hooks/useAuth';
import { useCountdown } from '../hooks/useCountdown';

// ACC-04-02 문구
const MSG_EMAIL = '이메일 주소를 확인해 주세요.'; // ACC-01-01과 같은 칸 규칙
const MSG_SENT = '입력한 이메일로 재설정이 가능한 경우 인증번호를 보냈어요. 메일함을 확인해 주세요.';
const MSG_MAIL_UNAVAILABLE = '현재 인증 메일을 보내기 어려워요. 잠시 후 다시 시도해 주세요.';
// ACC-04-03 문구
const MSG_CODE_MISMATCH = '인증번호를 확인해 주세요.';
const MSG_RESET_EXPIRED = '인증 시간이 지났어요. 처음부터 다시 진행해 주세요.';
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';

/*
 * 재설정 인증 진행 상태 (ACC-04-02·03).
 * idle -> sent(받기 성공) -> 확인 성공이면 확인값을 메모리에 넣고 A-05로 이동. 이메일이 바뀌면 idle.
 */
type ResetFlow = { step: 'idle' } | { step: 'sent'; requestId: number };

function emailError(value: string): string | undefined {
  return isValidEmail(value) ? undefined : MSG_EMAIL;
}

function isCode(error: unknown, code: string): error is ApiError {
  return error instanceof ApiError && error.code === code;
}

/**
 * A-04 비밀번호 찾기 화면 (/password/find, ACC-04-02·ACC-04-03 1단계).
 * 가입 이메일 -> [인증번호 받기] -> 인증번호 -> [확인] -> A-05 새 비밀번호 설정.
 * 받기 결과는 계정 유무와 상관없이 같은 문구다(가입 방식도 알려 주지 않음).
 * 확인값(confirmToken)은 authApi의 화면 메모리에만 둔다(저장소·URL·history state·로그에 두지 않음).
 */
export function PasswordFindPage() {
  const { status, member } = useAuth();
  const navigate = useNavigate();
  const toast = useToast();
  const validity = useCountdown(); // 인증번호 유효 시간 (05:00)
  const resendWait = useCountdown(); // 다시 받기 대기 (60초)

  const [email, setEmail] = useState('');
  const [code, setCode] = useState('');
  const [emailMessage, setEmailMessage] = useState<string | undefined>(undefined);
  const [flow, setFlow] = useState<ResetFlow>({ step: 'idle' });
  const [sending, setSending] = useState(false);
  const [confirming, setConfirming] = useState(false);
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
  // 로그인 상태로 오면 기본 주소로 (결정 8, ⑩)
  if (member) {
    return <Navigate to={getDefaultPath(member)} replace />;
  }

  /*
   * 인증 상태를 처음으로 (요청 번호·코드·유효 타이머를 지운다). 진행 중이던 받기·확인 응답은 버린다.
   * keepResendWait: 서버의 재발송 60초 제한은 그대로라(RESET_EXPIRED에서도 초기화 안 됨) 대기 타이머를 남긴다
   */
  const resetFlow = (keepResendWait: boolean) => {
    flowGenRef.current += 1;
    setFlow({ step: 'idle' });
    setSending(false);
    setConfirming(false);
    setCode('');
    validity.reset();
    if (!keepResendWait) resendWait.reset();
  };

  // ===== 이메일: 바뀌면 인증을 처음부터, blur·받기 때 검사 =====
  const handleEmailChange = (value: string) => {
    setEmail(value);
    if (flow.step !== 'idle' || sending || confirming) resetFlow(false);
    if (emailMessage) setEmailMessage(emailError(value));
  };

  const handleEmailBlur = () => {
    if (email !== '') setEmailMessage(emailError(email));
  };

  // ===== [인증번호 받기]·[다시 받기] (ACC-04-02) =====
  const handleSend = async () => {
    if (sending || confirming || resendWait.isRunning) return;
    const formatError = emailError(email);
    if (formatError) {
      setEmailMessage(formatError); // 요청을 보내지 않는다
      return;
    }
    const gen = flowGenRef.current;
    setSending(true);
    try {
      const result = await sendPasswordResetCode(email);
      if (gen !== flowGenRef.current) return;
      setFlow({ step: 'sent', requestId: result.requestId });
      setCode('');
      validity.start(result.expiresInSeconds);
      resendWait.start(result.resendAfterSeconds);
      toast.show({ message: MSG_SENT, type: 'success' });
    } catch (error) {
      if (gen !== flowGenRef.current) return;
      // 실패해도 이전 상태(요청 번호·타이머)는 그대로 둔다
      if (isCode(error, 'VERIFICATION_REQUEST_LIMITED')) {
        toast.show({ message: requestLimitedMessage(error.retryAfterSeconds), type: 'error' });
      } else if (isCode(error, 'RESET_MAIL_UNAVAILABLE')) {
        toast.show({ message: MSG_MAIL_UNAVAILABLE, type: 'error' });
      } else if (isCode(error, 'INVALID_INPUT')) {
        setEmailMessage(MSG_EMAIL);
      } else {
        toast.show({ message: MSG_REQUEST_FAILED, type: 'error' });
      }
    } finally {
      if (gen === flowGenRef.current) setSending(false);
    }
  };

  // ===== [확인] (ACC-04-03 번호 확인) =====
  const codeExpired = flow.step === 'sent' && !validity.isRunning; // 유효 타이머가 00:00
  const canConfirm = flow.step === 'sent' && !codeExpired && code.length === 6 && !confirming;

  const handleConfirm = async () => {
    if (!canConfirm || flow.step !== 'sent') return;
    const gen = flowGenRef.current;
    const { requestId } = flow;
    setConfirming(true);
    try {
      const result = await confirmPasswordResetCode(requestId, code);
      if (gen !== flowGenRef.current) return;
      // 이메일은 입력 그대로(서버가 정규화). 재설정 요청에 같은 값을 보낸다
      savePasswordResetTicket(email, result.confirmToken, result.confirmExpiresInSeconds);
      navigate('/password/reset');
    } catch (error) {
      if (gen !== flowGenRef.current) return;
      setConfirming(false);
      if (isCode(error, 'RESET_CODE_MISMATCH') || isCode(error, 'INVALID_INPUT')) {
        setCode(''); // 코드 칸만 비우고 sent 유지
        toast.show({ message: MSG_CODE_MISMATCH, type: 'error' });
      } else if (isCode(error, 'RESET_EXPIRED')) {
        resetFlow(true); // 처음부터 (이메일은 남김)
        toast.show({ message: MSG_RESET_EXPIRED, type: 'error' });
      } else {
        toast.show({ message: MSG_REQUEST_FAILED, type: 'error' });
      }
    }
  };

  // Enter: 번호를 받은 뒤면 [확인], 아니면 [인증번호 받기]
  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (flow.step === 'sent') {
      void handleConfirm();
    } else {
      void handleSend();
    }
  };

  return (
    <div className="pm-auth">
      {/* 이메일 줄이 가입 화면(A-02)과 똑같게 가입 카드 폭(480)을 쓴다 (12/3 결정) */}
      <form className="pm-auth__card pm-auth__card--wide" onSubmit={handleSubmit} noValidate>
        <h1 className="pm-auth__title">비밀번호 찾기</h1>
        <EmailInput
          label="가입 이메일"
          onValueChange={handleEmailChange}
          onBlur={handleEmailBlur}
          disabled={confirming}
          error={emailMessage}
          action={
            <Button variant="secondary" onClick={handleSend} disabled={sending || confirming || resendWait.isRunning}>
              {flow.step === 'sent' ? '다시 받기' : '인증번호 받기'}
            </Button>
          }
        />
        <VerificationCodeInput
          value={code}
          onValueChange={setCode}
          remainingSeconds={flow.step === 'sent' ? validity.remainingSeconds : undefined}
          disabled={flow.step !== 'sent' || confirming}
          error={codeExpired ? MSG_RESET_EXPIRED : undefined}
          action={
            <Button variant="secondary" onClick={handleConfirm} disabled={!canConfirm}>
              확인
            </Button>
          }
        />
        <p className="pm-auth__notice">{SOCIAL_ACCOUNT_HELP}</p>
      </form>
    </div>
  );
}
