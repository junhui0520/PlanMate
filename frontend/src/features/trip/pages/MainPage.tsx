/*
 * 메인 화면 (TRP-02-03, Figma '디자인' MAIN-01 비회원·MAIN-02 회원). 주소: /
 * - 회원: 인사 문구 + [새 여행 만들기] / 다가오는 여행 카드(카드 아무 데나 눌러 열기 + 화살표, 12/04 팀 결정) /
 *         내가 북마크한 여행 4개(D) / 커뮤니티 인기 여행 3개(D)
 *   여행이 하나도 없으면 "첫 여행을 만들어 볼까요?" + 빈 카드 [새 여행 만들기] (Figma MAIN-02 여행 없음)
 * - 비회원: 소개(+ 일정 미리보기 그림) / "여행 준비, 이렇게 함께해요" 스크롤 4단계 / 커뮤니티 인기 여행 3개
 * 로그인 여부는 A의 useAuth로 읽는다(AGENTS §7). 인기 여행·북마크는 D의 API, 인기 여행 카드는 D의 PostCard.
 */
import { useEffect, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { Link, useNavigate } from 'react-router';
import { ApiError, toImageSrc } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Loading } from '../../../shared/components/Loading';
import { Modal } from '../../../shared/components/Modal';
import { useToast } from '../../../shared/hooks/useToast';
import { formatPeriod } from '../../../shared/utils/date';
import { useAuth } from '../../auth/hooks/useAuth';
import { getMyBookmarks, getPublicPosts } from '../../community/api/communityApi';
import type { MyBookmarkItem, PostListItem } from '../../community/api/communityApi';
import PostCard from '../../community/components/PostCard';
import '../../community/pages/CommunityListPage.css'; // PostCard 모양 (D 화면과 같은 카드)
import { checkTripCreatable, getMain } from '../api/tripApi';
import type { TripRole, UpcomingTrip } from '../api/tripApi';
import './MainPage.css';

// 안내 문구 (기능정의서 TRP-02-03·TRP-01-01 그대로)
const MSG_NO_UPCOMING = '다가오는 여행이 없어요. 새 여행을 만들어 보세요.';
const MSG_LOAD_FAILED = '목록을 불러오지 못했어요.';
const MSG_LIMIT =
  '참여 중인 여행을 포함해 여행은 최대 3개까지 가질 수 있어요. 기존 여행을 삭제하거나 나가면 더 만들 수 있어요.';
// Figma MAIN-02 (여행 없음·북마크 없음) 문구
const MSG_NO_TRIP_TITLE = '아직 만든 여행이 없어요';
const MSG_NO_TRIP_BODY = '여행을 만들고 초대 링크로 함께 갈 사람을 불러 보세요.';
const MSG_NO_BOOKMARK = '아직 북마크한 여행이 없어요. 커뮤니티에서 마음에 드는 여행을 저장해 보세요.';
const POPULAR_COUNT = 3; // 커뮤니티 인기 여행 위 3개
const BOOKMARK_COUNT = 4; // 메인에 보이는 북마크 4개

const ROLE_LABELS: Record<TripRole, string> = { OWNER: '소유자', EDITOR: '편집', VIEWER: '조회' };

export function MainPage() {
  const auth = useAuth();
  if (auth.status === 'loading') return <Loading count={3} />;
  // 로그인 회원이면 회원 메인
  if (auth.member) return <MemberMain nickname={auth.member.nickname} />;
  return <GuestMain />;
}

// ===== 회원 메인 (MAIN-02) =====

interface MemberMainProps {
  nickname: string;
}

// tripCount: 다가오는 여행이 없을 때만 확인한 내 활성 여행 수 (0이면 "첫 여행" 화면)
type MainState =
  | { status: 'loading' }
  | { status: 'error' }
  | { status: 'done'; upcoming: UpcomingTrip | null; tripCount: number | null };

