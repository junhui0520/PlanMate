/*
 * 가입·로그인 서버 호출 (contracts/auth.yaml). 모든 호출은 shared/api/client.ts를 거친다.
 */
import { api } from '../../../shared/api/client';

/** 로그인한 회원 요약 (ACC-02-01 로그인 결과, GET /api/auth/me) */
export interface LoginResponse {
  memberId: number;
  nickname: string;
  systemRole: 'ADMIN' | 'USER';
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

/** 인증번호 확인 결과 (ACC-01-03). confirmToken은 가입 요청에만 쓰고 화면 메모리에만 둔다 */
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
}

/** ACC-01-02 가입 인증번호 받기·다시 받기 */
export function sendSignupCode(email: string): Promise<VerificationSendResponse> {
  return api.post<VerificationSendResponse>('/api/auth/signup/verification-codes', { email });
}

/** ACC-01-03 가입 인증번호 확인. code는 6자리 숫자 문자열(앞자리 0 유지) */
export function confirmSignupCode(requestId: number, code: string): Promise<VerificationConfirmResponse> {
  return api.post<VerificationConfirmResponse>('/api/auth/signup/verification-codes/confirm', { requestId, code });
}

/** ACC-01-04 이메일 가입 완료. 자동 로그인하지 않는다 */
export function signup(request: SignupRequest): Promise<null> {
  return api.post<null>('/api/auth/signup', request);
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

/** 소셜 로그인 결과 (callback·최초 가입). SIGNUP_REQUIRED면 member·returnTo는 null */
export interface OAuthCallbackResponse {
  result: 'LOGGED_IN' | 'SIGNUP_REQUIRED';
  member: LoginResponse | null;
  returnTo: string | null;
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
