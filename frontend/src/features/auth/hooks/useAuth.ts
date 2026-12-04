/*
 * 로그인 상태 (ACC-02-01·02, ACC-07-01). Provider 없이 모듈 저장소 + useSyncExternalStore로 앱 전체가 같은 값을 본다.
 * - 처음 구독될 때 GET /api/auth/me를 1번만 부른다(여러 곳에서 써도, StrictMode에서 두 번 실행돼도 1번).
 * - me가 실패(500·네트워크)해도 비로그인(member null)으로 두고 화면을 막지 않는다.
 * - 나중에 끝난 동작이 아니라 최신 동작이 이긴다(로그인 뒤 늦게 온 me 응답은 버림).
 * 결정 8: 로그인 뒤 돌아갈 주소(returnTo)는 서비스 안의 허용된 주소만, 없으면 관리자 /admin·회원 /trips.
 *         라우트 보호는 하지 않고, 서버의 401 LOGIN_REQUIRED를 받으면 로그인 화면으로 보낸다.
 */
import { useCallback, useEffect, useState, useSyncExternalStore } from 'react';
import { useLocation, useNavigate } from 'react-router';
import { setUnauthorizedHandler } from '../../../shared/api/client';
import { useToast } from '../../../shared/hooks/useToast';
import { inviteTokenFromPath, saveInviteReturn } from '../../participant/pendingInvite';
import { fetchMe, login as loginRequest, logout as logoutRequest } from '../api/authApi';
import type { LoginResponse } from '../api/authApi';

export type AuthStatus = 'loading' | 'ready';

export interface AuthState {
  status: AuthStatus;
  member: LoginResponse | null;
}

export interface UseAuthResult extends AuthState {
  isAdmin: boolean;
}

// ===== 모듈 저장소 =====

let state: AuthState = { status: 'loading', member: null };
const listeners = new Set<() => void>();
let meStarted = false;
// 동작 번호. 로그인·로그아웃·401 처리마다 올려서, 그 전에 시작한 me 응답을 버린다
let generation = 0;

function sameMember(a: LoginResponse | null, b: LoginResponse | null): boolean {
  if (a === b) return true;
  if (!a || !b) return false;
  return (
    a.memberId === b.memberId &&
    a.nickname === b.nickname &&
    a.systemRole === b.systemRole &&
    a.provider === b.provider
  );
}

// 값이 바뀔 때만 새 객체로 바꾸고 알린다(같으면 같은 객체 유지 → 무한 렌더 방지)
function setState(next: AuthState): void {
  if (next.status === state.status && sameMember(next.member, state.member)) return;
  state = next;
  listeners.forEach((listener) => listener());
}

function loadMeOnce(): void {
  if (meStarted) return;
  meStarted = true;
  const started = generation;
  fetchMe().then(
    (member) => {
      if (started === generation) setState({ status: 'ready', member });
    },
    () => {
      if (started === generation) setState({ status: 'ready', member: null });
    },
  );
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  loadMeOnce();
  return () => {
    listeners.delete(listener);
  };
}

function getSnapshot(): AuthState {
  return state;
}

// ===== 내보내는 것 =====

/** 로그인 여부·내 정보. status가 loading이면 아직 me 응답 전 */
export function useAuth(): UseAuthResult {
  const current = useSyncExternalStore(subscribe, getSnapshot);
  return { status: current.status, member: current.member, isAdmin: current.member?.systemRole === 'ADMIN' };
}

/**
 * 로그인 결과를 저장소에 넣는다 (ACC-02-01 이메일 로그인, ACC-03-01·02 소셜 로그인·최초 가입).
 * 동작 번호를 올려 그 전에 시작한 me 응답을 버린다.
 */
export function applyLogin(member: LoginResponse): void {
  generation += 1;
  setState({ status: 'ready', member });
}

/** ACC-02-01 로그인. 성공하면 저장소에 넣고 결과를 돌려준다. 실패는 ApiError 그대로 던진다 */
export async function login(email: string, password: string): Promise<LoginResponse> {
  const member = await loginRequest({ email, password });
  applyLogin(member);
  return member;
}

/**
 * ACC-02-02 로그아웃. 성공하면 member null.
 * 실패하면 ApiError를 던지고 상태는 그대로 둔다("서버 종료 실패를 성공으로 표시하지 않음").
 */
export async function logout(): Promise<void> {
  await logoutRequest();
  generation += 1;
  setState({ status: 'ready', member: null });
}

