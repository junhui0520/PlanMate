import { Link } from 'react-router';

/**
 * 모든 화면 맨 아래 공통 푸터 (디자인2/푸터 700:2410, 디자인2/푸터 · 작업 화면 871:9961).
 * - 'sky': 페이지 바탕색에서 저녁 하늘로 이어지는 그라데이션 푸터 (메인·인증·초대·커뮤니티)
 * - 'plain': 흰 바탕의 얇은 푸터 (여행·내 정보·고객센터·관리자 같은 작업 화면)
 * 공지사항·약관·개인정보 처리방침은 아직 화면이 없어 글자만 보여 준다.
 */
export type FooterVariant = 'sky' | 'plain';

type FooterItem = { label: string; to?: string };

const GROUPS: { title: string; items: FooterItem[] }[] = [
  {
    title: '서비스',
    items: [
      { label: '내 여행', to: '/trips' },
      { label: '커뮤니티', to: '/community' },
      { label: '새 여행 만들기', to: '/trips/new' },
    ],
  },
  {
    title: '고객센터',
    items: [{ label: '공지사항' }, { label: '자주 묻는 질문', to: '/cs/faq' }, { label: '1:1 문의', to: '/cs/inquiries/new' }],
  },
  {
    title: '약관',
    items: [{ label: '서비스 이용약관' }, { label: '개인정보 처리방침' }],
  },
];

// 외부 데이터 출처 (날씨 Open-Meteo 출처 표시 등, 디자인2 그대로)
const SOURCES = '지도 카카오맵 · Google Maps   |   날씨 Open-Meteo   |   환율 한국수출입은행   |   AI 추천 EXAONE';

export function Footer({ variant }: { variant: FooterVariant }) {
  return (
    <footer className={`pm-footer pm-footer--${variant}`}>
      <div className="pm-footer__inner">
        <div className="pm-footer__line" />
        <div className="pm-footer__links">
          <div className="pm-footer__brand">
            <span className="pm-footer__logo">PlanMate</span>
            <span className="pm-footer__tagline">함께 짜는 여행 플래너</span>
          </div>
          {GROUPS.map((group) => (
            <div key={group.title} className="pm-footer__group">
              <span className="pm-footer__group-title">{group.title}</span>
              {group.items.map((item) =>
                item.to ? (
                  <Link key={item.label} to={item.to} className="pm-footer__link">
                    {item.label}
                  </Link>
                ) : (
                  <span key={item.label} className="pm-footer__link">
                    {item.label}
                  </span>
                ),
              )}
            </div>
          ))}
        </div>
        <div className="pm-footer__info">
          <p className="pm-footer__source">{SOURCES}</p>
          <p className="pm-footer__copy">© 2026 PlanMate. All rights reserved.</p>
        </div>
        {variant === 'sky' && (
          <p className="pm-footer__big" aria-hidden="true">
            PlanMate
          </p>
        )}
      </div>
    </footer>
  );
}
