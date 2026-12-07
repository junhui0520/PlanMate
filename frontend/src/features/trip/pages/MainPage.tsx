/*
 * 메인 화면 (TRP-02-03, 디자인2 MAIN-01 비회원·MAIN-02 회원). 주소: /
 * - 회원: 인사 문구 + [새 여행 만들기] / 다가오는 여행 카드(파랑 그라데이션 판, 카드 아무 데나 눌러 열기 + 화살표, 12/04 팀 결정) /
 *         내가 북마크한 여행 4개(D, 흰 알약) / 커뮤니티 인기 여행 3개(D, 순위 줄)
 *   여행이 하나도 없으면 "첫 여행을 만들어 볼까요?" + 빈 카드 [새 여행 만들기] (Figma MAIN-02 여행 없음)
 * - 비회원: MainGuest.tsx (디자인2 MAIN-01: 사진 첫 화면 + 이야기 01~05 + 도착)
 * 로그인 여부는 A의 useAuth로 읽는다(AGENTS §7). 인기 여행·북마크는 D의 API.
 */
import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { ApiError, toImageSrc } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Loading } from '../../../shared/components/Loading';
import { Modal } from '../../../shared/components/Modal';
import { useToast } from '../../../shared/hooks/useToast';
import { formatPeriod } from '../../../shared/utils/date';
import { useAuth } from '../../auth/hooks/useAuth';
import { getMyBookmarks } from '../../community/api/communityApi';
import type { MyBookmarkItem, PostListItem } from '../../community/api/communityApi';
import { checkTripCreatable, getMain } from '../api/tripApi';
import type { TripRole, UpcomingTrip } from '../api/tripApi';
import { countryName } from '../utils/country';
import { MainGuest } from './MainGuest';
import { usePopularPosts } from './usePopularPosts';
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
const BOOKMARK_COUNT = 4; // 메인에 보이는 북마크 4개

const ROLE_LABELS: Record<TripRole, string> = { OWNER: '소유자', EDITOR: '편집', VIEWER: '조회' };

