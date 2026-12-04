/*
 * 참여자 목록 (A-13·A-14 여행 설정 창 > 참여자 관리, COL-03-01). 참여자는 모두 볼 수 있다.
 * 순서는 서버가 정한다(소유자 → 편집 → 조회, 같은 역할 안에서는 참여 순).
 * 이름은 displayName(같은 닉네임이 있을 때만 "지은 (2)")을 보여 주고, 본인 줄에는 "나" 표시.
 * 역할 바꾸기·내보내기·소유권 이전은 2·3단계(COL-03-02, COL-04-02, COL-05)에서 붙인다.
 */
import { useEffect, useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Loading } from '../../../shared/components/Loading';
import { fetchParticipants, ROLE_LABELS } from '../api/participantApi';
import type { ParticipantList as ParticipantListData } from '../api/participantApi';
import './ParticipantList.css';

// 안내 문구 (기능정의서 COL-03-01, contracts/participant.yaml 화면 전용 문구)
const MSG_LOAD_FAILED = '참여자 목록을 불러오지 못했어요. 다시 시도해 주세요.';

type ListState = { kind: 'loading' } | { kind: 'ready'; data: ParticipantListData } | { kind: 'failed'; message: string };

// 동그라미 바탕색 (참여 순서대로 돌려 쓴다, Figma 참여자 카드 색)
const AVATAR_COLORS = [
  'var(--color-primary-light)',
  'var(--color-purple-light)',
  'var(--color-success-light)',
  'var(--color-warning-light)',
  'var(--color-danger-light)',
];

export interface ParticipantListProps {
  tripId: number;
}

export function ParticipantList({ tripId }: ParticipantListProps) {
  const [state, setState] = useState<ListState>({ kind: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    let active = true;
    fetchParticipants(tripId).then(
      (data) => {
        if (active) setState({ kind: 'ready', data });
      },
      (error: unknown) => {
        if (!active) return;
        if (error instanceof ApiError && error.status === 401) return; // 로그인 화면으로 보내는 건 useAuth가 한다
        // 권한 없음(참여가 끝남 등)은 서버 문구, 500·네트워크는 목록 실패 문구
        const message = error instanceof ApiError && error.status > 0 && error.status < 500 && error.message ? error.message : MSG_LOAD_FAILED;
        setState({ kind: 'failed', message });
      },
    );
    return () => {
      active = false;
    };
  }, [tripId, reloadKey]);

  const retry = () => {
    setState({ kind: 'loading' });
    setReloadKey((key) => key + 1);
  };

  if (state.kind === 'loading') {
    return (
      <div className="participant-list" aria-busy="true">
        <Loading variant="line" count={3} />
      </div>
    );
  }
  if (state.kind === 'failed') {
    return (
      <div className="participant-list participant-list--failed">
        <p>{state.message}</p>
        <Button variant="secondary" onClick={retry}>
          다시 시도
        </Button>
      </div>
    );
  }

  const { data } = state;
  return (
    <div className="participant-list">
      <h3 className="participant-list__count">참여자 {data.count}명</h3>
      <ul className="participant-list__items">
        {data.participants.map((participant, index) => (
          <li key={participant.memberId} className="participant-list__item">
            <span
              className="participant-list__avatar"
              style={{ background: AVATAR_COLORS[index % AVATAR_COLORS.length] }}
              aria-hidden="true"
            >
              {participant.nickname.slice(0, 1)}
            </span>
            <span className="participant-list__name">{participant.displayName}</span>
            {participant.me && <span className="participant-list__me">나</span>}
            <span className={`participant-list__role participant-list__role--${participant.role.toLowerCase()}`}>
              {ROLE_LABELS[participant.role]}
            </span>
          </li>
        ))}
      </ul>
    </div>
  );
}
