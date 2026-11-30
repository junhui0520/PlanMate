/*
 * B-11 휴지통 화면 (TRP-05-02 휴지통 목록, TRP-05-03 복원, TRP-05-05 휴지통 비우기·개별 영구 삭제). 주소: /trips/trash
 * - 내가 소유자인 휴지통 여행을 삭제 시각 최신순으로. 카드 오른쪽 [복원] [삭제]
 * - [복원] -> 확인 창 -> 내 여행 목록으로 이동 + "복원 완료"
 * - [휴지통 비우기] -> 확인 창 -> 전부 영구 삭제 + "휴지통 비우기 완료" (비어 있으면 버튼 비활성)
 * - 카드 [삭제] -> 확인 창 -> 그 여행만 영구 삭제, 목록에서 바로 사라짐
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
import { emptyTrash, getTrash, purgeTrip, restoreTrip } from '../api/tripApi';
import type { TrashListResponse } from '../api/tripApi';
import './TrashPage.css';

// 안내 문구 (기능정의서 TRP-05-02·03 그대로)
const MSG_EMPTY = '휴지통이 비어 있어요.';
const MSG_LOAD_FAILED = '목록을 불러오지 못했어요.'; // TRP-02-01과 같은 목록 조회 실패 문구
const MSG_RESTORE_CONFIRM = '복원하면 공개였던 여행은 다시 공개돼요. 참여자는 모두 빠지니 새 초대 링크로 다시 초대해야 해요.';
const MSG_RESTORED = '복원 완료';
const MSG_EMPTIED = '휴지통 비우기 완료';
// 확인 창 (TRP-05-05)
const emptyConfirmMessage = (count: number) =>
  `휴지통을 비울까요? 휴지통에 있는 여행 ${count}개가 바로 영구 삭제돼요. 되돌릴 수 없어요.`;
const purgeConfirmMessage = (title: string) => `'${title}' 여행을 영구 삭제할까요? 바로 영구 삭제돼요. 되돌릴 수 없어요.`;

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
  const [emptyOpen, setEmptyOpen] = useState(false); // 휴지통 비우기 확인 창
  const [emptying, setEmptying] = useState(false);
  const [purgeTarget, setPurgeTarget] = useState<TrashListResponse | null>(null); // 개별 영구 삭제 확인 창
  const [purging, setPurging] = useState(false);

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

  // 목록 다시 불러오기 (일부만 지워졌거나 그사이 이미 지워진 여행이 있을 때)
  const reload = () => {
    setState({ status: 'loading' });
    setReloadKey((k) => k + 1);
  };

  // [휴지통 비우기] 확인 -> 전부 영구 삭제 + "휴지통 비우기 완료" (3초)
  const confirmEmpty = async () => {
    setEmptying(true);
    try {
      await emptyTrash();
      setState({ status: 'done', items: [] }); // "휴지통이 비어 있어요."
      toast.show({ message: MSG_EMPTIED });
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) return;
      // "휴지통을 비우지 못했어요. 다시 시도해 주세요." (지워진 여행은 빠지게 목록을 다시 받는다)
      if (error instanceof ApiError && error.message) toast.show({ message: error.message, type: 'error' });
      reload();
    } finally {
      setEmptying(false);
      setEmptyOpen(false);
    }
  };

  // 카드 [삭제] 확인 -> 그 여행만 영구 삭제, 목록에서 바로 사라짐 (안내 메시지 없음)
  const confirmPurge = async () => {
    if (!purgeTarget) return;
    const tripId = purgeTarget.tripId;
    setPurging(true);
    try {
      await purgeTrip(tripId);
      setState((prev) =>
        prev.status === 'done' ? { status: 'done', items: prev.items.filter((t) => t.tripId !== tripId) } : prev,
      );
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) return;
      if (error instanceof ApiError && error.code === 'RESOURCE_NOT_ACCESSIBLE') {
        reload(); // 그사이 보관 기간이 끝나 이미 지워짐 -> 목록에서 빠진다
      } else if (error instanceof ApiError && error.message) {
        toast.show({ message: error.message, type: 'error' }); // "삭제하지 못했어요. 다시 시도해 주세요."
      }
    } finally {
      setPurging(false);
      setPurgeTarget(null);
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
        {/* TRP-05-05 휴지통 비우기. 비어 있거나 불러오는 중이면 비활성 */}
        <Button
          variant="secondary"
          className="trash__empty-all"
          disabled={items.length === 0}
          onClick={() => setEmptyOpen(true)}
        >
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
                  {/* TRP-05-05 개별 영구 삭제 */}
                  <Button variant="secondary" onClick={() => setPurgeTarget(trip)}>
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

      <ConfirmDialog
        open={emptyOpen}
        message={emptyConfirmMessage(items.length)}
        confirmLabel="비우기"
        confirmLoading={emptying}
        confirmLoadingText="비우는 중..."
        onConfirm={confirmEmpty}
        onCancel={() => setEmptyOpen(false)}
      />

      <ConfirmDialog
        open={purgeTarget !== null}
        message={purgeTarget ? purgeConfirmMessage(purgeTarget.title) : ''}
        confirmLabel="삭제"
        confirmLoading={purging}
        confirmLoadingText="삭제 중..."
        onConfirm={confirmPurge}
        onCancel={() => setPurgeTarget(null)}
      />
    </section>
  );
}
