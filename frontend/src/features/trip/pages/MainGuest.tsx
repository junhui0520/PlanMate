/*
 * 비회원 메인 (TRP-02-03, 디자인2 MAIN-01). 주소: / (로그인하지 않았을 때)
 * 사진 첫 화면 -> 이야기 01~05 (가운데 점선 여행 경로 + 번호 핀) -> 도착("이제, 함께 떠나요") -> 푸터로 색이 이어짐
 * 움직임은 디자인2 "움직임 설명 · 비회원 메인" 그대로 (12/07 하영: 디자인2 구조로 새로 만들기):
 * - 이야기 01~04는 화면 가운데에 붙어(sticky) 있는 동안 스크롤에 맞춰 한 단계씩 바뀐다 (토스 홈 참고, 12/07 하영)
 *   스크롤을 거꾸로 올리면 앞 단계로 되돌아간다. 05 커뮤니티 칸도 붙어 있는 동안 카드가 한 장씩 올라온다
 * - 움직임 줄이기 설정(prefers-reduced-motion)이면 움직임 없이 바로 마지막 모습 (CSS + prefersReducedMotion)
 * 이야기 01·03·04의 장소·금액·할 일은 소개용 예시 그림이다(서버 값 아님). 05의 카드는 실제 인기 여행 3개(D API).
 */
import { useCallback, useEffect, useRef, useState } from 'react';
import type { CSSProperties, ReactNode } from 'react';
import { Link } from 'react-router';
import { toImageSrc } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Loading } from '../../../shared/components/Loading';
import type { PostListItem } from '../../community/api/communityApi';
import { usePopularPosts } from './usePopularPosts';
import './MainGuest.css';

const MSG_LOAD_FAILED = '목록을 불러오지 못했어요.';

function prefersReducedMotion(): boolean {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false;
}

const STORY_HEIGHT = 660; // 이야기 한 칸 높이 (디자인2)
const GNB_HEIGHT = 64;

// 스크롤·창 크기가 바뀔 때마다 update를 부른다 (처음 한 번은 다음 프레임에)
function useScrollListener(update: () => void) {
  useEffect(() => {
    const frame = window.requestAnimationFrame(update);
    window.addEventListener('scroll', update, { passive: true });
    window.addEventListener('resize', update);
    return () => {
      window.cancelAnimationFrame(frame);
      window.removeEventListener('scroll', update);
      window.removeEventListener('resize', update);
    };
  }, [update]);
}

/*
 * 이야기 칸이 화면 가운데에 붙어 있는 동안 스크롤한 정도 0~1 (토스 홈처럼 붙어 있는 동안만 바뀐다)
 * ref는 붙는 칸을 감싼 긴 길(guest-track)에 단다. 거꾸로 올리면 다시 줄어든다. 움직임 줄이기면 늘 1
 */
function useStickyProgress<T extends HTMLElement>(stickyTopOf = storyStickyTop) {
  const ref = useRef<T>(null);
  const [progress, setProgress] = useState(0);
  const update = useCallback(() => {
    const node = ref.current;
    if (!node) return;
    if (prefersReducedMotion()) {
      setProgress(1);
      return;
    }
    const stickyTop = stickyTopOf(window.innerHeight);
    const rect = node.getBoundingClientRect();
    const range = rect.height - ((node.firstElementChild as HTMLElement | null)?.offsetHeight ?? 0); // 붙어 있는 거리
    const value = range > 0 ? Math.min(1, Math.max(0, (stickyTop - rect.top) / range)) : 1;
    setProgress(Math.round(value * 100) / 100);
  }, [stickyTopOf]);
  useScrollListener(update);
  return [ref, progress] as const;
}

// 이야기 칸이 붙는 위치: 상단 메뉴 아래 남은 화면의 가운데 (MainGuest.css .guest-track > .guest-story top과 같음)
function storyStickyTop(vh: number): number {
  return Math.max(GNB_HEIGHT, (vh + GNB_HEIGHT - STORY_HEIGHT) / 2);
}

// 커뮤니티 칸은 키가 커서 상단 메뉴 바로 아래에 붙는다 (MainGuest.css .guest-track--community와 같음)
function communityStickyTop(): number {
  return GNB_HEIGHT;
}

