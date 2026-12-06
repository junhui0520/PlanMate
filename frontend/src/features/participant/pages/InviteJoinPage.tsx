/*
 * A-11·A-12 초대 화면 (/invite/:token, COL-02-01 초대 접속·참여 확인, COL-02-02 참여 등록).
 * - 로그인 전(A-11): 여행 제목만 보여 주고 도시·소유자·역할은 "로그인 후 보여요". [로그인]을 누르면
 *   토큰을 주소 매개변수에 넣지 않고 sessionStorage에 30분 둔 뒤 /login으로 (A-P14, pendingInvite.ts).
 * - 로그인 후(A-12): 여행명·도시·소유자 닉네임·참여 역할(조회). [여행 참여하기]를 눌러야 참여한다(자동 참여 없음).
 * - 이미 참여 중이면 바로 그 여행 화면으로.
 * 토큰은 화면 주소에만 있고, 서버에는 요청 본문으로 보낸다. 토큰을 로그·콘솔에 남기지 않는다.
 */
import { useEffect, useRef, useState } from 'react';
import { Navigate, useNavigate, useParams } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Loading } from '../../../shared/components/Loading';
import { useToast } from '../../../shared/hooks/useToast';
import { useAuth } from '../../auth/hooks/useAuth';
import { joinInvite, previewInvite, ROLE_LABELS } from '../api/participantApi';
import type { InviteInfo } from '../api/participantApi';
import { saveInviteReturn } from '../pendingInvite';
import './InviteJoinPage.css';

// 안내 문구 (기능정의서 COL-02-01·02, contracts/participant.yaml)
const MSG_UNAVAILABLE = '초대 링크가 만료되었거나 사용할 수 없어요. 소유자에게 새 링크를 요청해 주세요.';
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';
const MSG_GUEST_HINT = '로그인하면 이 초대 화면으로 돌아와요. 일정과 참여자는 참여한 뒤에 볼 수 있어요.';
const MSG_MEMBER_HINT = '조회 참여자는 일정을 볼 수만 있어요. 편집 권한은 소유자가 바꿔 줄 수 있어요.';
const MSG_LOCKED = '로그인 후 보여요';

// 티켓 찢기 (디자인2 A-12): 절취선이 위에서부터 찢어짐(0.35초씩 3번) -> 두 조각이 양쪽으로 날아감(0.7초) -> 여행 화면
const TEAR_MS = 1050;
const FLY_MS = 700;
type TearPhase = 'idle' | 'tearing' | 'flying';

function prefersReducedMotion(): boolean {
  return window.matchMedia?.('(prefers-reduced-motion: reduce)').matches === true;
}

// 초대 정보 읽기 결과. key는 어느 로그인 상태로 읽었는지(로그인 전 'guest', 후 회원 ID)
type PreviewState =
  | { kind: 'loading' }
  | { kind: 'ready'; key: string; info: InviteInfo }
  | { kind: 'failed'; key: string; message: string };

// 실패 안내: 서버 문구(INVITE_UNAVAILABLE 등) 그대로, 네트워크·문구 없음은 공통 실패 문구
function errorMessage(error: unknown, fallback: string): string {
  return error instanceof ApiError && error.status !== 0 && error.message ? error.message : fallback;
}

