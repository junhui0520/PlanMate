/*
 * A-19 관리자 회원 상세 (ADM-01-01·04, /admin/members/:memberId). 열 때마다 서버가 회원 정보 열람 기록을 남긴다.
 * - 머리: 닉네임 / "회원 ID 10023 · 이메일 가입 · ji***@gmail.com · 가입일 2026.03.02" (이메일 없으면 "-")
 * - 커뮤니티 이용 제한 카드: 제한 중/정상 + 지금 제한의 사유·기간(KST).
 *   정상이면 [이용 제한](A-20, ADM-01-02), 제한 중이면 [제한 해제](A-21, ADM-01-03). 성공하면 상세를 다시 읽는다.
 *   조치가 ADMIN_REAUTH_REQUIRED면 본인 재확인 창(ACC-07-03) → 성공하면 원래 조치를 1번만 다시 보낸다
 *   (다시 ADMIN_REAUTH_REQUIRED면 창을 또 띄우지 않고 서버 문구만).
 * - 조치 이력: 일시 · 조치 · 사유(이용 제한 줄은 관리자 메모를 회색으로) · 기간("11.09 오후 02:00 ~ 11.16 오후 02:00 (KST)", 해제 줄 "-") · 관리자("-")
 * - 여행 목록(비공개 포함): 여행 · 역할 · 상태(활성/휴지통 · 공개/비공개/관리자 비공개) · 기간. 누르면 아래에 일정(조회만)
 */
import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useLocation, useParams } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Loading } from '../../../shared/components/Loading';
import { formatDate, formatPeriod, formatRecordedAt, formatTime } from '../../../shared/utils/date';
import { ROLE_LABELS } from '../../participant/api/participantApi';
import {
  ADMIN_REAUTH_REQUIRED,
  getAdminMemberDetail,
  PROVIDER_LABELS,
  REASON_LABELS,
  SHARE_LABELS,
} from '../api/adminApi';
import type { ActionLog, AdminMemberDetail } from '../api/adminApi';
import { AdminTripSchedule } from '../components/AdminTripSchedule';
import { ReauthModal } from '../components/ReauthModal';
import { RestrictionModal } from '../components/RestrictionModal';
import { RestrictionRevokeModal } from '../components/RestrictionRevokeModal';
import './AdminMemberDetailPage.css';

// 안내 문구 (기능정의서 ADM-01-04)
const MSG_LOAD_FAILED = '조치 이력을 불러오지 못했어요.';
const MSG_TRIP_HINT = '여행을 누르면 일정 내용 확인(조회만, 편집 불가)';

type DetailState = { kind: 'loading' } | { kind: 'ready'; detail: AdminMemberDetail } | { kind: 'failed'; message: string };

// "2026-11-09T14:00:00" → 연도 포함 "2026.11.09 오후 02:00", 아니면 "11.09 오후 02:00" (서버 시각 = KST)
function dateTimeText(dateTime: string, withYear: boolean): string {
  const [date = '', time = ''] = dateTime.split('T');
  const day = formatDate(date).slice(0, 10); // "2026.11.09"
  return `${withYear ? day : day.slice(5)} ${formatTime(time.slice(0, 5))}`;
}

// 기간 범위 "11.09 오후 02:00 ~ 11.16 오후 02:00 (KST)" (ADM-01-04 '날짜·시각·시간대 표시', 12/6 결정)
function periodText(startsAt: string | null, endsAt: string | null, withYear = false): string {
  if (!startsAt) return '-';
  const end = endsAt ? ` ${dateTimeText(endsAt, false)}` : ''; // 종료 시각이 없으면 시작만
  return `${dateTimeText(startsAt, withYear)} ~${end} (KST)`;
}