export function MainGuest() {
  return (
    <div className="guest">
      <GuestHero />
      <div className="guest-stories">
        <StoryTogether />
        <StoryAi />
        <StoryBudget />
        <StoryChecklist />
        <StoryCommunity />
      </div>
      <GuestArrival />
    </div>
  );
}

// ===== 첫 화면 (사진) =====

function GuestHero() {
  // 처음 그려진 다음 차례로 올라오게 한 박자 늦게 켠다
  const [shown, setShown] = useState(false);
  useEffect(() => {
    const frame = window.requestAnimationFrame(() => setShown(true));
    return () => window.cancelAnimationFrame(frame);
  }, []);

  return (
    <section className={`guest-hero${shown ? ' is-shown' : ''}`}>
      <div className="guest-hero__text">
        <p className="guest-hero__eyebrow">함께 짜는 여행 플래너</p>
        <h1 className="guest-hero__title">
          여행 일정,
          <br />
          이제 같이 짜요
        </h1>
        <p className="guest-hero__body">
          링크 하나로 친구·가족을 모으고
          <br />
          같은 일정을 동시에 고쳐요.
        </p>
        <div className="guest-hero__buttons">
          <Link to="/signup" className="pm-btn guest-btn guest-btn--white">
            회원가입하고 시작하기
          </Link>
          <Link to="/login" className="pm-btn guest-btn guest-btn--glass">
            로그인
          </Link>
        </div>
      </div>
      <div className="guest-hero__pieces" aria-hidden="true">
        <VisitPiece no={1} name="센소지" time="오전 10:00 · 90분" className="guest-hero__piece guest-hero__piece--1" />
        <VisitPiece no={2} name="카페 A" time="오전 11:55 · 45분" className="guest-hero__piece guest-hero__piece--2" />
        <span className="guest-pill guest-hero__piece guest-hero__piece--3">4명이 함께 짜는 중</span>
        <Cursor name="민수" tone="accent" className="guest-hero__cursor" />
      </div>
    </section>
  );
}

// 일정 카드 조각: 번호 동그라미 + 장소 이름 + 시간
function VisitPiece({ no, name, time, className }: { no: number; name: string; time: string; className?: string }) {
  return (
    <div className={`guest-visit${className ? ` ${className}` : ''}`}>
      <span className="guest-visit__no">{no}</span>
      <span className="guest-visit__text">
        <strong>{name}</strong>
        <span>{time}</span>
      </span>
    </div>
  );
}

// 함께 고치는 사람 커서: 화살표 + 이름표
interface CursorProps {
  name: string;
  tone: 'accent' | 'sub' | 'warning';
  className?: string;
  style?: CSSProperties;
}

function Cursor({ name, tone, className, style }: CursorProps) {
  return (
    <span className={`guest-cursor guest-cursor--${tone}${className ? ` ${className}` : ''}`} style={style}>
      <svg width="22" height="22" viewBox="0 0 22 22">
        <path d="M3 2l16 8-8 2-3 8z" />
      </svg>
      <span className="guest-cursor__name">{name}</span>
    </span>
  );
}

// ===== 이야기 01~05 공통 =====

// 가운데 점선 여행 경로 (첫 화면 아래부터 도착까지 한 줄). 칸마다 자기 몫만 잘라 그려서, 칸이 가운데에 붙어 있어도 핀과 같이 움직인다
const TRIP_PATH =
  'M48 0C48 41 0 41 0 82C0 412 96 412 96 742C96 1072 0 1072 0 1402C0 1732 96 1732 96 2062C96 2432 48 2432 48 2802C48 3240 48 3240 48 3679';

// stretch: 칸 높이에 맞춰 늘이거나 줄인다 (커뮤니티 칸, 이 구간은 곧은 선이라 모양이 그대로)
function TripPath({
  index,
  height = STORY_HEIGHT,
  stretch = false,
}: {
  index: number;
  height?: number;
  stretch?: boolean;
}) {
  const top = 20 + index * STORY_HEIGHT; // 경로는 첫 이야기 위 20px에서 시작
  return (
    <svg
      className={`guest-path${stretch ? ' guest-path--stretch' : ''}`}
      width="96"
      height={height}
      viewBox={`0 ${top} 96 ${height}`}
      preserveAspectRatio={stretch ? 'none' : undefined}
      aria-hidden="true"
    >
      <path d={TRIP_PATH} />
    </svg>
  );
}

