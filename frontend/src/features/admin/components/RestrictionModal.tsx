/*
 * A-20 이용 제한 설정 창 (ADM-01-02, Figma 6:1455).
 * - 안내 "커뮤니티 활동만 제한됩니다." / 사유 8가지 칩 / 관리자 메모(10~1,000자, 0/1,000) / 기간 1·3·7·30일 칩 / [취소] [제한]
 * - 처음엔 사유·기간을 고르지 않은 상태. 별도 확인 창 없음(12/6 결정). '기타'는 따로 쓰는 칸 없이 ETC만.
 * - 사유가 없거나 메모가 10자 미만(앞뒤 공백 제외) → "제한 사유와 관리자 메모를 입력해 주세요."(정의서), 보내지 않음
 * - [제한]은 보내는 동안 비활성. 본인 재확인이 필요하면 상세 화면(runAction)이 재확인 창을 띄우고 1번만 다시 보낸다.
 * - 규칙 위반(이미 제한 중·관리자 계정·없는 회원)은 서버 문구를 보여 주고 창을 닫은 뒤 상세를 다시 읽는다.
 */
import { useId, useState } from 'react';
import type { ChangeEvent } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Modal } from '../../../shared/components/Modal';
import { useToast } from '../../../shared/hooks/useToast';
import { countChars, sliceChars } from '../../../shared/utils/validation';
import {
  ADMIN_NOTE_MAX,
  ADMIN_NOTE_MIN,
  REASON_LABELS,
  RESTRICTION_DAYS,
  RESTRICTION_REASONS,
  restrictMember,
} from '../api/adminApi';
import type { RestrictionDays, RestrictionReason } from '../api/adminApi';
import './RestrictionModal.css';

// 안내 문구 (기능정의서 ADM-01-02)
const MSG_SCOPE = '커뮤니티 활동만 제한됩니다.';
const MSG_REQUIRED = '제한 사유와 관리자 메모를 입력해 주세요.';
const MSG_INVALID = '입력값을 확인해 주세요.'; // 기간을 고르지 않음 (공통 INVALID_INPUT 문구)
const MSG_FAILED = '저장하지 못했어요. 다시 시도해 주세요.'; // 연결 실패·서버 오류 (다른 화면과 같은 문구)
// 이 코드면 대상 상태가 바뀐 것이라 창을 닫고 상세를 다시 읽는다
const STATE_CHANGED = new Set(['RESTRICTION_ALREADY_ACTIVE', 'RESTRICTION_ADMIN_TARGET', 'RESOURCE_NOT_ACCESSIBLE']);

interface RestrictionModalProps {
  memberId: number;
  /** 조치 실행(본인 재확인·1번 재시도 포함). 재확인 창에서 취소하면 false */
  runAction: (action: () => Promise<unknown>) => Promise<boolean>;
  onClose: () => void;
  /** 성공 또는 상태가 바뀌어 다시 읽어야 할 때 */
  onDone: () => void;
}

export function RestrictionModal({ memberId, runAction, onClose, onDone }: RestrictionModalProps) {
  const toast = useToast();
  const noteId = useId();
  const [reason, setReason] = useState<RestrictionReason | null>(null);
  const [note, setNote] = useState('');
  const [days, setDays] = useState<RestrictionDays | null>(null);
  const [busy, setBusy] = useState(false);

  const changeNote = (event: ChangeEvent<HTMLTextAreaElement>) => {
    setNote(sliceChars(event.target.value, ADMIN_NOTE_MAX)); // 1,000자에서 더 입력되지 않음
  };

  const submit = async () => {
    if (busy) return;
    if (reason === null || countChars(note.trim()) < ADMIN_NOTE_MIN) {
      toast.show({ message: MSG_REQUIRED, type: 'error' });
      return;
    }
    if (days === null) {
      toast.show({ message: MSG_INVALID, type: 'error' });
      return;
    }
    setBusy(true);
    try {
      const done = await runAction(() => restrictMember(memberId, { reasonCode: reason, adminNote: note.trim(), days }));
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

  return (
    <Modal
      open
      size="lg"
      footer={
        <>
          <Button variant="secondary" onClick={onClose} disabled={busy}>
            취소
          </Button>
          <Button variant="danger" onClick={submit} loading={busy}>
            제한
          </Button>
        </>
      }
    >
      <header className="admin-modal__head">
        <h2 className="admin-modal__title">커뮤니티 이용 제한</h2>
        <button type="button" className="admin-modal__close" aria-label="닫기" onClick={onClose} disabled={busy}>
          ×
        </button>
      </header>
      <p className="admin-modal__box">{MSG_SCOPE}</p>

      <div className="pm-field admin-modal__section">
        <span className="pm-field__label">사유</span>
        <div className="admin-modal__chips" role="radiogroup" aria-label="사유">
          {RESTRICTION_REASONS.map((value) => (
            <Button
              key={value}
              variant={reason === value ? 'primary' : 'secondary'}
              role="radio"
              aria-checked={reason === value}
              disabled={busy}
              onClick={() => setReason(value)}
            >
              {REASON_LABELS[value]}
            </Button>
          ))}
        </div>
      </div>

      <div className="pm-field admin-modal__section">
        <label className="pm-field__label" htmlFor={noteId}>
          관리자 메모
        </label>
        <textarea
          id={noteId}
          className="pm-field__input admin-modal__textarea"
          rows={4}
          placeholder={`${ADMIN_NOTE_MIN}~${ADMIN_NOTE_MAX.toLocaleString('ko-KR')}자`}
          value={note}
          disabled={busy}
          onChange={changeNote}
        />
        <span className="pm-field__count">
          {countChars(note).toLocaleString('ko-KR')}/{ADMIN_NOTE_MAX.toLocaleString('ko-KR')}
        </span>
      </div>

      <div className="pm-field admin-modal__section">
        <span className="pm-field__label">기간</span>
        <div className="admin-modal__chips" role="radiogroup" aria-label="기간">
          {RESTRICTION_DAYS.map((value) => (
            <Button
              key={value}
              variant={days === value ? 'primary' : 'secondary'}
              role="radio"
              aria-checked={days === value}
              disabled={busy}
              onClick={() => setDays(value)}
            >
              {value}일
            </Button>
          ))}
        </div>
      </div>
    </Modal>
  );
}