export function InviteJoinPage() {
  const { token = '' } = useParams();
  const { status, member } = useAuth();
  const navigate = useNavigate();
  const toast = useToast();
  const [preview, setPreview] = useState<PreviewState>({ kind: 'loading' });
  const [joining, setJoining] = useState(false);
  // 참여 중 초대가 막히면(폐기·만료) 카드 대신 안내를 보여 준다
  const [joinBlocked, setJoinBlocked] = useState<string | null>(null);
  const [tear, setTear] = useState<TearPhase>('idle');
  const tearTimers = useRef<number[]>([]);

  // 화면을 떠나면 찢기 예약을 지운다
  useEffect(() => {
    const timers = tearTimers.current;
    return () => timers.forEach((timer) => window.clearTimeout(timer));
  }, []);

  const viewerKey = member ? String(member.memberId) : 'guest';

  // 로그인 상태가 정해진 뒤 초대 정보를 읽는다(로그인 전·후 보여 주는 칸이 다름)
  useEffect(() => {
    if (status !== 'ready') return;
    let active = true;
    previewInvite(token).then(
      (info) => {
        if (active) setPreview({ kind: 'ready', key: viewerKey, info });
      },
      (error: unknown) => {
        if (active) setPreview({ kind: 'failed', key: viewerKey, message: errorMessage(error, MSG_UNAVAILABLE) });
      },
    );
    return () => {
      active = false;
    };
  }, [status, token, viewerKey]);

  // [로그인]: 이 초대 화면으로 돌아오게 표시만 해 두고 로그인 화면으로 (토큰은 주소 매개변수에 넣지 않음)
  const goLogin = () => {
    saveInviteReturn(token);
    navigate('/login');
  };

  // COL-02-02 [여행 참여하기]: 성공하면 티켓 찢기 뒤 여행 화면으로 (안내 문구 없음).
  // 찢기는 참여 성공 뒤에만 나온다(실패하면 티켓은 그대로). 움직임 줄이기를 켠 사용자는 바로 이동
  const join = async () => {
    if (joining) return;
    setJoining(true);
    try {
      const result = await joinInvite(token);
      const goTrip = () => navigate(`/trips/${result.tripId}`, { replace: true });
      if (prefersReducedMotion()) {
        goTrip();
        return;
      }
      setTear('tearing');
      tearTimers.current.push(
        window.setTimeout(() => setTear('flying'), TEAR_MS),
        window.setTimeout(goTrip, TEAR_MS + FLY_MS),
      );
    } catch (error) {
      setJoining(false);
      if (error instanceof ApiError && error.status === 401) return; // 로그인 화면으로 보내는 건 useAuth가 한다
      const message = errorMessage(error, MSG_REQUEST_FAILED);
      if (error instanceof ApiError && error.code === 'INVITE_UNAVAILABLE') {
        setJoinBlocked(message);
        return;
      }
      // 여행 3개 상한·인원 가득 등은 서버 문구 그대로
      toast.show({ message, type: 'error' });
    }
  };

  // 로그인 상태가 바뀌어 다시 읽는 중이면(예: 다른 탭에서 로그인) 이전 결과를 쓰지 않는다
  const current = preview.kind !== 'loading' && preview.key === viewerKey ? preview : null;

  if (joinBlocked || current?.kind === 'failed') {
    return (
      <div className="invite-page">
        <EmptyState message={joinBlocked ?? (current?.kind === 'failed' ? current.message : MSG_UNAVAILABLE)} />
      </div>
    );
  }
  if (!current || current.kind !== 'ready') {
    return (
      <div className="invite-page" aria-busy="true">
        <div className="invite-page__loading">
          <Loading variant="line" />
        </div>
      </div>
    );
  }

  const { info } = current;
  // 이미 참여 중이면 여행 화면으로
  if (member && info.joined && info.tripId !== null) {
    return <Navigate to={`/trips/${info.tripId}`} replace />;
  }
  const loggedIn = member !== null;

  return (
    <div className="invite-page">
      <section
        className={tear === 'idle' ? 'invite-ticket' : `invite-ticket invite-ticket--${tear}`}
        aria-label="여행 초대"
      >
        {/* 찢긴 틈: 절취선 자리에 들쭉날쭉한 흰 종이 속살 (찢는 동안만) */}
        {tear !== 'idle' && <span className="invite-ticket__tear" aria-hidden="true" />}
        <div className="invite-ticket__main">
          <div className="invite-ticket__top">
            <span className="invite-ticket__logo-mark" aria-hidden="true" />
            <span className="invite-ticket__logo">PlanMate</span>
            <span className="invite-ticket__kind">TRIP INVITATION</span>
          </div>

          <div className="invite-ticket__heading">
            <p className="invite-ticket__eyebrow">여행 초대</p>
            <h1 className="invite-ticket__title">{info.tripTitle}</h1>
          </div>

          <hr className="invite-ticket__dash" />

          <dl className="invite-ticket__facts">
            <InviteFact label="도시" value={loggedIn ? info.cityName : null} />
            <InviteFact label="소유자" value={loggedIn ? info.ownerNickname : null} />
            <InviteFact label="참여 역할" value={loggedIn && info.role ? ROLE_LABELS[info.role] : null} />
          </dl>

          <p className="invite-ticket__hint">{loggedIn ? MSG_MEMBER_HINT : MSG_GUEST_HINT}</p>
        </div>

        <div className="invite-ticket__stub">
          <span className="invite-ticket__stub-label">INVITE</span>
          <span className="invite-ticket__icon" aria-hidden="true">
            <PaperPlaneIcon />
          </span>
          <Barcode />
          {loggedIn ? (
            <button
              type="button"
              className="invite-ticket__action"
              onClick={() => void join()}
              disabled={joining}
              aria-busy={joining || undefined}
            >
              여행 참여하기
            </button>
          ) : (
            <button type="button" className="invite-ticket__action" onClick={goLogin}>
              로그인
            </button>
          )}
        </div>
      </section>
    </div>
  );
}