interface StoryProps {
  no: string;
  label: string;
  title: ReactNode;
  body: ReactNode;
  side: 'left' | 'right'; // 글이 놓이는 쪽
  active: boolean; // 화면에 들어와 움직이는 중
  scene: ReactNode;
  index: number; // 0~3 (경로 자르기)
  trackRef: React.Ref<HTMLDivElement>;
}

// 긴 길(guest-track) 안에서 이야기 칸이 화면 가운데에 붙어 있다
function Story({ no, label, title, body, side, active, scene, index, trackRef }: StoryProps) {
  return (
    <div ref={trackRef} className="guest-track">
      <section className={`guest-story guest-story--text-${side}${active ? ' is-in' : ''}`}>
        <TripPath index={index} />
        <span className="guest-pin" aria-hidden="true">
          {no}
        </span>
        <div className="guest-story__text">
          <p className="guest-story__label">
            {no}
            {'  '}
            {label}
          </p>
          <h2 className="guest-story__title">{title}</h2>
          <p className="guest-story__body">{body}</p>
        </div>
        <div className="guest-story__scene" aria-hidden="true">
          {scene}
        </div>
      </section>
    </div>
  );
}

// ===== 이야기 01 · 함께 일정 짜기 (움직임 2안: 민수가 카페 A를 끌어 센소지와 순서를 바꿈, 12/07 하영) =====
// 단계 1: 원래 순서(센소지 1, 카페 A 2) / 2: 민수 커서가 카페 A로 / 3: 카페 A를 집어 위로, 센소지는 아래로
// 4: 자리를 바꿔 내려놓음(번호 1·2가 바뀜) + 바뀐 곳 파란 점

// 단계별 자리 (디자인2 2안 1/4~4/4, 장면 왼쪽 위 기준)
const TOGETHER_STEPS = [
  { cafe: { x: 130, y: 210 }, sensoji: { y: 120 }, minsu: { x: 470, y: 430 } },
  { cafe: { x: 130, y: 210 }, sensoji: { y: 120 }, minsu: { x: 300, y: 230 } },
  { cafe: { x: 130, y: 160 }, sensoji: { y: 210 }, minsu: { x: 300, y: 180 } },
  { cafe: { x: 110, y: 120 }, sensoji: { y: 210 }, minsu: { x: 300, y: 140 } },
];

function StoryTogether() {
  const [ref, progress] = useStickyProgress<HTMLDivElement>();
  const step = progress >= 0.7 ? 3 : progress >= 0.45 ? 2 : progress >= 0.2 ? 1 : 0;
  const pos = TOGETHER_STEPS[step];
  const swapped = step === 3;
  return (
    <Story
      trackRef={ref}
      index={0}
      active={progress > 0}
      no="01"
      label="함께 일정 짜기"
      side="left"
      title={
        <>
          링크 하나로 모두 모여
          <br />
          같은 일정을 고쳐요
        </>
      }
      body={
        <>
          초대 링크를 보내면 친구·가족이 바로 들어와요.
          <br />
          누가 무엇을 바꿨는지 파란 점으로 알려 줘요.
        </>
      }
      scene={
        <div className={`scene-together is-step-${step + 1}`}>
          <span className="scene-together__circle" />
          <div className="scene-together__card is-sensoji" style={{ left: 110, top: pos.sensoji.y }}>
            <VisitPiece no={swapped ? 2 : 1} name="센소지" time="오전 10:00 · 90분" />
          </div>
          <div className="scene-together__card is-third" style={{ left: 110, top: 300 }}>
            <VisitPiece no={3} name="스카이트리" time="오후 12:50 · 120분" />
          </div>
          <div className="scene-together__card is-cafe" style={{ left: pos.cafe.x, top: pos.cafe.y }}>
            <VisitPiece no={swapped ? 1 : 2} name="카페 A" time="오전 11:55 · 45분" />
          </div>
          <span className="scene-together__dot" />
          <Cursor
            name="민수"
            tone="accent"
            className="scene-together__cursor is-minsu"
            style={{ left: pos.minsu.x, top: pos.minsu.y }}
          />
          <Cursor name="서준" tone="sub" className="scene-together__cursor is-seojun" />
          <Cursor name="유나" tone="warning" className="scene-together__cursor is-yuna" />
        </div>
      }
    />
  );
}

