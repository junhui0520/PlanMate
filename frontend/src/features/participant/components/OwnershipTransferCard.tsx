/*
 * 소유권 이전 요청 카드 (COL-05, Figma A-13·A-14). 대기 중인 요청만 보여 주고 끝나면 사라진다(12/5 결정).
 * - 받은 사람(A-14): "소유권 이전 요청" / "지은 → 나 · 만료 11.13(금) 오후 02:05" + [거절] [수락]
 *   [수락]은 확인 창(COL-05-02 책임 변경 확인), [거절]은 확인 창 없이 바로.
 * - 보낸 소유자(A-13): "소유권 이전 요청" [대기] / "대상 민수 · 만료 …" + [취소] (확인 창 없이 바로)
 * - ReceivedTransferCard: B 여행 화면 위쪽에 넣는 받은 사람 전용 카드(요청자·다른 참여자에게는 아무것도 안 보임).
 * 수락하면 서버가 두 사람의 열린 여행 화면에 역할을 다시 읽게 알린다(TRIP_INFO). 알림은 없다(A-P24).
 */
import { useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { useToast } from '../../../shared/hooks/useToast';
import { formatDateShort, formatTime } from '../../../shared/utils/date';
import { acceptOwnershipTransfer, cancelOwnershipTransfer, rejectOwnershipTransfer } from '../api/participantApi';
import type { OwnershipTransfer } from '../api/participantApi';
import { useOwnershipTransfer } from '../hooks/useOwnershipTransfer';
import './OwnershipTransferCard.css';

// 안내 문구 (COL-05-02 책임 변경 확인, 12/5 사용자 확정 / 실패는 서버 문구, 없으면 공통 실패 문구)
const MSG_ACCEPT_CONFIRM =
  '소유권을 받을까요? 수락하면 내가 여행의 소유자가 되고, 지금 소유자는 편집 참여자가 돼요. 공개 게시물이 있으면 작성자도 나로 바뀌어요.';
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';

// "2026-12-07T14:05:00" → "만료 12.07(월) 오후 02:05" (기준값 '여행 화면 안 날짜'·'시간 표시')
function expiresText(expiresAt: string): string {
  const [date = '', time = ''] = expiresAt.split('T');
  return `만료 ${formatDateShort(date)} ${formatTime(time.slice(0, 5))}`;
}

export interface OwnershipTransferCardProps {
  transfer: OwnershipTransfer;
  onDone: () => void; // 수락·거절·취소가 끝남 (카드 없애기)
  onFailed: () => void; // 실패함 (지금 상태 다시 읽기)
}

export function OwnershipTransferCard({ transfer, onDone, onFailed }: OwnershipTransferCardProps) {
  const toast = useToast();
  const [busy, setBusy] = useState(false);
  const [acceptOpen, setAcceptOpen] = useState(false);

  const run = async (action: () => Promise<void>) => {
    if (busy) return;
    setBusy(true);
    try {
      await action();
      onDone();
    } catch (error) {
      if (!(error instanceof ApiError && error.status === 401)) {
        const message = error instanceof ApiError && error.status !== 0 && error.message ? error.message : MSG_REQUEST_FAILED;
        toast.show({ message, type: 'error' });
        onFailed();
      }
    } finally {
      setBusy(false);
      setAcceptOpen(false);
    }
  };

  if (transfer.direction === 'RECEIVED') {
    return (
      <div className="transfer-card">
        <div className="transfer-card__text">
          <p className="transfer-card__title">소유권 이전 요청</p>
          <p className="transfer-card__meta">
            {transfer.fromNickname} → 나 · {expiresText(transfer.expiresAt)}
          </p>
        </div>
        <div className="transfer-card__actions">
          <Button
            variant="secondary"
            disabled={busy}
            onClick={() => void run(() => rejectOwnershipTransfer(transfer.requestId))}
          >
            거절
          </Button>
          <Button disabled={busy} onClick={() => setAcceptOpen(true)}>
            수락
          </Button>
        </div>
        <ConfirmDialog
          open={acceptOpen}
          message={MSG_ACCEPT_CONFIRM}
          confirmLabel="수락"
          confirmLoading={busy}
          onConfirm={() => void run(() => acceptOwnershipTransfer(transfer.requestId))}
          onCancel={() => setAcceptOpen(false)}
        />
      </div>
    );
  }

  return (
    <div className="transfer-card">
      <div className="transfer-card__text">
        <p className="transfer-card__title">
          소유권 이전 요청 <span className="transfer-card__badge">대기</span>
        </p>
        <p className="transfer-card__meta">
          대상 {transfer.toNickname} · {expiresText(transfer.expiresAt)}
        </p>
      </div>
      <button
        type="button"
        className="transfer-card__cancel"
        disabled={busy}
        onClick={() => void run(() => cancelOwnershipTransfer(transfer.requestId))}
      >
        취소
      </button>
    </div>
  );
}

/** B 여행 화면 위쪽용: 내가 받은 대기 요청이 있을 때만 A-14 카드를 보여 준다 */
export function ReceivedTransferCard({ tripId }: { tripId: number }) {
  const { transfer, reload, clear } = useOwnershipTransfer(tripId);
  if (!transfer || transfer.direction !== 'RECEIVED') return null;
  return (
    <div className="transfer-card-slot">
      <OwnershipTransferCard transfer={transfer} onDone={clear} onFailed={reload} />
    </div>
  );
}
