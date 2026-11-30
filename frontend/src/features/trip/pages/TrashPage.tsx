/*
 * B-11 휴지통 화면 (TRP-05-02 휴지통 목록, TRP-05-03 복원). 주소: /trips/trash
 * - 내가 소유자인 휴지통 여행을 삭제 시각 최신순으로. 카드 오른쪽 [복원] [삭제]
 * - [복원] -> 확인 창 -> 내 여행 목록으로 이동 + "복원 완료"
 * TODO(B): [휴지통 비우기]·카드 [삭제](TRP-05-05 영구 삭제)는 삭제 방식을 A와 정한 뒤 만든다. 지금은 비활성
 */
import { useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Loading } from '../../../shared/components/Loading';
import { useToast } from '../../../shared/hooks/useToast';
import { formatPeriod, formatRecordedAt, formatTime } from '../../../shared/utils/date';
import { getTrash, restoreTrip } from '../api/tripApi';
import type { TrashListResponse } from '../api/tripApi';
import './TrashPage.css';

// 안내 문구 (기능정의서 TRP-05-02·03 그대로)
const MSG_EMPTY = '휴지통이 비어 있어요.';
const MSG_LOAD_FAILED = '목록을 불러오지 못했어요.'; // TRP-02-01과 같은 목록 조회 실패 문구
const MSG_RESTORE_CONFIRM = '복원하면 공개였던 여행은 다시 공개돼요. 참여자는 모두 빠지니 새 초대 링크로 다시 초대해야 해요.';
const MSG_RESTORED = '복원 완료';

type TrashState = { status: 'loading' } | { status: 'error' } | { status: 'done'; items: TrashListResponse[] };

// 영구 삭제 예정 시각 "11.10 오후 07:00" (올해가 아니면 "2027.01.03 오후 07:00", Figma B-11)
function formatPurgeAt(dateTime: string, now: Date = new Date()): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})/.exec(dateTime);
  if (!match) return dateTime;
  const [, year, month, day, hour, minute] = match;
  const date = Number(year) === now.getFullYear() ? `${month}.${day}` : `${year}.${month}.${day}`;
  return `${date} ${formatTime(`${hour}:${minute}`)}`;
}

export function TrashPage() {
  const navigate = useNavigate();
  const toast = useToast();
  const [state, setState] = useState<TrashState>({ status: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);
  const [restoreTarget, setRestoreTarget] = useState<TrashListResponse | null>(null); // 복원 확인 창
  const [restoring, setRestoring] = useState(false);

  useEffect(() => {
    let ignore = false;
    getTrash()
      .then((items) => {
        if (!ignore) setState({ status: 'done', items });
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

  // [복원] 확인 -> 내 여행 목록으로 이동 + "복원 완료" (3초)
  const confirmRestore = async () => {
    if (!restoreTarget) return;
    setRestoring(true);
    try {
      await restoreTrip(restoreTarget.tripId);
      toast.show({ message: MSG_RESTORED });
      navigate('/trips');
    } catch (error) {
      setRestoring(false);
      setRestoreTarget(null);
      if (error instanceof ApiError && error.status === 401) return;
      // 보관 기간 지남·개수 초과는 서버 문구 그대로 (기능정의서 TRP-05-03)
      if (error instanceof ApiError && error.message) toast.show({ message: error.message, type: 'error' });
    }
  };

  const items = state.status === 'done' ? state.items : [];

  return (
    <section className="trash">
      <div className="trash__header">
        <Link to="/trips" className="trash__back">
          ← 내 여행
        </Link>
        <h1 className="trash__title">휴지통</h1>
        {/* TODO(B): 휴지통 비우기 (TRP-05-05). 비어 있을 때도 비활성 */}
        <Button variant="secondary" className="trash__empty-all" disabled>
          휴지통 비우기
        </Button>
      </div>

      {/* 불러오는 중: 빈 카드 3개(스켈레톤), 스피너 없음 */}
      {state.status === 'loading' && <Loading count={3} />}

      {state.status === 'done' && items.length === 0 && <EmptyState message={MSG_EMPTY} />}

      {items.length > 0 && (
        <ul className="trash__items">
          {items.map((trip) => (
            <li key={trip.tripId} className="trash-card">
              <div className="trash-card__main">
                <span className="trash-card__title">{trip.title}</span>
                <span className="trash-card__sub">
                  {trip.cityName} · {formatPeriod(trip.startDate, trip.endDate)}
                </span>
              </div>
              <div className="trash-card__side">
                <div className="trash-card__buttons">
                  <Button variant="secondary" onClick={() => setRestoreTarget(trip)}>
                    복원
                  </Button>
                  {/* TODO(B): 개별 영구 삭제 (TRP-05-05) */}
                  <Button variant="secondary" disabled>
                    삭제
                  </Button>
                </div>
                <span className="trash-card__time">
                  삭제 {formatRecordedAt(trip.deletedAt)} · 영구 삭제 예정 {formatPurgeAt(trip.purgeAt)}
                </span>
              </div>
            </li>
          ))}
        </ul>
      )}

      <ConfirmDialog
        open={restoreTarget !== null}
        message={MSG_RESTORE_CONFIRM}
        confirmLabel="복원"
        confirmLoading={restoring}
        confirmLoadingText="복원 중..."
        onConfirm={confirmRestore}
        onCancel={() => setRestoreTarget(null)}
      />
    </section>
  );
}
