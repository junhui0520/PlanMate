/*
 * 메인 화면 (TRP-02-03, Figma MAIN-01 비회원·MAIN-02 회원). 주소: /
 * - 회원: 인사 문구 + 다가오는 여행 1개 + [여행 열기] [새 여행 만들기] [내 여행 전체 보기] + 커뮤니티 인기 여행 3개
 * - 비회원: 서비스 소개 + [회원가입하고 시작하기] [로그인] + 커뮤니티 인기 여행 3개
 * 로그인 여부는 A의 useAuth로 읽는다(AGENTS §7). 인기 여행은 D의 공개 목록(좋아요순) 첫 3개, 카드는 D의 PostCard.
 */
import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Loading } from '../../../shared/components/Loading';
import { Modal } from '../../../shared/components/Modal';
import { useToast } from '../../../shared/hooks/useToast';
import { formatPeriod } from '../../../shared/utils/date';
import { useAuth } from '../../auth/hooks/useAuth';
import { getPublicPosts } from '../../community/api/communityApi';
import type { PostListItem } from '../../community/api/communityApi';
import PostCard from '../../community/components/PostCard';
import '../../community/pages/CommunityListPage.css'; // PostCard 모양 (D 화면과 같은 카드)
import { checkTripCreatable, getMain } from '../api/tripApi';
import type { TripRole, UpcomingTrip } from '../api/tripApi';
import { MOCK_MEMBER_PREVIEW } from '../mockData';
import './MainPage.css';

// 안내 문구 (기능정의서 TRP-02-03·TRP-01-01 그대로)
const MSG_NO_UPCOMING = '다가오는 여행이 없어요. 새 여행을 만들어 보세요.';
const MSG_LOAD_FAILED = '목록을 불러오지 못했어요.';
const MSG_LIMIT =
  '참여 중인 여행을 포함해 여행은 최대 3개까지 가질 수 있어요. 기존 여행을 삭제하거나 나가면 더 만들 수 있어요.';
const POPULAR_COUNT = 3; // 커뮤니티 인기 여행 위 3개

const ROLE_LABELS: Record<TripRole, string> = { OWNER: '소유자', EDITOR: '편집', VIEWER: '조회' };

// 비회원 "이런 걸 할 수 있어요" (Figma MAIN-01 그대로)
const FEATURES = [
  { title: '함께 일정 짜기', body: '초대 링크로 참여자를 모으고 같은 일정을 함께 고쳐요.' },
  { title: 'AI 일정 추천', body: '후보 장소와 조건으로 하루 동선을 짜 줘요.' },
  { title: '경비·환율', body: '공동 경비와 개인 경비를 나눠 적고 원화로 합산해요.' },
  { title: '체크리스트', body: '함께 준비할 것과 내 준비물을 따로 챙겨요.' },
];

export function MainPage() {
  const auth = useAuth();
  if (auth.status === 'loading') return <Loading count={3} />;
  // 로그인 회원이면 회원 메인. MOCK_MEMBER_PREVIEW는 가짜 데이터로 회원 메인을 미리 볼 때만 (mockData.ts)
  if (auth.member || MOCK_MEMBER_PREVIEW) {
    return <MemberMain nickname={auth.member?.nickname ?? '여행자'} loadPopular={auth.member !== null} />;
  }
  return <GuestMain />;
}

// ===== 회원 메인 (MAIN-02) =====

interface MemberMainProps {
  nickname: string;
  loadPopular: boolean; // 실제 로그인일 때만 D 서버를 부른다
}

type MainState = { status: 'loading' } | { status: 'error' } | { status: 'done'; upcoming: UpcomingTrip | null };

