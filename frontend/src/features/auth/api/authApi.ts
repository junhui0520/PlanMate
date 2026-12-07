/*
 * 가입·로그인·비밀번호 서버 호출 (contracts/auth.yaml). 모든 호출은 shared/api/client.ts를 거친다.
 */
import { api } from '../../../shared/api/client';
import { formatTime } from '../../../shared/utils/date';
import type { HomeAddressRequest } from '../../member/api/memberApi';

/** 가입 방식 (MEMBER.PROVIDER 이름) */
export type MemberProvider = 'EMAIL' | 'KAKAO' | 'NAVER' | 'GOOGLE';

/** 로그인한 회원 요약 (ACC-02-01 로그인 결과, GET /api/auth/me, ACC-03-01·02 소셜 로그인 결과) */
export interface LoginResponse {
  memberId: number;
  nickname: string;
  systemRole: 'ADMIN' | 'USER';
  provider: MemberProvider; // ACC-04-01 비밀번호 변경 폼·소셜 안내 분기에만 쓴다(서버가 다시 검사)
}

const MSG_REQUEST_LIMITED = '잠시 후 다시 요청해 주세요.';

/**
 * 인증번호 요청 제한 429 안내 (ACC-01-02·ACC-04-02 VERIFICATION_REQUEST_LIMITED): "잠시 후 다시 요청해 주세요. (오후 02:05부터 가능)".
 * 지금 + Retry-After를 분 단위로 올린다(초가 있으면 다음 분). Retry-After가 없으면 앞 문장만.
 */
export function requestLimitedMessage(retryAfterSeconds: number | null): string {
  if (retryAfterSeconds === null) return MSG_REQUEST_LIMITED;
  const at = new Date(Date.now() + retryAfterSeconds * 1000);
  if (at.getSeconds() > 0 || at.getMilliseconds() > 0) {
    at.setMinutes(at.getMinutes() + 1, 0, 0);
  }
  const hhmm = `${String(at.getHours()).padStart(2, '0')}:${String(at.getMinutes()).padStart(2, '0')}`;
  return `${MSG_REQUEST_LIMITED} (${formatTime(hhmm)}부터 가능)`;
}

/** 로그인 입력 (ACC-02-01). 이메일은 서버가 정규화하고, 비밀번호는 trim하지 않는다 */
export interface LoginRequest {
  email: string;
  password: string;
}

/** ACC-02-01 이메일 로그인. 성공하면 새 세션·새 CSRF 토큰 쿠키가 온다 */
export function login(request: LoginRequest): Promise<LoginResponse> {
  return api.post<LoginResponse>('/api/auth/login', request);
}

/** ACC-02-02 현재 로그인 로그아웃. 세션이 없어도 성공 */
export function logout(): Promise<null> {
  return api.post<null>('/api/auth/logout');
}

/** 인증번호 받기 결과 (ACC-01-02). requestId는 확인 요청에 그대로 보낸다 */
export interface VerificationSendResponse {
  requestId: number;
  expiresInSeconds: number; // 유효 시간 타이머 (05:00)
  resendAfterSeconds: number; // 다시 받기 대기 (60초)
}

/** 인증번호 확인 결과 (ACC-01-03·ACC-04-03). confirmToken은 가입·재설정 요청에만 쓰고 화면 메모리에만 둔다 */
export interface VerificationConfirmResponse {
  confirmToken: string;
  confirmExpiresInSeconds: number;
}

/** 가입 입력 (ACC-01-04). 이메일은 입력 그대로(서버가 정규화), 비밀번호는 trim하지 않는다 */
export interface SignupRequest {
  email: string;
  confirmToken: string;
  password: string;
  passwordConfirm: string;
  nickname: string;
  requiredAgreed: true;
  homeAddress: HomeAddressRequest; // ACC-05-02 집 주소(필수)
}

/** ACC-01-02 가입 인증번호 받기·다시 받기 */
export function sendSignupCode(email: string): Promise<VerificationSendResponse> {
  return api.post<VerificationSendResponse>('/api/auth/signup/verification-codes', { email });
}

/** ACC-01-03 가입 인증번호 확인. code는 6자리 숫자 문자열(앞자리 0 유지) */
export function confirmSignupCode(requestId: number, code: string): Promise<VerificationConfirmResponse> {
  return api.post<VerificationConfirmResponse>('/api/auth/signup/verification-codes/confirm', { requestId, code });
}

/** 이메일 가입 결과 (SignupResponse). restored: 탈퇴 후 2주 안 재가입이라 탈퇴 전 정보와 여행을 복원했는지 (A-U02) */
export interface SignupResponse {
  restored: boolean;
}