// 도시·소유자·참여 역할 한 칸. 값이 없으면(로그인 전) 자물쇠 + "로그인 후 보여요"
function InviteFact({ label, value }: { label: string; value: string | null }) {
  return (
    <div className="invite-ticket__fact">
      <dt>{label}</dt>
      {value ? (
        <dd>{value}</dd>
      ) : (
        <dd className="invite-ticket__locked">
          <LockIcon />
          {MSG_LOCKED}
        </dd>
      )}
    </div>
  );
}

function LockIcon() {
  return (
    <svg width="14" height="14" viewBox="0 0 14 14" fill="none" aria-hidden="true">
      <rect x="2.5" y="6.2" width="9" height="6.3" rx="1.5" stroke="currentColor" strokeWidth="1.4" />
      <path d="M4.6 6.2V4.4a2.4 2.4 0 0 1 4.8 0v1.8" stroke="currentColor" strokeWidth="1.4" strokeLinecap="round" />
    </svg>
  );
}

// 종이비행기 (Figma 꼬리표 아이콘)
function PaperPlaneIcon() {
  return (
    <svg width="26" height="26" viewBox="0 0 26 26" fill="none">
      <path d="M23.83 2.17 11.92 14.08" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" />
      <path
        d="M23.83 2.17 16.25 23.83l-4.33-9.75-9.75-4.33 21.66-7.58Z"
        stroke="currentColor"
        strokeWidth="2"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

// 장식용 바코드 (뜻 없음): [x, 폭]
const BARCODE_BARS: ReadonlyArray<readonly [number, number]> = [
  [0, 3], [6, 1], [10, 2], [15, 4], [22, 1], [26, 3], [32, 1], [36, 2], [41, 1], [45, 4], [52, 2],
  [57, 1], [61, 3], [67, 1], [71, 2], [76, 4], [83, 1], [87, 2], [92, 3], [98, 1], [102, 2], [107, 4],
  [114, 1], [118, 3], [124, 2], [129, 1], [133, 3], [139, 1], [143, 2], [147, 3],
];

function Barcode() {
  return (
    <svg className="invite-ticket__barcode" width="150" height="34" viewBox="0 0 150 34" aria-hidden="true">
      {BARCODE_BARS.map(([x, width]) => (
        <rect key={x} x={x} y="0" width={width} height="34" fill="currentColor" />
      ))}
    </svg>
  );
}
