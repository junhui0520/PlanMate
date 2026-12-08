import type { ReactNode } from 'react';
import { Link, Outlet, useLocation, useMatches } from 'react-router';
import { Button } from '../../shared/components/Button';
import { useAuth, useLogoutButton, useUnauthorizedRedirect } from '../../features/auth/hooks/useAuth';
import { AuthBackground } from '../../features/auth/components/AuthBackground';
import { NotificationBell } from '../../features/notification/components/NotificationBell';
import { PlaneIcon } from '../../features/export/components/TicketIcons';
import { Footer } from './Footer';
import { ScrollToTop } from './ScrollToTop';
import type { FooterVariant } from './Footer';

/** 경로 묶음의 handle에 달아서 좌측 메뉴를 붙인다. 예: { path: 'mypage', handle: { sideMenu: 'mypage' } } */
export type MainLayoutHandle = { sideMenu?: 'mypage' | 'cs' };

export type SideMenuItem = { label: string; to: string; isActive: (pathname: string) => boolean };

// 마이페이지 좌측 메뉴 (Figma 다섯 번째 페이지)
const MYPAGE_MENU: SideMenuItem[] = [
  {
    label: '내 정보',
    to: '/mypage',
    isActive: (pathname) => ['/mypage', '/mypage/password', '/mypage/withdrawal'].includes(pathname),
  },
  { label: '보관함', to: '/mypage/saved-places', isActive: (pathname) => pathname === '/mypage/saved-places' },
  { label: '북마크', to: '/mypage/bookmarks', isActive: (pathname) => pathname === '/mypage/bookmarks' },
  { label: '내 게시글', to: '/mypage/posts', isActive: (pathname) => pathname === '/mypage/posts' },
];

// 고객센터 좌측 메뉴 (Figma 다섯 번째 페이지)
const CS_MENU: SideMenuItem[] = [
  { label: '자주 묻는 질문', to: '/cs/faq', isActive: (pathname) => pathname === '/cs/faq' },
  { label: '1:1 문의하기', to: '/cs/inquiries/new', isActive: (pathname) => pathname === '/cs/inquiries/new' },
  {
    label: '내 문의',
    to: '/cs/inquiries',
    // 목록·상세·수정에서 활성, 1:1 문의하기(/new)는 제외
    isActive: (pathname) =>
      (pathname === '/cs/inquiries' || pathname.startsWith('/cs/inquiries/')) && pathname !== '/cs/inquiries/new',
  },
];

// 그라데이션 푸터를 쓰는 화면: 메인·인증·초대·커뮤니티 (디자인2). 나머지 작업 화면은 흰 푸터
const SKY_FOOTER_PREFIXES = ['/login', '/signup', '/password', '/invite', '/community'];

// 점 세계지도 배경을 까는 화면: 로그인·가입·비밀번호 찾기 (디자인2 A-01~A-05). 내 정보의 비밀번호 변경은 제외
const AUTH_BACKGROUND_PATHS = ['/login', '/signup', '/signup/social', '/password/find', '/password/reset'];

function footerVariantOf(pathname: string): FooterVariant {
  if (pathname === '/') return 'sky';
  return SKY_FOOTER_PREFIXES.some((prefix) => pathname === prefix || pathname.startsWith(`${prefix}/`))
    ? 'sky'
    : 'plain';
}

function isMainLayoutHandle(handle: unknown): handle is MainLayoutHandle {
  return (
    typeof handle === 'object' &&
    handle !== null &&
    'sideMenu' in handle &&
    (handle.sideMenu === 'mypage' || handle.sideMenu === 'cs')
  );
}

interface GnbLinkProps {
  to: string;
  activePrefix: string; // 현재 경로가 이 값으로 시작하면 활성
  children: ReactNode;
}

function GnbLink({ to, activePrefix, children }: GnbLinkProps) {
  const { pathname } = useLocation();
  const active = pathname === activePrefix || pathname.startsWith(`${activePrefix}/`);
  return (
    <Link
      to={to}
      className={active ? 'pm-gnb__link is-active' : 'pm-gnb__link'}
      aria-current={active ? 'page' : undefined}
    >
      {children}
    </Link>
  );
}

export interface SideMenuProps {
  title?: string;
  items: SideMenuItem[];
}