/** ACC-01-04 이메일 가입 완료. 자동 로그인하지 않는다 */
export function signup(request: SignupRequest): Promise<SignupResponse> {
  return api.post<SignupResponse>('/api/auth/signup', request);
}

/** 로그인 상태. 비로그인·탈퇴·회원 없음이면 null (세션을 새로 만들지 않음) */
export function fetchMe(signal?: AbortSignal): Promise<LoginResponse | null> {
  return api.get<LoginResponse | null>('/api/auth/me', undefined, signal);
}

// ===== 소셜 로그인·최초 가입 (ACC-03-01·02, contracts/auth.yaml oauth 태그) =====

/** 소셜 제공자 경로 값 (화면 주소 /oauth/callback/:provider, API /api/auth/oauth/{provider}) */
export type SocialProvider = 'kakao' | 'naver' | 'google';

/** 제공자 이름표 (ACC-03-01 문구 "{제공자} 로그인을 취소했어요." 등에 쓴다) */
export const SOCIAL_PROVIDER_LABELS: Readonly<Record<SocialProvider, string>> = {
  kakao: '카카오',
  naver: '네이버',
  google: '구글',
};

/** ACC-03-01 실패 문구 (서버 *_LOGIN_FAILED와 같은 글자) */
export function socialLoginFailedMessage(provider: SocialProvider): string {
  return `${SOCIAL_PROVIDER_LABELS[provider]} 로그인에 실패했어요. 다시 시도해 주세요.`;
}

/** ACC-03-01 취소 문구 (콜백에 error=access_denied, 화면 전용) */
export function socialLoginCanceledMessage(provider: SocialProvider): string {
  return `${SOCIAL_PROVIDER_LABELS[provider]} 로그인을 취소했어요.`;
}

/** 경로 값이 지원하는 제공자인지 (소문자만) */
export function isSocialProvider(value: string | undefined): value is SocialProvider {
  return value === 'kakao' || value === 'naver' || value === 'google';
}

/** 소셜 인증 시작 결과. authorizationUrl은 이동에만 쓰고 출력·저장하지 않는다 */
export interface OAuthStartResponse {
  authorizationUrl: string;
}

/**
 * 소셜 로그인 결과 (callback·최초 가입). SIGNUP_REQUIRED면 member·returnTo는 null.
 * 탈퇴 처리 중 소셜 회원도 callback은 SIGNUP_REQUIRED(가입 화면에서 다시 가입).
 */
export interface OAuthCallbackResponse {
  result: 'LOGGED_IN' | 'SIGNUP_REQUIRED' | 'WITHDRAWN'; // WITHDRAWN: 네이버·구글 탈퇴 확인으로 탈퇴 끝 (ACC-06-04)
  member: LoginResponse | null;
  returnTo: string | null;
  restored: boolean; // 최초 가입이 탈퇴 후 2주 안 재가입이라 복원했으면 true (A-U02)
  unlinkStatus: 'DONE' | 'PENDING' | 'FAILED' | null; // WITHDRAWN일 때 소셜 연결 해제 결과 (ACC-06-04)
}

/** 소셜 최초 가입 대기 정보 (ACC-03-02). suggestedNickname은 규칙 밖일 수 있다 */
export interface SocialSignupInfo {
  provider: 'KAKAO' | 'NAVER' | 'GOOGLE';
  suggestedNickname: string | null;
}

/** 소셜 최초 가입 입력 (ACC-03-02). 비밀번호·이메일은 받지 않는다 */
export interface SocialSignupRequest {
  nickname: string;
  requiredAgreed: true;
  homeAddress: HomeAddressRequest; // ACC-05-02 집 주소(필수)
}

/** ACC-03-01 소셜 인증 시작. returnTo는 로그인 화면 주소의 원문(서버가 허용 규칙으로 거른다) */
export function startSocialLogin(provider: SocialProvider, returnTo: string | null): Promise<OAuthStartResponse> {
  return api.post<OAuthStartResponse>(`/api/auth/oauth/${provider}/start`, { returnTo });
}

/** ACC-03-01 소셜 인증 복귀. 콜백 주소의 code·state를 그대로 보낸다(출력·저장하지 않음) */
export function socialLoginCallback(provider: SocialProvider, code: string, state: string): Promise<OAuthCallbackResponse> {
  return api.post<OAuthCallbackResponse>(`/api/auth/oauth/${provider}/callback`, { code, state });
}