export function AdminMemberDetailPage() {
  const { memberId } = useParams();
  const location = useLocation();
  const id = Number(memberId);
  const [state, setState] = useState<DetailState>({ kind: 'loading' });
  const [openTripId, setOpenTripId] = useState<number | null>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const [actionModal, setActionModal] = useState<'restrict' | 'revoke' | null>(null);
  const [reauthOpen, setReauthOpen] = useState(false);
  // 재확인 창이 끝나기를 기다리는 조치 (true = 재확인 성공, false = 취소)
  const reauthWaiterRef = useRef<((confirmed: boolean) => void) | null>(null);
  const backTo = `/admin/members${(location.state as { from?: string } | null)?.from ?? ''}`;

  /**
   * ACC-07-03 조치 실행: ADMIN_REAUTH_REQUIRED면 재확인 창 → 성공하면 1번만 다시 보낸다.
   * 다시 실패하면(또 ADMIN_REAUTH_REQUIRED 포함) 그 오류를 그대로 던져 부른 창이 서버 문구를 보여 준다.
   * 재확인 창에서 취소하면 false.
   */
  const runAction = useCallback(async (action: () => Promise<unknown>): Promise<boolean> => {
    try {
      await action();
      return true;
    } catch (error) {
      if (!(error instanceof ApiError && error.code === ADMIN_REAUTH_REQUIRED)) throw error;
    }
    const confirmed = await new Promise<boolean>((resolve) => {
      reauthWaiterRef.current = resolve;
      setReauthOpen(true);
    });
    if (!confirmed) return false;
    await action();
    return true;
  }, []);

  const finishReauth = (confirmed: boolean) => {
    setReauthOpen(false);
    reauthWaiterRef.current?.(confirmed);
    reauthWaiterRef.current = null;
  };

  // 조치 성공·상태 바뀜: 창을 닫고 지금 화면을 둔 채 상세를 다시 읽는다
  const afterAction = () => {
    setActionModal(null);
    setReloadKey((key) => key + 1);
  };

  useEffect(() => {
    let active = true;
    getAdminMemberDetail(id).then(
      (detail) => {
        if (active) setState({ kind: 'ready', detail });
      },
      (error: unknown) => {
        if (!active || (error instanceof ApiError && error.status === 401)) return;
        const message = error instanceof ApiError && error.status > 0 && error.status < 500 && error.message ? error.message : MSG_LOAD_FAILED;
        setState({ kind: 'failed', message });
      },
    );
    return () => {
      active = false;
    };
  }, [id, reloadKey]);

  const back = (
    <Link to={backTo} className="admin-detail__back">
      ← 회원 목록
    </Link>
  );

  if (state.kind === 'loading') {
    return (
      <div className="admin-detail">
        {back}
        <Loading variant="line" count={5} />
      </div>
    );
  }
  if (state.kind === 'failed') {
    return (
      <div className="admin-detail">
        {back}
        <EmptyState
          message={state.message}
          action={
            <Button variant="secondary" onClick={() => { setState({ kind: 'loading' }); setReloadKey((key) => key + 1); }}>
              다시 시도
            </Button>
          }
        />
      </div>
    );
  }

  const { detail } = state;
  const current = detail.restriction.current;
  return (
    <div className="admin-detail">
      {back}
      <h1 className="admin-detail__name">{detail.nickname}</h1>
      <p className="admin-detail__meta">
        회원 ID {detail.memberId} · {PROVIDER_LABELS[detail.provider]} 가입 · {detail.maskedEmail ?? '-'} · 가입일{' '}
        {formatDate(detail.joinedAt.slice(0, 10)).slice(0, 10)}
      </p>

      <section className="admin-detail__card">
        <div className="admin-detail__card-head">
          <span className="admin-detail__card-title">커뮤니티 이용 제한</span>
          <span className={detail.restriction.restricted ? 'admin-detail__status is-restricted' : 'admin-detail__status'}>
            {detail.restriction.restricted ? '제한 중' : '정상'}
          </span>
          <Button
            variant="secondary"
            className="admin-detail__card-action"
            onClick={() => setActionModal(current ? 'revoke' : 'restrict')}
          >
            {current ? '제한 해제' : '이용 제한'}
          </Button>
        </div>
        {current && (
          <p className="admin-detail__card-line">
            {REASON_LABELS[current.reasonCode]} · {periodText(current.startsAt, current.endsAt, true)}
          </p>
        )}
      </section>

      <h2 className="admin-detail__subtitle">조치 이력</h2>
      <table className="admin-detail__table">
        <thead>
          <tr>
            <th>일시</th>
            <th>조치</th>
            <th>사유</th>
            <th>기간</th>
            <th>관리자</th>
          </tr>
        </thead>
        <tbody>
          {detail.actions.map((log, index) => (
            <ActionRow key={`${log.action}-${log.at}-${index}`} log={log} />
          ))}
        </tbody>
      </table>

      <h2 className="admin-detail__subtitle">여행 목록 (비공개 포함)</h2>
      <table className="admin-detail__table admin-detail__trips">
        <thead>
          <tr>
            <th>여행</th>
            <th>역할</th>
            <th>상태</th>
            <th>기간</th>
          </tr>
        </thead>
        <tbody>
          {detail.trips.map((trip) => (
            <TripRows
              key={trip.tripId}
              memberId={detail.memberId}
              open={openTripId === trip.tripId}
              onToggle={() => setOpenTripId((prev) => (prev === trip.tripId ? null : trip.tripId))}
              trip={trip}
            />
          ))}
        </tbody>
      </table>
      <p className="admin-detail__muted">{MSG_TRIP_HINT}</p>

      {actionModal === 'restrict' && (
        <RestrictionModal
          memberId={detail.memberId}
          runAction={runAction}
          onClose={() => setActionModal(null)}
          onDone={afterAction}
        />
      )}
      {actionModal === 'revoke' && current && (
        <RestrictionRevokeModal
          memberId={detail.memberId}
          current={current}
          runAction={runAction}
          onClose={() => setActionModal(null)}
          onDone={afterAction}
        />
      )}
      {reauthOpen && <ReauthModal onSuccess={() => finishReauth(true)} onCancel={() => finishReauth(false)} />}
    </div>
  );
}

