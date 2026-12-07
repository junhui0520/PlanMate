/*
 * A-09 회원 탈퇴 - 소유 여행 정리 (/mypage/withdrawal, ACC-06-01) → A-25 최종 확인 창 (ACC-06-03).
 * - 내가 소유한 여행(활성·휴지통) 카드: 여행명·[활성]/[휴지통]·"여행 참여자 n명"(없으면 "여행 참여자 없음")·오른쪽 배지
 *   - 처리 전: [소유권 이전](활성만, 여행 화면으로 가서 참여자 관리 창에서 요청) [삭제](확인 창 뒤 고르기만)
 *   - 이전 대기 중: "소유권 이전 수락을 기다리고 있어요" + [요청 취소](COL-05-03 요청자 취소와 같은 동작, 확인 창 없음)
 *   - 삭제 예정: [선택 취소] (실제 삭제는 [탈퇴] 때, 12/6 결정)
 * - 모든 소유 여행이 처리되면 [다음] → 최종 확인 창. 이전 대기는 처리로 보지 않는다.
 * - 탈퇴가 끝나면 로그인 상태를 비우고 "탈퇴가 완료됐어요." 안내(3초) 후 메인 화면(비회원).
 *   소셜 회원이고 연결 해제가 끝나지 않았으면 같은 안내에 "서비스 이용은 종료됐으며 {제공자} 연결 해제 상태를 확인하고 있어요."(ACC-06-04)
 * - 네이버·구글 회원(ACC-06-04): [탈퇴] → 서버가 준 제공자 로그인 주소로 이동 → 같은 계정이면 콜백 화면(OAuthCallbackPage)이 완료 안내 후 메인으로,
 *   취소·다른 계정·시간 지남이면 이 화면으로 돌아와 서버 문구를 보여 준다.
 */
import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { Loading } from '../../../shared/components/Loading';
import { useToast } from '../../../shared/hooks/useToast';
import { clearAuth } from '../../auth/hooks/useAuth';
import { cancelOwnershipTransfer } from '../../participant/api/participantApi';
import { getWithdrawalImpact, markWithdrawCheck, withdraw, withdrawalDoneMessage } from '../api/memberApi';
import type { WithdrawalImpact, WithdrawalTrip } from '../api/memberApi';
import { WithdrawalConfirmModal } from '../components/WithdrawalConfirmModal';
import './WithdrawalPage.css';

// 안내 문구 (기능정의서 ACC-06-01·03, 삭제 확인 창·삭제 예정은 12/6 사용자 확정)
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';
const MSG_WAITING = '소유권 이전 수락을 기다리고 있어요';
const msgDeleteConfirm = (trip: WithdrawalTrip) =>
  `'${trip.title}' 여행을 삭제할까요? 탈퇴할 때 함께 삭제되고, 공동 일정도 같이 삭제돼요.` +
  (trip.participantCount > 0 ? ` 여행 참여자 ${trip.participantCount}명도 이 여행을 볼 수 없게 돼요.` : '');
// 실패하면 소유 여행 목록을 다시 읽어야 하는 코드
const RELOAD_CODES = ['WITHDRAWAL_TRIPS_UNRESOLVED', 'WITHDRAWAL_TRANSFER_PENDING', 'TRANSFER_ALREADY_RESOLVED'];

type LoadState = { kind: 'loading' } | { kind: 'ready'; impact: WithdrawalImpact } | { kind: 'failed'; message: string };

function errorMessage(error: unknown): string {
  return error instanceof ApiError && error.status !== 0 && error.message ? error.message : MSG_REQUEST_FAILED;
}