/** ACC-03-02 소셜 최초 가입 대기 정보. 없거나 만료면 null (세션을 새로 만들지 않음) */
export function fetchSocialSignup(): Promise<SocialSignupInfo | null> {
  return api.get<SocialSignupInfo | null>('/api/auth/oauth/signup');
}

/** ACC-03-02 소셜 최초 가입 완료. 성공하면 바로 로그인된다(새 세션·새 CSRF 토큰) */
export function socialSignup(request: SocialSignupRequest): Promise<OAuthCallbackResponse> {
  return api.post<OAuthCallbackResponse>('/api/auth/oauth/signup', request);
}

// ===== 비밀번호 재설정·변경 (ACC-04-01~03, contracts/auth.yaml password 태그) =====

/**
 * 소셜 가입자 공통 도움말 (ACC-04-01 "각 서비스 계정 관리 안내", ACC-04-02 "공통 도움말").
 * Figma A-04 글자에서 Apple만 뺐다(11/29 결정, v34 변경이력). 특정 이메일의 가입 방식은 알려 주지 않는다
 */
export const SOCIAL_ACCOUNT_HELP = '카카오·네이버·구글로 가입한 계정은 각 서비스에서 계정을 관리해요.';

/** 재설정 입력 (ACC-04-03). 이메일은 번호를 받을 때 입력한 그대로, 비밀번호는 trim하지 않는다 */
export interface PasswordResetRequest {
  email: string;
  confirmToken: string;
  newPassword: string;
  newPasswordConfirm: string;
}

/** 변경 입력 (ACC-04-01). 회원은 로그인 세션으로만 정한다(회원 ID를 보내지 않음) */
export interface PasswordChangeRequest {
  currentPassword: string;
  newPassword: string;
  newPasswordConfirm: string;
}

/** ACC-04-02 재설정 인증번호 받기·다시 받기. 계정이 있든 없든 같은 응답 */
export function sendPasswordResetCode(email: string): Promise<VerificationSendResponse> {
  return api.post<VerificationSendResponse>('/api/auth/password-reset/verification-codes', { email });
}

/** ACC-04-03 재설정 인증번호 확인. 성공하면 일회 확인값(5분·1회) */
export function confirmPasswordResetCode(requestId: number, code: string): Promise<VerificationConfirmResponse> {
  return api.post<VerificationConfirmResponse>('/api/auth/password-reset/verification-codes/confirm', { requestId, code });
}

/** ACC-04-03 새 비밀번호 저장. 성공하면 그 회원의 모든 로그인이 끝난다(자동 로그인 없음) */
export function resetPassword(request: PasswordResetRequest): Promise<null> {
  return api.post<null>('/api/auth/password-reset', request);
}

/** ACC-04-01 로그인 상태 비밀번호 변경. 성공하면 지금 기기를 포함한 모든 로그인이 끝난다 */
export function changePassword(request: PasswordChangeRequest): Promise<null> {
  return api.post<null>('/api/auth/password/change', request);
}

/*
 * 재설정 확인값 화면 메모리 보관 (ACC-04-03, 결정 ⑦).
 * 비밀번호 찾기(A-04)에서 번호 확인에 성공하면 넣고, 새 비밀번호 설정(A-05)에서 꺼내 쓴다.
 * 모듈 변수에만 둔다: 웹 저장소·URL·history state·로그에 두지 않는다(새로고침하면 사라짐).
 * 읽기는 지우지 않는다(같은 비밀번호로 거절되면 다시 쓸 수 있게). 성공·RESET_EXPIRED·만료 때 비운다.
 */
export interface PasswordResetTicket {
  email: string;
  confirmToken: string;
}

let resetTicket: (PasswordResetTicket & { expiresAt: number }) | null = null;

/** 확인값 넣기. expiresInSeconds는 confirm 응답의 confirmExpiresInSeconds */
export function savePasswordResetTicket(email: string, confirmToken: string, expiresInSeconds: number): void {
  resetTicket = { email, confirmToken, expiresAt: Date.now() + Math.max(0, expiresInSeconds) * 1000 };
}

/** 확인값 읽기. 없거나 만료면 null(만료면 비운다) */
export function readPasswordResetTicket(): PasswordResetTicket | null {
  if (!resetTicket) return null;
  if (Date.now() >= resetTicket.expiresAt) {
    resetTicket = null;
    return null;
  }
  return { email: resetTicket.email, confirmToken: resetTicket.confirmToken };
}

/** 확인값 비우기 */
export function clearPasswordResetTicket(): void {
  resetTicket = null;
}