/**
 * 로그인 상태 비우기. 서버를 부르지 않는다(서버 세션이 이미 끝났을 때만 쓴다).
 * - 401 LOGIN_REQUIRED를 받았을 때
 * - 비밀번호 변경·재설정 성공 뒤(ACC-04-01·03, 서버가 그 회원의 모든 세션을 이미 끝냄)
 */
export function clearAuth(): void {
  generation += 1;
  setState({ status: 'ready', member: null });
}

/** 로그인 뒤 기본 주소 (결정 8): 관리자 /admin, 회원 /trips(B-01 내 여행 목록) */
export function getDefaultPath(member: LoginResponse | null): string {
  return member?.systemRole === 'ADMIN' ? '/admin' : '/trips';
}

// 돌아가면 안 되는 주소: 로그인·가입·소셜 복귀·비밀번호 화면과 그 아래
const BLOCKED_RETURN_PATHS = ['/login', '/signup', '/oauth', '/password'];

// 제어문자(0x00~0x1F, 0x7F)나 역슬래시가 있는지
function hasUnsafeChar(value: string): boolean {
  for (let i = 0; i < value.length; i += 1) {
    const code = value.charCodeAt(i);
    if (code < 0x20 || code === 0x7f || code === 0x5c) return true;
  }
  return false;
}

/**
 * 로그인 뒤 돌아갈 주소 (결정 8, ACC-02-01 "return URL은 서비스 내부 허용 경로만").
 * '/'로 시작하는 서비스 안 주소만 허용한다. '//'·'/\'(다른 사이트), 제어문자·역슬래시가 섞인 값,
 * 로그인·가입·소셜 복귀·비밀번호 화면은 거부하고 기본 주소로 보낸다.
 */
export function resolveReturnTo(raw: string | null, member: LoginResponse | null): string {
  const fallback = getDefaultPath(member);
  if (!raw || !raw.startsWith('/') || raw.startsWith('//') || raw.startsWith('/\\')) return fallback;
  // 브라우저가 지우는 탭·줄바꿈 등이나 역슬래시가 있으면 '//'로 바뀔 수 있어 거부
  if (hasUnsafeChar(raw)) return fallback;
  const pathname = raw.split(/[?#]/)[0];
  if (BLOCKED_RETURN_PATHS.some((path) => pathname === path || pathname.startsWith(`${path}/`))) return fallback;
  return raw;
}

// 여러 요청이 한꺼번에 401이어도 토스트·이동은 1번만
let redirecting = false;

/**
 * 401 LOGIN_REQUIRED → 로그인 화면 이동 (ACC-07-01·ACC-02-01). 레이아웃에서 한 번 부른다.
 * 순서: 로그인 상태 비우기 → 이미 /login이면 끝 → 토스트 "로그인이 필요해요." → /login?returnTo=지금 주소
 */
export function useUnauthorizedRedirect(): void {
  const navigate = useNavigate();
  const toast = useToast();
  const location = useLocation();

  // 이동이 끝나 주소가 바뀌면 다음 401을 다시 받을 수 있게 한다
  useEffect(() => {
    redirecting = false;
  }, [location.key]);

  useEffect(() => {
    setUnauthorizedHandler(() => {
      clearAuth();
      const { pathname, search } = window.location;
      if (pathname === '/login' || redirecting) return;
      redirecting = true;
      toast.show({ message: '로그인이 필요해요.', type: 'error' });
      // COL-02-01 초대 화면이면 토큰을 주소 매개변수에 넣지 않고 sessionStorage에 둔 뒤 /login으로 (A-P14)
      const inviteToken = inviteTokenFromPath(pathname);
      if (inviteToken) {
        saveInviteReturn(inviteToken);
        navigate('/login');
        return;
      }
      navigate(`/login?returnTo=${encodeURIComponent(pathname + search)}`);
    });
    return () => setUnauthorizedHandler(null);
  }, [navigate, toast]);
}

/**
 * GNB 로그아웃 버튼 처리 (ACC-02-02). 처리 중 잠금, 성공하면 메인 화면(/),
 * 실패하면 토스트를 띄우고 로그인 상태·주소를 그대로 둔다.
 */
export function useLogoutButton(): { pending: boolean; onLogout: () => Promise<void> } {
  const navigate = useNavigate();
  const toast = useToast();
  const [pending, setPending] = useState(false);

  const onLogout = useCallback(async () => {
    if (pending) return;
    setPending(true);
    try {
      await logout();
      setPending(false);
      navigate('/');
    } catch {
      setPending(false);
      toast.show({ message: '로그아웃을 완료하지 못했어요. 다시 시도해 주세요.', type: 'error' });
    }
  }, [pending, navigate, toast]);

  return { pending, onLogout };
}