export function MainPage() {
  const auth = useAuth();
  if (auth.status === 'loading') return <Loading count={3} />;
  // 로그인 회원이면 회원 메인
  if (auth.member) return <MemberMain nickname={auth.member.nickname} />;
  return <MainGuest />;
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
    <section className="main-page main-page--member">
      <div className="main-page__head">
        <h1 className="main-page__greeting">{state.status === 'loading' ? '' : greeting}</h1>
        {!noTrip && (
          <Button
            variant="secondary"
            className="main-page__new"
            onClick={startCreate}
            loading={checking}
            loadingText="확인 중..."
          >
            새 여행 만들기
          </Button>
        )}
      </div>

      {/* 불러오는 중: 카드 자리에 빈 카드(스켈레톤), 스피너 없음 */}
      {state.status === 'loading' && <Loading count={1} />}

      {state.status === 'done' && upcoming && (
        <div className="main-page__block">
          <UpcomingCard trip={upcoming} />
          {/* 카드 아래 오른쪽 "전체보기 →" (디자인2 MAIN-02) */}
          <div className="main-page__more-row">
            <Link to="/trips" className="main-page__more">
              전체보기
            </Link>
          </div>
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

// 다가오는 여행 카드 (디자인2 MAIN-02): 파랑 그라데이션 판 + 오른쪽 일정 동선 무늬(꾸밈)
// 왼쪽: "D-8"/"여행 중" 흰 알약 / "TOKYO" + "도쿄 · 일본"(내 여행 카드와 같은 도시 표시, 12/07 하영) / 제목 / 기간 · 인원 · 역할
// 12/04 결정대로 일정·후보·체크리스트 개수 알약과 [여행 열기] 버튼은 넣지 않고, 카드 전체를 누르면 여행 화면으로 (오른쪽 화살표)
function UpcomingCard({ trip }: { trip: UpcomingTrip }) {
  return (
    <Link to={`/trips/${trip.tripId}`} className="upcoming-card" aria-label={`${trip.title} 여행 열기`}>
      <RoutePattern />
      <div className="upcoming-card__main">
        <span className="upcoming-card__badge">{trip.traveling ? '여행 중' : `D-${trip.daysLeft}`}</span>
        <span className="upcoming-card__city">
          <span className="upcoming-card__city-en">{trip.cityNameEn.toUpperCase()}</span>
          <span className="upcoming-card__city-ko">
            {trip.cityName} · {countryName(trip.countryCode)}
          </span>
        </span>
        <span className="upcoming-card__title">{trip.title}</span>
        {/* 도시는 위에 크게 나오므로 여기서는 기간부터 */}
        <span className="upcoming-card__sub">
          {formatPeriod(trip.startDate, trip.endDate)} · {trip.peopleCount}명 · {ROLE_LABELS[trip.myRole]}
        </span>
      </div>
      <span className="upcoming-card__arrow" aria-hidden="true">
        <ArrowIcon />
      </span>
    </Link>
  );
}

// 카드 오른쪽 꾸밈: 옅은 격자 + 점선 동선 + 파란 점 3개 (디자인2 "일정 동선 무늬")
function RoutePattern() {
  return (
    <svg className="upcoming-card__pattern" viewBox="0 0 1120 380" preserveAspectRatio="xMaxYMid slice" aria-hidden="true">
      <path className="upcoming-card__grid" d="M0 120H1120M0 290H1120M600 0V380M860 0V380" />
      <path className="upcoming-card__route" d="M640 300C700 180 760 260 820 170C880 80 960 200 1040 110" />
      <circle className="upcoming-card__dot" cx="640" cy="300" r="13" />
      <circle className="upcoming-card__dot" cx="820" cy="170" r="13" />
      <circle className="upcoming-card__dot" cx="1040" cy="110" r="13" />
    </svg>
  );
}

function ArrowIcon() {
  return (
    <svg
      width="24"
      height="24"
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

// ===== 내가 북마크한 여행 (디자인2 MAIN-02 흰 알약, D PUB-06-02 내 북마크) =====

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

// 북마크 알약: 동그란 사진 / 제목 / "교토 · 3일 · 작성자" / 오른쪽 ♥ 좋아요 수
function BookmarkCard({ post }: { post: PostListItem }) {
  const sub = postSub(post);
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
      </span>
      <LikeCount count={post.likeCount} className="main-bookmark__like" />
    </Link>
  );
}

// "도쿄 · 4일 · 지은" (못 읽은 값은 빼고)
function postSub(post: PostListItem): string {
  return [post.cityName, post.days !== null ? `${post.days}일` : null, post.authorNickname].filter(Boolean).join(' · ');
}

// ♥ + 좋아요 수 (읽어 주는 글은 "좋아요 12")
function LikeCount({ count, className }: { count: number; className: string }) {
  return (
    <span className={className} aria-label={`좋아요 ${count}`}>
      <span className="main-heart" aria-hidden="true">
        ♥
      </span>
      <span aria-hidden="true">{count}</span>
    </span>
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

// ===== 커뮤니티 인기 여행 3개 (디자인2 MAIN-02: 큰 순위 숫자 + 동그란 사진 + 글 + ♥ 알약 + →) =====

function PopularTrips() {
  const { state, retry } = usePopularPosts();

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
            <Button variant="secondary" onClick={retry}>
              다시 시도
            </Button>
          }
        />
      )}
      {state.status === 'done' && (
        <ol className="popular__rank">
          {state.posts.map((post, index) => (
            <li key={post.postId}>
              <PopularRow post={post} rank={index + 1} />
            </li>
          ))}
        </ol>
      )}
    </div>
  );
}

function PopularRow({ post, rank }: { post: PostListItem; rank: number }) {
  const sub = postSub(post);
  const imageSrc = toImageSrc(post.imageUrl);
  return (
    <Link to={`/community/${post.postId}`} className={`popular-row${rank === 1 ? ' is-first' : ''}`}>
      <span className="popular-row__rank">{rank}</span>
      {imageSrc ? (
        <img className="popular-row__thumb" src={imageSrc} alt="" />
      ) : (
        // 사진이 없으면 연한 파랑 동그라미 안에 도시 이름 (커뮤니티 목록 카드와 같음)
        <span className="popular-row__thumb popular-row__thumb--default" aria-hidden="true">
          {post.cityName}
        </span>
      )}
      <span className="popular-row__text">
        <strong className="popular-row__title">{post.title}</strong>
        {sub && <span className="popular-row__sub">{sub}</span>}
      </span>
      <LikeCount count={post.likeCount} className="popular-row__like" />
      <span className="popular-row__go" aria-hidden="true">
        →
      </span>
    </Link>
  );
}
