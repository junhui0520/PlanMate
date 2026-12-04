/*
 * 로그인 뒤 초대 화면으로 돌아가기 (COL-02-01 A-P14 "토큰은 외부 return URL로 전달 금지", 12/4 결정).
 * - 초대 화면에서 [로그인]을 누르면 이 탭의 sessionStorage에 /invite/{토큰}을 30분만 둔다.
 *   /login?returnTo=... 같은 주소 매개변수나 서버(소셜 로그인 returnTo)로는 보내지 않는다.
 * - 로그인·소셜 로그인 복귀·소셜 최초 가입이 끝나면 takeInviteReturnPath()로 한 번 꺼내 쓰고 지운다(returnTo보다 먼저).
 * - 저장소 키 이름에는 토큰을 넣지 않는다. 값은 로그·콘솔에 남기지 않는다.
 * sessionStorage를 쓸 수 없으면(비공개 창 제한 등) 저장하지 않고, 로그인 뒤 기본 주소로 간다.
 */

const STORAGE_KEY = 'pm.inviteReturn';
const TTL_MS = 30 * 60 * 1000;
const INVITE_PATH = '/invite/';
// 서버 토큰 모양(base64url 43자)과 같은 것만 받는다
const TOKEN_PATTERN = /^[A-Za-z0-9_-]{43}$/;

interface Saved {
  token: string;
  savedAt: number;
}

/** 초대 화면 [로그인]·401 처리: 돌아올 초대 토큰을 30분 동안 둔다. 모양이 틀린 토큰은 두지 않는다 */
export function saveInviteReturn(token: string): void {
  if (!TOKEN_PATTERN.test(token)) return;
  try {
    const value: Saved = { token, savedAt: Date.now() };
    window.sessionStorage.setItem(STORAGE_KEY, JSON.stringify(value));
  } catch {
    // 저장할 수 없으면 로그인 뒤 기본 주소로 간다
  }
}

/** 로그인이 끝났을 때 한 번 꺼낸다: 30분 안에 둔 값이면 "/invite/{토큰}", 아니면 null. 꺼내면 지운다 */
export function takeInviteReturnPath(now: number = Date.now()): string | null {
  try {
    const raw = window.sessionStorage.getItem(STORAGE_KEY);
    window.sessionStorage.removeItem(STORAGE_KEY);
    if (!raw) return null;
    const saved = JSON.parse(raw) as Partial<Saved>;
    if (typeof saved.token !== 'string' || !TOKEN_PATTERN.test(saved.token)) return null;
    if (typeof saved.savedAt !== 'number' || now - saved.savedAt > TTL_MS || now < saved.savedAt) return null;
    return INVITE_PATH + saved.token;
  } catch {
    return null;
  }
}

/** 주소가 초대 화면(/invite/{토큰})이면 토큰, 아니면 null (401 처리에서 씀) */
export function inviteTokenFromPath(pathname: string): string | null {
  if (!pathname.startsWith(INVITE_PATH)) return null;
  const token = pathname.slice(INVITE_PATH.length);
  return TOKEN_PATTERN.test(token) ? token : null;
}
