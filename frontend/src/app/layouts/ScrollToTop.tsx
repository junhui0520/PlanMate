import { useLayoutEffect, useRef } from 'react';
import { useLocation, useNavigationType } from 'react-router';

// 여행 화면 탭(일정·후보·경비·체크리스트)은 같은 화면 안에서 바뀌는 것이라 맨 위로 올리지 않는다
const tripTabRoot = (pathname: string) => /^\/trips\/\d+(?=\/(candidates|budget|checklist)?$|$)/.exec(pathname)?.[0] ?? null;

/**
 * 다른 화면으로 넘어가면 맨 위에서 보이게 한다.
 * 예: 메인 화면을 내려 보다가 [로그인]을 누르면 로그인 화면이 맨 위부터 보인다.
 * - 주소의 경로(pathname)가 바뀔 때만. 검색어·필터(?page=2 같은)만 바뀔 때는 그대로 둔다
 * - 뒤로·앞으로 가기(POP)는 브라우저가 기억한 위치를 그대로 둔다
 */
export function ScrollToTop() {
  const { pathname } = useLocation();
  const navigationType = useNavigationType();
  const prevPathname = useRef(pathname);

  useLayoutEffect(() => {
    const prev = prevPathname.current;
    prevPathname.current = pathname;
    if (prev === pathname || navigationType === 'POP') return;
    const prevTrip = tripTabRoot(prev);
    if (prevTrip !== null && prevTrip === tripTabRoot(pathname)) return;
    window.scrollTo(0, 0);
  }, [pathname, navigationType]);

  return null;
}