function MemberMain({ nickname, loadPopular }: MemberMainProps) {
  const navigate = useNavigate();
  const toast = useToast();
  const [state, setState] = useState<MainState>({ status: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);
  const [checking, setChecking] = useState(false); // [새 여행 만들기] 개수 확인 중
  const [limitOpen, setLimitOpen] = useState(false);

  useEffect(() => {
    let ignore = false;
    getMain()
      .then((res) => {
        if (!ignore) setState({ status: 'done', upcoming: res.upcomingTrip });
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

  const createButton = (
    <Button variant="secondary" onClick={startCreate} loading={checking} loadingText="확인 중...">
      새 여행 만들기
    </Button>
  );

  const upcoming = state.status === 'done' ? state.upcoming : null;

  return (
    <section className="main-page">
      <div className="main-page__head">
        {/* 인사 문구 (예: "지은님, 다음 여행이 8일 남았어요"). 진행 중·없음일 때 문구는 기능정의서에 없어서 비움 */}
        <h1 className="main-page__greeting">
          {upcoming && upcoming.daysLeft !== null ? `${nickname}님, 다음 여행이 ${upcoming.daysLeft}일 남았어요` : ''}
        </h1>
        {createButton}
      </div>

      {/* 불러오는 중: 카드 자리에 빈 카드(스켈레톤), 스피너 없음 */}
      {state.status === 'loading' && <Loading count={1} />}

      {state.status === 'done' && upcoming && <UpcomingCard trip={upcoming} />}

      {state.status === 'done' && !upcoming && <EmptyState message={MSG_NO_UPCOMING} action={createButton} />}

      <Link to="/trips" className="main-page__all-trips">
        내 여행 전체 보기
      </Link>

      <PopularTrips enabled={loadPopular} />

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

// 다가오는 여행 카드: 제목 + "D-8"/"여행 중" / 도시 · 기간 · 인원 · 역할 / 일정·후보·체크리스트 / [여행 열기]
function UpcomingCard({ trip }: { trip: UpcomingTrip }) {
  // 아직 모르는 개수(null)는 빼고 표시 (일정·후보·체크리스트 기능이 생기면 채워짐)
  const counts = [
    trip.visitCount !== null ? `일정 ${trip.visitCount}곳` : null,
    trip.candidateCount !== null ? `후보 ${trip.candidateCount}곳` : null,
    trip.checklistDone !== null && trip.checklistTotal !== null
      ? `체크리스트 ${trip.checklistDone}/${trip.checklistTotal} 완료`
      : null,
  ].filter(Boolean);

  return (
    <div className="upcoming-card">
      <div className="upcoming-card__main">
        <div className="upcoming-card__title-row">
          <span className="upcoming-card__title">{trip.title}</span>
          <span className="upcoming-card__badge">{trip.traveling ? '여행 중' : `D-${trip.daysLeft}`}</span>
        </div>
        <span className="upcoming-card__sub">
          {trip.cityName} · {formatPeriod(trip.startDate, trip.endDate)} · {trip.peopleCount}명 · {ROLE_LABELS[trip.myRole]}
        </span>
        {counts.length > 0 && <span className="upcoming-card__counts">{counts.join(' · ')}</span>}
      </div>
      <Link to={`/trips/${trip.tripId}`} className="pm-btn pm-btn--primary upcoming-card__open">
        여행 열기
      </Link>
    </div>
  );
}

// ===== 비회원 메인 (MAIN-01) =====

function GuestMain() {
  return (
    <section className="main-page">
      <div className="guest-hero">
        <div className="guest-hero__text">
          <h1 className="guest-hero__title">친구·가족과 함께 짜는 여행 일정</h1>
          <p className="guest-hero__body">
            하나의 일정을 여럿이 함께 고치고, AI 추천으로 하루 동선을 정리하고, 경비와 준비물까지 한곳에서 챙겨요.
          </p>
          <div className="guest-hero__buttons">
            <Link to="/signup" className="pm-btn pm-btn--primary">
              회원가입하고 시작하기
            </Link>
            <Link to="/login" className="pm-btn pm-btn--secondary">
              로그인
            </Link>
          </div>
        </div>
        <div className="guest-hero__image" aria-hidden="true" />
      </div>

      <h2 className="main-page__section-title">이런 걸 할 수 있어요</h2>
      <ul className="guest-features">
        {FEATURES.map((feature) => (
          <li key={feature.title} className="guest-features__item">
            <strong>{feature.title}</strong>
            <p>{feature.body}</p>
          </li>
        ))}
      </ul>

      {/* TODO(A에 요청): 비회원이 부를 수 있게 GET /api/community/posts를 SecurityConfig에서 공개로 열면 enabled로 바꾼다.
          지금은 부르면 401 -> 로그인 화면으로 이동해 버려서 부르지 않는다 */}
      <PopularTrips enabled={false} />
    </section>
  );
}

// ===== 커뮤니티 인기 여행 3개 (회원·비회원 같음) =====

type PopularState = { status: 'loading' } | { status: 'error' } | { status: 'done'; posts: PostListItem[] };

function PopularTrips({ enabled }: { enabled: boolean }) {
  const [state, setState] = useState<PopularState>({ status: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    if (!enabled) return;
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
  }, [enabled, reloadKey]);

  return (
    <div className="popular">
      <div className="popular__head">
        <h2 className="main-page__section-title">커뮤니티 인기 여행</h2>
        <Link to="/community" className="popular__more">
          커뮤니티 더 보기
        </Link>
      </div>
      {enabled && state.status === 'loading' && <Loading count={1} />}
      {enabled && state.status === 'error' && (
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
      {enabled && state.status === 'done' && (
        <ul className="popular__grid">
          {state.posts.map((post) => (
            <li key={post.postId}>
              <PostCard post={post} />
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
