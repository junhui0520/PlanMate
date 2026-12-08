import { Link, Outlet, useLocation } from 'react-router';
import { Button } from '../../shared/components/Button';
import { useAuth, useLogoutButton, useUnauthorizedRedirect } from '../../features/auth/hooks/useAuth';
import { PlaneIcon } from '../../features/export/components/TicketIcons';
import { Footer } from './Footer';
import { ScrollToTop } from './ScrollToTop';
import { SideMenu } from './MainLayout';
import type { SideMenuItem } from './MainLayout';

// 관리자 좌측 메뉴 (Figma A-18, 제목 없음)
const ADMIN_MENU: SideMenuItem[] = [
  { label: '회원 관리', to: '/admin/members', isActive: (pathname) => pathname.startsWith('/admin/members') },
  { label: '신고 관리', to: '/admin/reports', isActive: (pathname) => pathname.startsWith('/admin/reports') },
  { label: 'FAQ 관리', to: '/admin/faqs', isActive: (pathname) => pathname.startsWith('/admin/faqs') },
  { label: '1:1 문의 관리', to: '/admin/inquiries', isActive: (pathname) => pathname.startsWith('/admin/inquiries') },
];

/**
 * 관리자 화면 공통 틀: 관리자 GNB + 관리자 메뉴 + 본문 + 흰 푸터.
 * 보호는 서버(ADMIN_ONLY·LOGIN_REQUIRED) + 첫 API 응답으로(결정 8, 라우트 보호 없음) (ACC-07-03)
 */
export function AdminLayout() {
  // 로그인한 관리자 닉네임 (ACC-02-01)
  const { member } = useAuth();
  // 401 LOGIN_REQUIRED → 로그인 화면 (ACC-07-01)
  useUnauthorizedRedirect();
  // 로그아웃 (ACC-02-02)
  const { pending: loggingOut, onLogout } = useLogoutButton();
  const { pathname } = useLocation();
  const adminActive = pathname.startsWith('/admin');

  return (
    <div className="pm-layout">
      <ScrollToTop />
      <header className="pm-gnb">
        <div className="pm-gnb__inner">
          <nav className="pm-gnb__nav">
            {/* Figma: 로고 누름 → 메인 · 모든 화면 공통. 파랑 비행기 + PlanMate (12/08 하영: 사각형 대신 일정표 그림 로고의 비행기) */}
            <Link to="/" className="pm-gnb__logo">
              <span className="pm-gnb__logo-mark" aria-hidden="true">
                <PlaneIcon color="currentColor" size={24} />
              </span>
              PlanMate
            </Link>
            <Link
              to="/admin/members"
              className={adminActive ? 'pm-gnb__link is-active' : 'pm-gnb__link'}
              aria-current={adminActive ? 'page' : undefined}
            >
              관리자
            </Link>
          </nav>
          <div className="pm-gnb__right">
            <span className="pm-gnb__member">{member ? `관리자 · ${member.nickname}` : '관리자'}</span>
            <Button variant="text" className="pm-gnb__logout" onClick={onLogout} loading={loggingOut}>
              로그아웃
            </Button>
          </div>
        </div>
      </header>
      <div className="pm-layout__body">
        <SideMenu items={ADMIN_MENU} />
        <main className="pm-layout__content">
          <Outlet />
        </main>
      </div>
      {/* 관리자 화면은 작업 화면이라 흰 푸터 (디자인2 A-18~24·E-08~11) */}
      <Footer variant="plain" />
    </div>
  );
}