// 조치 이력 한 줄
function ActionRow({ log }: { log: ActionLog }) {
  const restrict = log.action === 'RESTRICT';
  return (
    <tr>
      <td>{formatRecordedAt(log.at)}</td>
      <td>{restrict ? '이용 제한' : '관리자 해제'}</td>
      <td>
        {restrict ? (log.reasonCode ? REASON_LABELS[log.reasonCode] : '-') : (log.revokeReason ?? '-')}
        {restrict && log.adminNote && <span className="admin-detail__note">{log.adminNote}</span>}
      </td>
      <td>{restrict ? periodText(log.startsAt, log.endsAt) : '-'}</td>
      <td>{log.adminNickname ?? '-'}</td>
    </tr>
  );
}

// 여행 한 줄 + 펼친 일정
function TripRows({
  memberId,
  trip,
  open,
  onToggle,
}: {
  memberId: number;
  trip: AdminMemberDetail['trips'][number];
  open: boolean;
  onToggle: () => void;
}) {
  return (
    <>
      <tr
        className={open ? 'is-open' : undefined}
        tabIndex={0}
        aria-expanded={open}
        onClick={onToggle}
        onKeyDown={(event) => {
          if (event.key === 'Enter') onToggle();
        }}
      >
        <td>{trip.title ?? '-'}</td>
        <td>{ROLE_LABELS[trip.role]}</td>
        <td>
          {trip.status === 'ACTIVE' ? '활성' : '휴지통'} · {SHARE_LABELS[trip.shareStatus]}
        </td>
        <td>{formatPeriod(trip.startDate, trip.endDate)}</td>
      </tr>
      {open && (
        <tr className="admin-detail__schedule-row">
          <td colSpan={4}>
            <AdminTripSchedule memberId={memberId} tripId={trip.tripId} />
          </td>
        </tr>
      )}
    </>
  );
}
