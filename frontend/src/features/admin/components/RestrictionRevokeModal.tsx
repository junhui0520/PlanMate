/*
 * A-21 이용 제한 해제 창 (ADM-01-03, Figma 6:1510).
 * - "현재 상태: 제한 중 · {사유} · {MM.dd 오전/오후 hh:mm}까지" / 해제 사유(5~500자, 0/500) / [취소] [해제]
 * - 해제 사유가 앞뒤 공백을 빼고 5자 미만이면 "입력값을 확인해 주세요."(12/6 결정), 보내지 않음
 * - [해제]는 보내는 동안 비활성. 본인 재확인이 필요하면 상세 화면(runAction)이 재확인 창을 띄우고 1번만 다시 보낸다.
 * - 이미 종료·다른 관리자가 먼저 처리·없는 제한은 서버 문구를 보여 주고 창을 닫은 뒤 상세를 다시 읽는다.
 */
import { useId, useState } from 'react';
import type { ChangeEvent } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Modal } from '../../../shared/components/Modal';
import { useToast } from '../../../shared/hooks/useToast';
import { formatTime } from '../../../shared/utils/date';
import { countChars, sliceChars } from '../../../shared/utils/validation';
import { REASON_LABELS, REVOKE_REASON_MAX, REVOKE_REASON_MIN, revokeRestriction } from '../api/adminApi';
import type { RestrictionReason } from '../api/adminApi';
import './RestrictionModal.css';

const MSG_INVALID = '입력값을 확인해 주세요.'; // 해제 사유 5~500자 밖 (12/6 결정)
const MSG_FAILED = '저장하지 못했어요. 다시 시도해 주세요.'; // 연결 실패·서버 오류 (다른 화면과 같은 문구)
const STATE_CHANGED = new Set([
  'RESTRICTION_ALREADY_ENDED',
  'RESTRICTION_ALREADY_PROCESSED',
  'RESOURCE_NOT_ACCESSIBLE',
]);

interface RestrictionRevokeModalProps {
  memberId: number;
  current: { restrictionId: number; reasonCode: RestrictionReason; endsAt: string | null };
  runAction: (action: () => Promise<unknown>) => Promise<boolean>;
  onClose: () => void;
  onDone: () => void;
}

// "2026-11-16T14:00:00" → "11.16 오후 02:00" (Figma A-21)
function untilText(endsAt: string): string {
  const [date = '', time = ''] = endsAt.split('T');
  return `${date.slice(5, 7)}.${date.slice(8, 10)} ${formatTime(time.slice(0, 5))}`;
}

export function RestrictionRevokeModal({ memberId, current, runAction, onClose, onDone }: RestrictionRevokeModalProps) {
  const toast = useToast();
  const reasonId = useId();
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);

  const changeReason = (event: ChangeEvent<HTMLTextAreaElement>) => {
    setReason(sliceChars(event.target.value, REVOKE_REASON_MAX)); // 500자에서 더 입력되지 않음
  };

  const submit = async () => {
    if (busy) return;
    if (countChars(reason.trim()) < REVOKE_REASON_MIN) {
      toast.show({ message: MSG_INVALID, type: 'error' });
      return;
    }
    setBusy(true);
    try {
      const done = await runAction(() => revokeRestriction(memberId, current.restrictionId, reason.trim()));
      if (done) {
        onDone();
        return;
      }
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) return; // client.ts가 로그인 화면으로
      const message = e instanceof ApiError && e.code ? (e.fieldErrors[0]?.message ?? e.message) : '';
      toast.show({ message: message || MSG_FAILED, type: 'error' });
      if (e instanceof ApiError && e.code && STATE_CHANGED.has(e.code)) {
        onDone();
        return;
      }
    }
    setBusy(false);
  };

  const status = `현재 상태: 제한 중 · ${REASON_LABELS[current.reasonCode]}${
    current.endsAt ? ` · ${untilText(current.endsAt)}까지` : ''
  }`;

  return (
    <Modal
      open
      footer={
        <>
          <Button variant="secondary" onClick={onClose} disabled={busy}>
            취소
          </Button>
          <Button onClick={submit} loading={busy}>
            해제
          </Button>
        </>
      }
    >
      <header className="admin-modal__head">
        <h2 className="admin-modal__title">이용 제한 해제</h2>
        <button type="button" className="admin-modal__close" aria-label="닫기" onClick={onClose} disabled={busy}>
          ×
        </button>
      </header>
      <p className="admin-modal__notice">{status}</p>

      <div className="pm-field">
        <label className="pm-field__label" htmlFor={reasonId}>
          해제 사유
        </label>
        <textarea
          id={reasonId}
          className="pm-field__input admin-modal__textarea"
          rows={4}
          placeholder={`${REVOKE_REASON_MIN}~${REVOKE_REASON_MAX}자`}
          value={reason}
          disabled={busy}
          onChange={changeReason}
        />
        <span className="pm-field__count">
          {countChars(reason)}/{REVOKE_REASON_MAX}
        </span>
      </div>
    </Modal>
  );
}
