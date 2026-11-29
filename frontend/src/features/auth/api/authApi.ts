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