/** 좌측 메뉴 (마이페이지·고객센터·관리자 공통) */
export function SideMenu({ title, items }: SideMenuProps) {
  const { pathname } = useLocation();
  return (
    <nav className="pm-side-menu">
      {title && <h2 className="pm-side-menu__title">{title}</h2>}
      {items.map((item) => {
        const active = item.isActive(pathname);
        return (
          <Link
            key={item.to}
            to={item.to}
            className={active ? 'pm-side-menu__link is-active' : 'pm-side-menu__link'}
            aria-current={active ? 'page' : undefined}
          >
            {item.label}
          </Link>
        );
      })}
    </nav>
  );
}

/** 일반 화면 공통 틀: GNB(위 고정) + (좌측 메뉴) + 본문 + 푸터(화면 바닥에 붙음) */
export function MainLayout() {
  // 로그인 상태 (ACC-02-01). loading 동안은 GNB 오른쪽·내 여행을 비워 비회원 버튼이 깜빡이지 않게 한다
  const { status, member, isAdmin } = useAuth();
  const loading = status === 'loading';
  // 401 LOGIN_REQUIRED → 로그인 화면 (ACC-07-01)
  useUnauthorizedRedirect();
  // 로그아웃 (ACC-02-02)
  const { pending: loggingOut, onLogout } = useLogoutButton();
  const matches = useMatches();
  const { pathname } = useLocation();
  const sideMenu = matches
    .map((match) => match.handle)
    .filter(isMainLayoutHandle)
    .at(-1)?.sideMenu;
  const hasAuthBackground = AUTH_BACKGROUND_PATHS.includes(pathname);

  return (
    <div className={hasAuthBackground ? 'pm-layout pm-layout--auth-bg' : 'pm-layout'}>
      <ScrollToTop />
      <header className="pm-gnb">
        <div className="pm-gnb__inner">
          <nav className="pm-gnb__nav">
            {/* 로고: 파랑 비행기 + PlanMate (12/08 하영: 사각형 대신 일정표 그림 로고의 비행기) */}
            <Link to="/" className="pm-gnb__logo">
              <span className="pm-gnb__logo-mark" aria-hidden="true">
                <PlaneIcon color="currentColor" size={24} />
              </span>
              PlanMate
            </Link>
            {!loading && member && (
              <GnbLink to="/trips" activePrefix="/trips">
                내 여행
              </GnbLink>
            )}
            <GnbLink to="/community" activePrefix="/community">
              커뮤니티
            </GnbLink>
            <GnbLink to="/cs/faq" activePrefix="/cs">
              고객센터
            </GnbLink>
          </nav>
          <div className="pm-gnb__right">
            {loading ? null : member ? (
              <>
                {/* SUP-03-01 알림 종·배지·알림함 (회원 GNB에만) */}
                <NotificationBell />
                {/* ACC-07-03 일반 회원에게 관리자 메뉴 숨김. 실제 판정은 서버(AdminAccessChecker) */}
                {isAdmin && (
                  <GnbLink to="/admin" activePrefix="/admin">
                    관리자
                  </GnbLink>
                )}
                <GnbLink to="/mypage" activePrefix="/mypage">
                  내 정보
                </GnbLink>
                <Button variant="text" className="pm-gnb__logout" onClick={onLogout} loading={loggingOut}>
                  로그아웃
                </Button>
              </>
            ) : (
              <>
                <Link to="/login" className="pm-btn pm-btn--secondary">
                  로그인
                </Link>
                <Link to="/signup" className="pm-btn pm-btn--primary">
                  회원가입
                </Link>
              </>
            )}
          </div>
        </div>
      </header>
      {/* key: 로그인 ↔ 가입처럼 배경이 있는 화면끼리 옮겨도 새로 그려서 비행기가 처음부터 다시 난다 */}
      {hasAuthBackground && <AuthBackground key={pathname} />}
      <div className="pm-layout__body">
        {sideMenu === 'mypage' && <SideMenu title="마이페이지" items={MYPAGE_MENU} />}
        {sideMenu === 'cs' && <SideMenu title="고객센터" items={CS_MENU} />}
        <main className="pm-layout__content">
          <Outlet />
        </main>
      </div>
      <Footer variant={footerVariantOf(pathname)} />
    </div>
  );
}