// ===== 이야기 02 · AI 일정 추천 (움직임 1안 + 2안, 12/07 하영) =====
// 흩어진 후보가 시간순으로 줄 선 뒤 -> 옆에 지도가 나타나고 -> 선이 1 -> 2 -> 3 -> 4 순서로 그려지며 핀이 톡 -> 완료 알약

// x·y: 처음 흩어진 자리, order: 줄 선 순서(없으면 추천에서 빠져 흐려짐)
const AI_CANDIDATES = [
  { name: '센소지', x: 0, y: 40, order: 1 },
  { name: '스카이트리', x: 110, y: 0, order: 4 },
  { name: '츠키지 시장', x: 0, y: 150, order: 2 },
  { name: '긴자', x: 20, y: 250, order: 3 },
  { name: '우에노 공원', x: 0, y: 350, order: null },
];
const AI_PINS = [
  { x: 80, y: 90 },
  { x: 220, y: 210 },
  { x: 350, y: 110 },
  { x: 300, y: 290 },
];
// 핀 사이 선 3토막 (순서대로 그린다)
const AI_ROUTE = [
  'M80 90C150 90 150 200 220 210',
  'M220 210C290 220 300 120 350 110',
  'M350 110C380 105 360 280 300 290',
];

function StoryAi() {
  const [ref, progress] = useStickyProgress<HTMLDivElement>();
  // 0: 흩어짐, 1: 줄 서기, 2: 지도 나타남, 3: 선 그리기 + 완료 (스크롤 위치 기준)
  const phase = progress >= 0.5 ? 3 : progress >= 0.32 ? 2 : progress >= 0.12 ? 1 : 0;

  return (
    <Story
      trackRef={ref}
      index={1}
      active={progress > 0}
      no="02"
      label="AI 일정 추천"
      side="right"
      title={
        <>
          가고 싶은 곳만 고르면
          <br />
          동선은 AI가 짜 줘요
        </>
      }
      body={
        <>
          후보 장소와 여행 기간으로 날짜별 동선을 나눠 추천해요.
          <br />
          마음에 들면 그대로 일정에 넣어요.
        </>
      }
      scene={
        <div className={`scene-ai is-phase-${phase}`}>
          <div className="scene-ai__map">
            <svg viewBox="0 0 420 360">
              <path className="scene-ai__grid" d="M0 120H420M0 240H420M140 0V360M280 0V360" />
              {AI_ROUTE.map((d, index) => (
                <path
                  key={d}
                  className={`scene-ai__route${progress >= 0.56 + index * 0.12 ? ' is-drawn' : ''}`}
                  pathLength={1}
                  d={d}
                />
              ))}
            </svg>
            {AI_PINS.map((pin, index) => (
              <span
                key={index}
                className={`scene-ai__pin${progress >= 0.52 + index * 0.12 ? ' is-on' : ''}`}
                style={{ left: pin.x - 16, top: pin.y - 16 }}
              >
                {index + 1}
              </span>
            ))}
          </div>
          {AI_CANDIDATES.map((c, index) => {
            const lined = c.order !== null ? { x: 0, y: 40 + (c.order - 1) * 70 } : { x: c.x, y: c.y };
            return (
              <span
                key={c.name}
                className={`guest-pill scene-ai__candidate${c.order === null ? ' is-left-out' : ''}`}
                style={
                  {
                    left: c.x,
                    top: c.y,
                    '--i': index,
                    '--dx': `${lined.x - c.x}px`,
                    '--dy': `${lined.y - c.y}px`,
                  } as CSSProperties
                }
              >
                {c.order !== null && <span className="scene-ai__order">{c.order}</span>}
                {c.name}
              </span>
            );
          })}
          <span className={`guest-pill scene-ai__done${progress >= 0.92 ? ' is-on' : ''}`}>
            AI 추천 완료 · 이동 1시간 40분
          </span>
        </div>
      }
    />
  );
}

// ===== 이야기 03 · 경비·환율 (영수증 3장이 통통 튀어 오르고 -> 원화 합계 판) =====