export function WithdrawalPage() {
  const navigate = useNavigate();
  const toast = useToast();
  const [state, setState] = useState<LoadState>({ kind: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);
  const [chosen, setChosen] = useState<Set<number>>(new Set()); // [삭제]를 고른 여행
  const [deleteTarget, setDeleteTarget] = useState<WithdrawalTrip | null>(null); // 삭제 확인 창
  const [cancellingId, setCancellingId] = useState<number | null>(null); // [요청 취소] 중인 요청
  const [confirmOpen, setConfirmOpen] = useState(false); // 최종 확인 창
  const [submitting, setSubmitting] = useState(false);
  const [confirmError, setConfirmError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    getWithdrawalImpact().then(
      (impact) => {
        if (active) setState({ kind: 'ready', impact });
      },
      (error: unknown) => {
        if (!active || (error instanceof ApiError && error.status === 401)) return; // 로그인 화면 이동은 useAuth
        setState({ kind: 'failed', message: errorMessage(error) });
      },
    );
    return () => {
      active = false;
    };
  }, [reloadKey]);

  const reload = () => setReloadKey((key) => key + 1);

  const choose = (tripId: number, on: boolean) =>
    setChosen((prev) => {
      const next = new Set(prev);
      if (on) next.add(tripId);
      else next.delete(tripId);
      return next;
    });

  // ACC-06-01 [요청 취소]: 확인 창 없이 바로. 수락·만료와 겹치면 "이미 처리된 이전 요청이에요. 최신 상태를 확인해 주세요."
  const cancelTransfer = async (requestId: number) => {
    if (cancellingId !== null) return;
    setCancellingId(requestId);
    try {
      await cancelOwnershipTransfer(requestId);
    } catch (error) {
      if (!(error instanceof ApiError && error.status === 401)) toast.show({ message: errorMessage(error), type: 'error' });
    } finally {
      setCancellingId(null);
      reload();
    }
  };

  // ACC-06-03 최종 확인 창 [탈퇴]
  const submit = async (confirmText: string, tripIds: number[]) => {
    setSubmitting(true);
    setConfirmError(null);
    try {
      const result = await withdraw(confirmText, tripIds);
      if (result.result === 'PROVIDER_CHECK_REQUIRED' && result.authorizationUrl) {
        // ACC-06-04 네이버·구글 회원: 아직 탈퇴 전. 제공자 로그인으로 본인 계정을 확인하면 콜백 화면이 탈퇴를 마친다
        markWithdrawCheck(result.provider);
        window.location.assign(result.authorizationUrl);
        return; // 페이지를 떠나므로 submitting은 그대로 둔다
      }
      clearAuth(); // 서버가 모든 로그인을 이미 끝냈다
      toast.show({ message: withdrawalDoneMessage(result.provider, result.unlinkStatus) });
      navigate('/', { replace: true });
    } catch (error) {
      setSubmitting(false);
      if (error instanceof ApiError && error.status === 401) return;
      const fieldError = error instanceof ApiError ? error.fieldErrors.find((f) => f.field === 'confirmText') : undefined;
      if (fieldError) {
        setConfirmError(fieldError.message);
        return;
      }
      toast.show({ message: errorMessage(error), type: 'error' });
      if (error instanceof ApiError && error.code && RELOAD_CODES.includes(error.code)) {
        setConfirmOpen(false); // 소유 여행 상태가 바뀜 → 목록을 다시 확인
        reload();
      }
      // 그 밖(진행 중·정리 실패·네트워크)은 창을 둔 채 다시 누를 수 있다
    }
  };

  if (state.kind === 'loading') {
    return (
      <div className="withdraw" aria-busy="true">
        <h1 className="withdraw__title">회원 탈퇴</h1>
        <Loading variant="line" count={3} />
      </div>
    );
  }
  if (state.kind === 'failed') {
    return (
      <div className="withdraw">
        <h1 className="withdraw__title">회원 탈퇴</h1>
        <p className="withdraw__failed">{state.message}</p>
        <Button variant="secondary" onClick={() => { setState({ kind: 'loading' }); reload(); }}>
          다시 시도
        </Button>
      </div>
    );
  }

  const { trips } = state.impact;
  const tripIds = new Set(trips.map((trip) => trip.tripId));
  const chosenNow = [...chosen].filter((id) => tripIds.has(id)); // 없어진 여행(이전 완료 등)은 뺀다
  // 모든 소유 여행이 [삭제] 선택됨 (이전 대기는 처리로 보지 않음, 이전이 끝난 여행은 목록에서 빠짐)
  const allResolved = trips.every((trip) => !trip.pendingTransfer && chosen.has(trip.tripId));

  return (
    <div className="withdraw">
      <h1 className="withdraw__title">회원 탈퇴</h1>
      <h2 className="withdraw__subtitle">내가 소유한 여행</h2>
      <ul className="withdraw__list">
        {trips.map((trip) => (
          <TripCard
            key={trip.tripId}
            trip={trip}
            chosen={chosen.has(trip.tripId)}
            cancelling={cancellingId === trip.pendingTransfer?.requestId}
            onTransfer={() => navigate(`/trips/${trip.tripId}`)}
            onDelete={() => setDeleteTarget(trip)}
            onUnchoose={() => choose(trip.tripId, false)}
            onCancelTransfer={(requestId) => void cancelTransfer(requestId)}
          />
        ))}
      </ul>
      <div className="withdraw__footer">
        <Button disabled={!allResolved} onClick={() => setConfirmOpen(true)}>
          다음
        </Button>
      </div>

      <ConfirmDialog
        open={deleteTarget !== null}
        message={deleteTarget ? msgDeleteConfirm(deleteTarget) : ''}
        confirmLabel="삭제"
        onConfirm={() => {
          if (deleteTarget) choose(deleteTarget.tripId, true);
          setDeleteTarget(null);
        }}
        onCancel={() => setDeleteTarget(null)}
      />
      <WithdrawalConfirmModal
        open={confirmOpen}
        submitting={submitting}
        serverError={confirmError}
        onConfirm={(text) => void submit(text, chosenNow)}
        onCancel={() => {
          setConfirmOpen(false);
          setConfirmError(null);
        }}
      />
    </div>
  );
}