function MemberMain({ nickname }: MemberMainProps) {
  const navigate = useNavigate();
  const toast = useToast();
  const [state, setState] = useState<MainState>({ status: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);
  const [checking, setChecking] = useState(false); // [새 여행 만들기] 개수 확인 중
  const [limitOpen, setLimitOpen] = useState(false);

  useEffect(() => {
    let ignore = false;
    getMain()
      .then(async (res) => {
        let tripCount: number | null = null;
        if (!res.upcomingTrip) {
          // 다가오는 여행이 없으면 여행이 아예 없는지(첫 여행 화면) 확인. 3개가 찼으면 TRIP_LIMIT_EXCEEDED
          tripCount = await checkTripCreatable()
            .then((check) => check.activeTripCount)
            .catch((error: unknown) => (error instanceof ApiError && error.code === 'TRIP_LIMIT_EXCEEDED' ? 3 : null));
        }
        if (!ignore) setState({ status: 'done', upcoming: res.upcomingTrip, tripCount });
      })
      .catch((error: unknown) => {
        if (ignore) return;
        setState({ status: 'error' });
        if (error instanceof ApiError && error.status === 401) return; // client.ts가 로그인 화면으로 보낸다
        toast.show({
          message: MSG_LOAD_FAILED,
          type: 'error',
          action: {
            label: '다시 시도',
            onClick: () => {
              setState({ status: 'loading' });
              setReloadKey((k) => k + 1);
            },
          },
        });
      });
    return () => {
      ignore = true;
    };
  }, [reloadKey, toast]);

  // [새 여행 만들기]: 개수 확인 -> 3개 미만이면 생성 화면, 3개면 안내 창만 (TRP-01-01 생성 개수 규칙과 같음)
  const startCreate = async () => {
    setChecking(true);
    try {
      await checkTripCreatable();
      navigate('/trips/new');
    } catch (error) {
      if (error instanceof ApiError && error.code === 'TRIP_LIMIT_EXCEEDED') {
        setLimitOpen(true);
      } else if (error instanceof ApiError && error.status !== 401 && error.message) {
        toast.show({ message: error.message, type: 'error' });
      }
    } finally {
      setChecking(false);
    }
  };

  const upcoming = state.status === 'done' ? state.upcoming : null;
  const noTrip = state.status === 'done' && !upcoming && state.tripCount === 0;

  // 인사 문구: D-n이면 "지은님, 다음 여행이 8일 남았어요", 여행이 없으면 "지은님, 첫 여행을 만들어 볼까요?"(Figma),
  // 여행 중이거나 다가오는 여행만 없으면 "지은님, 안녕하세요"(12/03 B)
  const greeting =
    upcoming && upcoming.daysLeft !== null
      ? `${nickname}님, 다음 여행이 ${upcoming.daysLeft}일 남았어요`
      : noTrip
        ? `${nickname}님, 첫 여행을 만들어 볼까요?`
        : `${nickname}님, 안녕하세요`;

  return (
    <section className="main-page">
      <div className="main-page__head">
        <h1 className="main-page__greeting">{state.status === 'loading' ? '' : greeting}</h1>
        {!noTrip && (
          <Button variant="secondary" onClick={startCreate} loading={checking} loadingText="확인 중...">
            새 여행 만들기
          </Button>
        )}
      </div>

      {/* 불러오는 중: 카드 자리에 빈 카드(스켈레톤), 스피너 없음 */}
      {state.status === 'loading' && <Loading count={1} />}

      {state.status === 'done' && upcoming && (
        <div className="main-page__block">
          <div className="main-page__more-row">
            <Link to="/trips" className="main-page__more">
              전체보기
            </Link>
          </div>
          <UpcomingCard trip={upcoming} />
        </div>
      )}

      {state.status === 'done' && !upcoming && (
        <div className="main-empty">
          <span className="main-empty__plus" aria-hidden="true">
            +
          </span>
          {noTrip ? (
            <>
              <strong className="main-empty__title">{MSG_NO_TRIP_TITLE}</strong>
              <p className="main-empty__body">{MSG_NO_TRIP_BODY}</p>
            </>
          ) : (
            <p className="main-empty__body">{MSG_NO_UPCOMING}</p>
          )}
          <Button onClick={startCreate} loading={checking} loadingText="확인 중...">
            새 여행 만들기
          </Button>
          {!noTrip && (
            <Link to="/trips" className="main-page__more">
              전체보기
            </Link>
          )}
        </div>
      )}

      <BookmarkedTrips />

      <PopularTrips />

      <Modal
        open={limitOpen}
        size="sm"
        footer={
          <>
            <Button variant="secondary" disabled>
              구독 알아보기(준비 중)
            </Button>
            <Button onClick={() => setLimitOpen(false)}>확인</Button>
          </>
        }
      >
        {MSG_LIMIT}
      </Modal>
    </section>
  );
}

// 다가오는 여행 카드 (Figma MAIN-02): 제목 + "D-8"/"여행 중" / 도시 · 기간 · 인원 · 역할 / 일정·후보·체크리스트 칸
// 카드 아무 데나 누르면 여행으로 들어가고, 오른쪽 두꺼운 화살표로 들어갈 수 있다는 걸 알린다 (12/04 팀 결정)
function UpcomingCard({ trip }: { trip: UpcomingTrip }) {
  // Figma MAIN-02 (12/04 수정): 제목·D-day·정보. 일정·후보·체크리스트 개수 칸은 빠졌다
  // 카드 전체를 누르면 여행 화면으로 (오른쪽 화살표, 12/04 B 결정: [여행 열기] 버튼 대신)
  return (
    <Link to={`/trips/${trip.tripId}`} className="upcoming-card" aria-label={`${trip.title} 여행 열기`}>
      <div className="upcoming-card__main">
        <div className="upcoming-card__title-row">
          <span className="upcoming-card__title">{trip.title}</span>
          <span className="upcoming-card__badge">{trip.traveling ? '여행 중' : `D-${trip.daysLeft}`}</span>
        </div>
        <span className="upcoming-card__sub">
          {trip.cityName} · {formatPeriod(trip.startDate, trip.endDate)} · {trip.peopleCount}명 ·{' '}
          {ROLE_LABELS[trip.myRole]}
        </span>
      </div>
      <ArrowIcon />
    </Link>
  );
}

function ArrowIcon() {
  return (
    <svg
      className="upcoming-card__arrow"
      width="32"
      height="32"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="3"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <line x1="4" y1="12" x2="19" y2="12" />
      <polyline points="13 6 19 12 13 18" />
    </svg>
  );
}

// ===== 내가 북마크한 여행 (Figma MAIN-02, D PUB-06-02 내 북마크) =====

type BookmarkState = { status: 'loading' } | { status: 'error' } | { status: 'done'; items: MyBookmarkItem[] };

function BookmarkedTrips() {
  const [state, setState] = useState<BookmarkState>({ status: 'loading' });

  useEffect(() => {
    let ignore = false;
    getMyBookmarks()
      .then((res) => {
        // 지금 볼 수 있는 게시물만 앞에서 4개
        const items = res.content.filter((item) => item.visible && item.post !== null).slice(0, BOOKMARK_COUNT);
        if (!ignore) setState({ status: 'done', items });
      })
      .catch(() => {
        if (!ignore) setState({ status: 'error' });
      });
    return () => {
      ignore = true;
    };
  }, []);

  // 불러오지 못하면 이 칸만 조용히 숨긴다 (메인의 다른 칸은 그대로)
  if (state.status === 'error') return null;

  return (
    <div className="main-section">
      <div className="popular__head">
        <h2 className="main-page__section-title">내가 북마크한 여행</h2>
        {state.status === 'done' && state.items.length > 0 && (
          <Link to="/mypage/bookmarks" className="popular__more">
            더보기
          </Link>
        )}
      </div>
      {state.status === 'loading' && <Loading count={1} />}
      {state.status === 'done' && state.items.length === 0 && (
        <div className="main-bookmark-empty">
          <p>{MSG_NO_BOOKMARK}</p>
          <Link to="/community" className="pm-btn pm-btn--secondary">
            커뮤니티 보기
          </Link>
        </div>
      )}
      {state.status === 'done' && state.items.length > 0 && (
        <ul className="main-bookmarks">
          {state.items.map((item) => (
            <li key={item.bookmarkId}>{item.post && <BookmarkCard post={item.post} />}</li>
          ))}
        </ul>
      )}
    </div>
  );
}

function BookmarkCard({ post }: { post: PostListItem }) {
  const sub = [post.cityName, post.days !== null ? `${post.days}일` : null].filter(Boolean).join(' · ');
  const meta = [post.authorNickname, `좋아요 ${post.likeCount}`].filter(Boolean).join(' · ');
  const imageSrc = toImageSrc(post.imageUrl);
  return (
    <Link to={`/community/${post.postId}`} className="main-bookmark">
      {imageSrc ? (
        <img className="main-bookmark__thumb" src={imageSrc} alt="" />
      ) : (
        <span className="main-bookmark__thumb" aria-hidden="true">
          <ImageIcon />
        </span>
      )}
      <span className="main-bookmark__text">
        <strong className="main-bookmark__title">{post.title}</strong>
        {sub && <span className="main-bookmark__sub">{sub}</span>}
        <span className="main-bookmark__meta">{meta}</span>
      </span>
      <svg className="main-bookmark__mark" width="18" height="22" viewBox="0 0 18 22" aria-label="북마크함" role="img">
        <path d="M2 1h14a1 1 0 0 1 1 1v19l-8-5-8 5V2a1 1 0 0 1 1-1z" />
      </svg>
    </Link>
  );
}

function ImageIcon() {
  return (
    <svg
      width="18"
      height="18"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      aria-hidden="true"
    >
      <rect x="3" y="3" width="18" height="18" rx="2" />
      <circle cx="9" cy="9" r="2" />
      <path d="M21 15l-5-5L5 21" />
    </svg>
  );
}

// ===== 비회원 메인 (MAIN-01) =====

// "여행 준비, 이렇게 함께해요" 4단계 (Figma MAIN-01 스크롤 섹션)
const STEPS = [
  { title: '함께 일정 짜기', body: '초대 링크로 참여자를 모으고 같은 일정을 함께 고쳐요.' },
  { title: 'AI 일정 추천', body: '후보 장소와 조건으로 하루 동선을 짜 줘요.' },
  { title: '경비·환율', body: '공통 경비와 개인 경비를 나눠 적고 원화로 합산해요.' },
  { title: '체크리스트', body: '함께 준비할 것과 내 준비물을 따로 챙겨요.' },
];

function GuestMain() {
  return (
    <section className="main-page">
      <GuestScene />

      {/* 비회원도 커뮤니티 인기 여행을 본다 (A가 GET /api/community/posts를 로그인 없이 열어 둠, 12/01) */}
      <Reveal>
        <PopularTrips />
      </Reveal>
    </section>
  );
}

// 화면에 들어오면(15% 이상 보이면) 한 번 나타나는 묶음 (비회원 인기 여행, 토스 홈 참고)
function Reveal({ children }: { children: ReactNode }) {
  const ref = useRef<HTMLDivElement>(null);
  const [visible, setVisible] = useState(false);
  useEffect(() => {
    const node = ref.current;
    if (!node) return;
    const observer = new IntersectionObserver(
      ([entry]) => {
        if (entry.isIntersecting) {
          setVisible(true);
          observer.disconnect();
        }
      },
      { threshold: 0.15 },
    );
    observer.observe(node);
    return () => observer.disconnect();
  }, []);
  return (
    <div ref={ref} className={`guest-reveal${visible ? ' is-visible' : ''}`}>
      {children}
    </div>
  );
}

/*
 * 비회원 위쪽 소개 + "여행 준비, 이렇게 함께해요" (디자인 메모 2-1, 토스 홈 참고, 12/04 B)
 * - 두 부분을 화면 하나에 붙여(sticky) 이어서 보여 준다. 오른쪽 미리보기 창은 처음부터 끝까지 같은 자리에 그대로 있고
 *   (토스의 폰처럼), 스크롤하면 왼쪽 글과 창 안 화면만 바뀐다
 *   0: 위쪽 소개("친구·가족과 함께 짜는 여행 일정") -> 1~4: 단계 소개 (스크롤 위치 기준, 한 단계에 화면 높이 60%)
 * - 왼쪽 글: 이전 글은 흐려지며 살짝 위로, 새 글은 아래에서 살짝 올라오며 나타남
 * - 창: 단계로 넘어가면 위에 주소창 줄이 생기고, 안 화면이 흐려지며 바뀐 뒤 그 단계의 핵심 칸 하나가 떠오른다
 * - 단계 제목을 누르면 그 단계로 바로 바뀐다. 움직임 줄이기 설정이면 움직임 없이 바로 바뀜(CSS)
 */
function GuestScene() {
  const sceneRef = useRef<HTMLDivElement>(null);
  const stickyRef = useRef<HTMLDivElement>(null);
  // 붙는 화면의 실제 높이. 마지막 단계가 끝나면 바로 아래 인기 여행이 이어서 올라오게 영역 높이를 여기에 맞춘다
  const [stickyHeight, setStickyHeight] = useState(0);
  const [phase, setPhase] = useState(0); // 0 = 위쪽 소개, 1~4 = 단계
  const [leaving, setLeaving] = useState<number | null>(null); // 흐려지며 사라지는 이전 화면
  const shownPhase = useRef(0);
  // 붙는 위치 = 처음 화면에서 이 영역이 놓인 높이. 그래서 처음부터 움직이지 않고 그 자리에 붙어 있다
  const [pinTop, setPinTop] = useState(0);
  const pinTopRef = useRef(0);

  useEffect(() => {
    if (leaving === null) return;
    const timer = window.setTimeout(() => setLeaving(null), 400);
    return () => window.clearTimeout(timer);
  }, [leaving]);

  useEffect(() => {
    const onScroll = () => {
      const scene = sceneRef.current;
      if (!scene) return;
      const passed = pinTopRef.current - scene.getBoundingClientRect().top; // 붙은 뒤 스크롤한 거리
      const per = window.innerHeight * 0.6;
      const next = Math.min(STEPS.length, Math.max(0, Math.floor(passed / per)));
      if (next === shownPhase.current) return;
      setLeaving(shownPhase.current);
      shownPhase.current = next;
      setPhase(next);
    };
    const measure = () => {
      const scene = sceneRef.current;
      if (!scene) return;
      const top = Math.round(scene.getBoundingClientRect().top + window.scrollY);
      const next = Math.min(top, 120); // 상단 메뉴 + 본문 여백만큼 (너무 아래면 120에서 멈춤)
      pinTopRef.current = next;
      setPinTop(next);
      setStickyHeight(stickyRef.current?.offsetHeight ?? 0);
      onScroll();
    };
    measure();
    // 단계 설명이 열리고 닫히거나 창이 커지며 높이가 바뀌어도 다시 잰다
    const observer = new ResizeObserver(measure);
    if (stickyRef.current) observer.observe(stickyRef.current);
    window.addEventListener('scroll', onScroll, { passive: true });
    window.addEventListener('resize', measure);
    return () => {
      observer.disconnect();
      window.removeEventListener('scroll', onScroll);
      window.removeEventListener('resize', measure);
    };
  }, []);

  const jump = (index: number) => {
    const scene = sceneRef.current;
    if (!scene) return;
    const sceneTop = scene.getBoundingClientRect().top + window.scrollY;
    const reduce = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
    window.scrollTo({
      top: sceneTop - pinTopRef.current + (index + 1) * window.innerHeight * 0.6 + 1,
      behavior: reduce ? 'auto' : 'smooth',
    });
  };

  const step = phase - 1; // 단계 번호 (0~3), 소개 화면이면 -1
  const hero = phase === 0;

  return (
    <div className="guest-scene" ref={sceneRef} style={{ height: `calc(${stickyHeight}px + ${STEPS.length} * 60vh)` }}>
      <div
        className="guest-scene__sticky"
        ref={stickyRef}
        style={{ top: pinTop, ['--pin-top' as string]: `${pinTop}px` }}
      >
        <div className="guest-scene__text">
          <div className={`guest-hero__text${hero ? ' is-shown' : ' is-gone'}`} aria-hidden={!hero}>
            <h1 className="guest-hero__title">
              친구·가족과 함께 짜는
              <br />
              여행 일정
            </h1>
            <p className="guest-hero__body">
              하나의 일정을 여럿이 함께 고치고, AI 추천으로 하루 동선을 정리하고, 경비와 준비물까지 한곳에서 챙겨요.
            </p>
            <div className="guest-hero__buttons">
              <Link to="/signup" className="pm-btn pm-btn--primary" tabIndex={hero ? undefined : -1}>
                회원가입하고 시작하기
              </Link>
              <Link to="/login" className="pm-btn pm-btn--secondary" tabIndex={hero ? undefined : -1}>
                로그인
              </Link>
            </div>
          </div>

          <div className={`guest-steps__text${hero ? ' is-waiting' : ' is-shown'}`} aria-hidden={hero}>
            <h2 className="guest-steps__title">
              여행 준비,
              <br />
              이렇게 함께해요
            </h2>
            <ol className="guest-steps__list">
              {STEPS.map((s, index) => (
                <li key={s.title} className={`guest-steps__item${index === step ? ' is-active' : ''}`}>
                  <button
                    type="button"
                    className="guest-steps__button"
                    onClick={() => jump(index)}
                    aria-current={index === step}
                    tabIndex={hero ? -1 : undefined}
                  >
                    {index === step && <span className="guest-steps__no">{index + 1}단계</span>}
                    <span className="guest-steps__name">{s.title}</span>
                    {index === step && <span className="guest-steps__body">{s.body}</span>}
                  </button>
                </li>
              ))}
            </ol>
          </div>
        </div>

        {/* 미리보기 창: 처음부터 끝까지 같은 자리. 실제 서비스 화면 캡처로 바꿀 자리 (Figma) */}
        <div className={`guest-steps__preview${hero ? ' is-hero' : ''}`} aria-hidden="true">
          <div className="guest-steps__window">
            <span className="guest-steps__dots">
              <i />
              <i />
              <i />
            </span>
            planmate
          </div>
          <div className="guest-steps__stage">
            {leaving !== null && (
              <div key={`out-${leaving}`} className="guest-steps__card is-leaving">
                <StepPreview step={leaving - 1} />
              </div>
            )}
            <div key={`in-${phase}`} className={`guest-steps__card${hero ? ' is-hero' : ''}`}>
              <StepPreview step={step} />
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}

// ----- 미리보기 그림 (꾸밈용 예시 값, Figma MAIN-01 그대로) -----

function StepPreview({ step }: { step: number }) {
  if (step < 0) return <HeroPreview />;
  if (step === 1) return <StepAi />;
  if (step === 2) return <StepBudget />;
  if (step === 3) return <StepChecklist />;
  return <StepSchedule />;
}

// 위쪽 소개 화면의 미리보기: 일정 목록 + 지도
function HeroPreview() {
  return (
    <>
      <PreviewTitle />
      <div className="guest-hero__preview-body">
        <PreviewVisits />
        <svg className="guest-hero__map" viewBox="0 0 230 120">
          <polyline points="40,22 112,74 182,34" />
          <PreviewPin x={40} y={22} no={1} />
          <PreviewPin x={112} y={74} no={2} />
          <PreviewPin x={182} y={34} no={3} />
        </svg>
      </div>
    </>
  );
}

function PreviewTitle() {
  return (
    <div className="preview__title-row">
      <strong>도쿄 3박 4일 가족여행</strong>
      <span className="preview__editing">
        <span className="preview__avatars">
          <i />
          <i />
          <i />
        </span>
        4명 함께 편집 중
      </span>
      <span className="preview__chips">
        <span className="preview__chip is-active">1일차</span>
        <span className="preview__chip">2일차</span>
        <span className="preview__chip">3일차</span>
        <span className="preview__chip">4일차</span>
      </span>
    </div>
  );
}

const PREVIEW_VISITS = [
  { name: '센소지', time: '오전 10:00 · 90분' },
  { name: '카페 A', time: '오전 11:55 · 45분' },
  { name: '스카이트리', time: '오후 12:50 · 120분' },
  { name: '우에노 공원', time: '오후 03:00 · 90분' },
];

function PreviewVisits({ count = 3, editingIndex }: { count?: number; editingIndex?: number }) {
  return (
    <ul className="preview__visits">
      {PREVIEW_VISITS.slice(0, count).map((v, index) => (
        <li key={v.name} className={`preview__visit${index === editingIndex ? ' is-editing preview__focus' : ''}`}>
          <span className="preview__no">{index + 1}</span>
          <span className="preview__visit-text">
            <strong>{v.name}</strong>
            <span>{v.time}</span>
          </span>
          {index === editingIndex && <span className="preview__tag">민수님이 고치는 중</span>}
        </li>
      ))}
    </ul>
  );
}

function PreviewPin({ x, y, no }: { x: number; y: number; no: number }) {
  return (
    <g transform={`translate(${x - 9} ${y - 22})`}>
      <path className="preview__pin" d="M9 0a9 9 0 0 1 9 9c0 6-9 13-9 13S0 15 0 9a9 9 0 0 1 9-9z" />
      <text x="9" y="12" textAnchor="middle" className="preview__pin-no">
        {no}
      </text>
    </g>
  );
}

function StepSchedule() {
  return (
    <>
      <PreviewTitle />
      <PreviewVisits count={4} editingIndex={1} />
    </>
  );
}

function StepAi() {
  const days: { label: string; places: string[] }[] = [
    { label: '1일차', places: ['센소지', '카페 A', '스카이트리'] },
    { label: '2일차', places: ['츠키지 시장', '긴자', '도쿄 타워'] },
  ];
  return (
    <>
      <div className="preview__head">
        <strong>
          AI 추천안 미리보기 <span className="preview__badge">추천 완료</span>
        </strong>
        <span className="preview__sub">이동시간 합계 1시간 40분</span>
      </div>
      <div className="preview__columns">
        {days.map((day) => (
          <div key={day.label}>
            <span className="preview__sub">{day.label}</span>
            <ul className="preview__visits">
              {day.places.map((place, index) => (
                <li key={place} className="preview__visit">
                  <span className="preview__no">{index + 1}</span>
                  <strong>{place}</strong>
                </li>
              ))}
            </ul>
          </div>
        ))}
      </div>
      <p className="preview__note preview__focus">
        추천 이유: 가까운 장소끼리 같은 날로 묶고, 필수 방문은 모두 넣었어요.
      </p>
      <PreviewButtons left="다시 추천" right="일정에 적용하기" />
    </>
  );
}

function StepBudget() {
  const items = [
    { tag: '숙소', name: '호텔 3박', amount: '¥48,000' },
    { tag: '교통', name: '스카이라이너', amount: '¥5,140' },
    { tag: '식비', name: '첫날 저녁', amount: '¥12,000' },
    { tag: '입장권', name: '스카이트리', amount: '₩28,000' },
  ];
  return (
    <>
      <div className="preview__head">
        <strong>예상 경비</strong>
        <span className="preview__sub">공통 경비 · 4명</span>
      </div>
      <ul className="preview__visits">
        {items.map((item) => (
          <li key={item.name} className="preview__visit">
            <span className="preview__tag-gray">{item.tag}</span>
            <strong>{item.name}</strong>
            <span className="preview__amount">{item.amount}</span>
          </li>
        ))}
      </ul>
      <div className="preview__total preview__focus">
        <span className="preview__sub">통화별 합계</span>
        <strong>¥65,140 · ₩28,000</strong>
        <span>전체 합계 보기</span>
        <span className="preview__sub">원화로 약 ₩623,000</span>
      </div>
    </>
  );
}

function StepChecklist() {
  const items = [
    { name: '여권 챙기기', done: true, focus: false },
    { name: '포켓 와이파이 예약', done: true, focus: true },
    { name: '트래블카드 충전', done: false, focus: false },
    { name: '상비약', done: false, focus: false },
    { name: '우산', done: false, focus: false },
  ];
  return (
    <>
      <div className="preview__head">
        <strong>체크리스트</strong>
        <span className="preview__sub">2/5 완료</span>
      </div>
      <span className="preview__chips">
        <span className="preview__chip is-active">함께 준비</span>
        <span className="preview__chip">내 준비물</span>
      </span>
      <ul className="preview__visits">
        {items.map((item) => (
          <li
            key={item.name}
            className={`preview__visit${item.done ? ' is-done' : ''}${item.focus ? ' preview__focus' : ''}`}
          >
            <span className={`preview__check${item.done ? ' is-checked' : ''}`} />
            <strong>{item.name}</strong>
          </li>
        ))}
      </ul>
    </>
  );
}

function PreviewButtons({ left, right }: { left: ReactNode; right: ReactNode }) {
  return (
    <div className="preview__buttons">
      <span className="pm-btn pm-btn--secondary">{left}</span>
      <span className="pm-btn pm-btn--primary">{right}</span>
    </div>
  );
}

// ===== 커뮤니티 인기 여행 3개 (회원·비회원 같음) =====

type PopularState = { status: 'loading' } | { status: 'error' } | { status: 'done'; posts: PostListItem[] };

function PopularTrips() {
  const [state, setState] = useState<PopularState>({ status: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    let ignore = false;
    // 좋아요순 첫 10개 중 위 3개 (PUB-03-03 인기순)
    getPublicPosts({ sort: 'LIKES', page: 0 })
      .then((res) => {
        if (!ignore) setState({ status: 'done', posts: res.content.slice(0, POPULAR_COUNT) });
      })
      .catch(() => {
        if (!ignore) setState({ status: 'error' });
      });
    return () => {
      ignore = true;
    };
  }, [reloadKey]);

  return (
    <div className="popular">
      <div className="popular__head">
        <h2 className="main-page__section-title">커뮤니티 인기 여행</h2>
        <Link to="/community" className="popular__more">
          더보기
        </Link>
      </div>
      {state.status === 'loading' && <Loading count={1} />}
      {state.status === 'error' && (
        <EmptyState
          message={MSG_LOAD_FAILED}
          action={
            <Button
              variant="secondary"
              onClick={() => {
                setState({ status: 'loading' });
                setReloadKey((k) => k + 1);
              }}
            >
              다시 시도
            </Button>
          }
        />
      )}
      {state.status === 'done' && (
        <ul className="popular__grid">
          {state.posts.map((post) => (
            <li key={post.postId}>
              <PostCard post={post} variant="plain" />
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
