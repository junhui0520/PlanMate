/*
 * 관리자 회원 상세에서 여행을 눌렀을 때의 일정 (ADM-01-01 "일정 내용 확인", 조회만·편집 불가).
 * D의 공개 일정 부품(PublicSchedule)을 그대로 쓴다. 메모·실제 날짜·필수 방문·고정 상태는 보이지 않는다.
 * 열 때만 서버를 부르고, 열람 기록은 남기지 않는다(서버).
 */
import { useEffect, useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Loading } from '../../../shared/components/Loading';
import PublicSchedule from '../../community/components/PublicSchedule';
import { getAdminTripSchedule } from '../api/adminApi';
import type { AdminTripSchedule as Schedule } from '../api/adminApi';

const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';

type State = { kind: 'loading' } | { kind: 'ready'; schedule: Schedule } | { kind: 'failed'; message: string };

export function AdminTripSchedule({ memberId, tripId }: { memberId: number; tripId: number }) {
  const [state, setState] = useState<State>({ kind: 'loading' });

  useEffect(() => {
    let active = true;
    getAdminTripSchedule(memberId, tripId).then(
      (schedule) => {
        if (active) setState({ kind: 'ready', schedule });
      },
      (error: unknown) => {
        if (!active || (error instanceof ApiError && error.status === 401)) return;
        const message = error instanceof ApiError && error.status !== 0 && error.message ? error.message : MSG_REQUEST_FAILED;
        setState({ kind: 'failed', message });
      },
    );
    return () => {
      active = false;
    };
  }, [memberId, tripId]);

  if (state.kind === 'loading') return <Loading variant="line" count={2} />;
  if (state.kind === 'failed') return <p className="admin-detail__muted">{state.message}</p>;
  return <PublicSchedule schedule={state.schedule.days} mapProvider={state.schedule.mapProvider} />;
}
