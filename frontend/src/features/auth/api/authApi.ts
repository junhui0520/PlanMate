/*
 * 가입·로그인 서버 호출 (contracts/auth.yaml). 모든 호출은 shared/api/client.ts를 거친다.
 * 가입 함수는 5단계(ACC-01)에서 더한다.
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

/** 로그인 상태. 비로그인·탈퇴·회원 없음이면 null (세션을 새로 만들지 않음) */
export function fetchMe(signal?: AbortSignal): Promise<LoginResponse | null> {
  return api.get<LoginResponse | null>('/api/auth/me', undefined, signal);
}