// 소유 여행 카드 한 장 (Figma A-09)
function TripCard({
  trip,
  chosen,
  cancelling,
  onTransfer,
  onDelete,
  onUnchoose,
  onCancelTransfer,
}: {
  trip: WithdrawalTrip;
  chosen: boolean;
  cancelling: boolean;
  onTransfer: () => void;
  onDelete: () => void;
  onUnchoose: () => void;
  onCancelTransfer: (requestId: number) => void;
}) {
  const pending = trip.pendingTransfer;
  const badge = pending ? '이전 대기 중' : chosen ? '삭제 예정' : '처리 전';
  return (
    // 디자인2 A-09: 흰 카드. 왼쪽 글(제목 + 상태 알약들 / 참여자 수 / 이전 대기 안내) ........ 오른쪽 버튼
    <li className="withdraw-card">
      <div className="withdraw-card__text">
        <div className="withdraw-card__head">
          <span className="withdraw-card__title">{trip.title}</span>
          <span className={trip.status === 'ACTIVE' ? 'withdraw-card__chip withdraw-card__chip--active' : 'withdraw-card__chip'}>
            {trip.status === 'ACTIVE' ? '활성' : '휴지통'}
          </span>
          <span className={pending || chosen ? 'withdraw-card__chip' : 'withdraw-card__chip withdraw-card__chip--todo'}>
            {badge}
          </span>
        </div>
        <span className="withdraw-card__count">
          {trip.participantCount > 0 ? `여행 참여자 ${trip.participantCount}명` : '여행 참여자 없음'}
        </span>
        {pending && <span className="withdraw-card__waiting">{MSG_WAITING}</span>}
      </div>
      <div className="withdraw-card__actions">
        {pending ? (
          <Button variant="secondary" loading={cancelling} onClick={() => onCancelTransfer(pending.requestId)}>
            요청 취소
          </Button>
        ) : chosen ? (
          <Button variant="secondary" onClick={onUnchoose}>
            선택 취소
          </Button>
        ) : (
          <>
            {trip.status === 'ACTIVE' && (
              <Button variant="secondary" onClick={onTransfer}>
                소유권 이전
              </Button>
            )}
            <Button variant="secondary" className="withdraw-card__delete" onClick={onDelete}>
              삭제
            </Button>
          </>
        )}
      </div>
    </li>
  );
}