const RECEIPTS = [
  { tag: '숙소', name: '호텔 3박', amount: '¥48,000', x: 20, y: 40 },
  { tag: '교통', name: '스카이라이너', amount: '$34.20', x: 230, y: 0 },
  { tag: '입장권', name: '스카이트리', amount: '₩28,000', x: 360, y: 120 },
];

function StoryBudget() {
  const [ref, progress] = useStickyProgress<HTMLDivElement>();
  // 스크롤에 맞춰 영수증이 한 장씩, 마지막에 합계 판 (거꾸로 올리면 다시 내려감)
  const shown = RECEIPTS.filter((_, index) => progress >= 0.1 + index * 0.2).length;
  return (
    <Story
      trackRef={ref}
      index={2}
      active={progress > 0}
      no="03"
      label="경비·환율"
      side="left"
      title={
        <>
          통화가 달라도
          <br />
          합계는 한 번에
        </>
      }
      body={
        <>
          엔·달러·원을 섞어 적어도
          <br />
          통화별 합계와 원화 합계를 함께 보여 줘요.
        </>
      }
      scene={
        <div className="scene-budget">
          {RECEIPTS.map((r, index) => (
            <div
              key={r.name}
              className={`scene-budget__receipt${index < shown ? ' is-up' : ''}`}
              style={{ left: r.x, top: r.y, '--i': index } as CSSProperties}
            >
              <span className="scene-budget__tag">{r.tag}</span>
              <span className="scene-budget__name">{r.name}</span>
              <strong className="scene-budget__amount">{r.amount}</strong>
            </div>
          ))}
          <div className={`scene-budget__total${progress >= 0.72 ? ' is-up' : ''}`}>
            <span className="scene-budget__by-currency">통화별 합계{'  '}¥48,000 · $34.20 · ₩28,000</span>
            <strong className="scene-budget__krw">원화로 약 ₩523,000</strong>
          </div>
        </div>
      }
    />
  );
}

// ===== 이야기 04 · 체크리스트 (스크롤에 맞춰 할 일 알약이 하나씩 올라옴 -> 진행 숫자가 올라감) =====

const TODOS = [
  { name: '여권 챙기기', who: '함께', done: true, x: 40, y: 40 },
  { name: '포켓 와이파이 예약', who: '함께', done: true, x: 160, y: 120 },
  { name: '트래블카드 충전', who: '나만', done: false, x: 30, y: 210 },
  { name: '상비약', who: '나만', done: false, x: 250, y: 290 },
  { name: '우산', who: '함께', done: false, x: 90, y: 380 },
];
const TODO_DONE = TODOS.filter((t) => t.done).length;

function StoryChecklist() {
  const [ref, progress] = useStickyProgress<HTMLDivElement>();
  // 스크롤에 맞춰 할 일 알약이 위에서부터 하나씩 (거꾸로 올리면 하나씩 다시 내려감)
  const risen = TODOS.filter((_, index) => progress >= 0.05 + index * 0.16).length;
  const allUp = risen === TODOS.length;
  const [count, setCount] = useState(0); // 진행 알약의 완료 숫자

  useEffect(() => {
    // 다 올라오면 0 -> 1 -> 2 로 숫자가 올라가고, 하나라도 내려가면 0으로 (움직임 줄이기면 바로)
    const reduce = prefersReducedMotion();
    const timers = allUp
      ? Array.from({ length: TODO_DONE }, (_, index) =>
          window.setTimeout(() => setCount(index + 1), reduce ? 0 : 300 + index * 250),
        )
      : [window.setTimeout(() => setCount(0), 0)];
    return () => timers.forEach((timer) => window.clearTimeout(timer));
  }, [allUp]);

  return (
    <Story
      trackRef={ref}
      index={3}
      active={progress > 0}
      no="04"
      label="체크리스트"
      side="right"
      title={
        <>
          같이 챙길 것과
          <br />내 준비물은 따로
        </>
      }
      body={
        <>
          여권·와이파이처럼 함께 준비할 것은 같이,
          <br />내 준비물은 나만 보게 챙겨요.
        </>
      }
      scene={
        <div className="scene-check">
          {TODOS.map((todo, index) => (
            <div
              key={todo.name}
              className={`scene-check__todo${index < risen ? ' is-up' : ''}${todo.done ? ' is-done' : ''}`}
              style={{ left: todo.x, top: todo.y }}
            >
              <span className="scene-check__box">{todo.done && '✓'}</span>
              <span className="scene-check__name">{todo.name}</span>
              <span className={`scene-check__who${todo.who === '함께' ? ' is-together' : ''}`}>{todo.who}</span>
            </div>
          ))}
          <span className="guest-pill scene-check__progress">
            {count}/{TODOS.length} 완료
          </span>
        </div>
      }
    />
  );
}

// ===== 이야기 05 · 커뮤니티 (실제 인기 여행 3장이 왼쪽부터 하나씩 올라옴) =====

function StoryCommunity() {
  const [ref, progress] = useStickyProgress<HTMLDivElement>(communityStickyTop);
  const { state, retry } = usePopularPosts();

  return (
    // 커뮤니티 칸도 붙어 있는 동안 스크롤에 맞춰 카드가 왼쪽부터 한 장씩 (거꾸로 올리면 한 장씩 다시 내려감)
    <div ref={ref} className="guest-track guest-track--community">
      <section className="guest-story guest-story--center">
        <TripPath index={4} height={1019} stretch />
        <span className="guest-pin" aria-hidden="true">
          05
        </span>
        <div className="guest-story__text">
          <p className="guest-story__label">05{'  '}커뮤니티</p>
          <h2 className="guest-story__title">
            다른 사람의 여행에서
            <br />
            시작해도 좋아요
          </h2>
          <p className="guest-story__body">마음에 드는 공개 여행은 내 여행으로 복제해 바로 고칠 수 있어요.</p>
        </div>
        <div className="scene-community">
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
          {state.status === 'done' && state.posts.length > 0 && (
            <ul className="scene-community__cards">
              {state.posts.map((post, index) => (
                // 스크롤에 맞춰 왼쪽부터 한 장씩 (거꾸로 올리면 다시 내려감)
                <li
                  key={post.postId}
                  className={`scene-community__slot is-slot-${index + 1}${progress >= 0.1 + index * 0.28 ? ' is-up' : ''}`}
                >
                  <CommunityCard post={post} />
                </li>
              ))}
            </ul>
          )}
        </div>
        <Link to="/community" className="pm-btn guest-btn guest-btn--tonal">
          커뮤니티 둘러보기
        </Link>
      </section>
      {/* 붙어 있는 동안 스크롤할 거리 */}
      <div className="guest-track__spacer" />
    </div>
  );
}

// 공개 여행 카드 (디자인2: 흰 카드 + 위 사진 + 제목 / "도쿄 · 4일" / "작성자 · 좋아요 12")
function CommunityCard({ post }: { post: PostListItem }) {
  const sub = [post.cityName, post.days !== null ? `${post.days}일` : null].filter(Boolean).join(' · ');
  const meta = [post.authorNickname, `좋아요 ${post.likeCount}`].filter(Boolean).join(' · ');
  const imageSrc = toImageSrc(post.imageUrl);
  return (
    <Link to={`/community/${post.postId}`} className="guest-card">
      {imageSrc ? (
        <img className="guest-card__photo" src={imageSrc} alt="" />
      ) : (
        <span className="guest-card__photo" aria-hidden="true" />
      )}
      <span className="guest-card__title">{post.title}</span>
      {sub && <span className="guest-card__sub">{sub}</span>}
      <span className="guest-card__meta">{meta}</span>
    </Link>
  );
}

// ===== 도착: 경로 끝 비행기 핀 + "이제, 함께 떠나요" (아래 푸터와 색이 이어짐) =====

function GuestArrival() {
  return (
    <section className="guest-arrival">
      <svg className="guest-arrival__path" viewBox="0 0 4 120" aria-hidden="true">
        <path d="M2 0V120" />
      </svg>
      <span className="guest-arrival__pin" aria-hidden="true">
        ✈
      </span>
      <h2 className="guest-arrival__title">이제, 함께 떠나요</h2>
      <p className="guest-arrival__body">여행을 만들고 초대 링크를 보내면 바로 시작돼요.</p>
      <Link to="/signup" className="pm-btn guest-btn guest-btn--white">
        회원가입하고 시작하기
      </Link>
    </section>
  );
}
