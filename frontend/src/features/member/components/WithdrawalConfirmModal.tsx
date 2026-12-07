/*
 * A-25 회원 탈퇴 최종 확인 창 (ACC-06-03, '탈퇴 최종 확인'). 화면 가운데 창, 본인 재확인 없음.
 * - 입력칸 값이 '탈퇴하는 것에 동의합니다.'와 정확히 같을 때만 [탈퇴] 활성(앞뒤 공백도 다르면 안 됨, 서버도 같은 값 확인)
 * - 무언가 입력했는데 다르면 칸 아래 "확인 문구를 입력해 주세요."(Figma A-25), 서버가 같은 칸 오류를 주면 그 문구
 * - 처리 중에는 [탈퇴]·[취소]를 잠근다
 */
import { useState } from 'react';
import { Button } from '../../../shared/components/Button';
import { Input } from '../../../shared/components/Input';
import { Modal } from '../../../shared/components/Modal';
import './WithdrawalConfirmModal.css';

export const WITHDRAWAL_CONFIRM_TEXT = '탈퇴하는 것에 동의합니다.';
// 안내 문구 (기능정의서 ACC-06-03 최종 확인 창, 제목·오류는 Figma A-25)
const MSG_TITLE = '정말 탈퇴하시겠어요?';
const MSG_BODY =
  "탈퇴는 되돌릴 수 없어요. 탈퇴 후 2주 동안 정보를 보관하고, 2주가 지나면 여행을 포함한 모든 정보가 삭제돼요. 탈퇴하려면 아래 칸에 '탈퇴하는 것에 동의합니다.'를 입력하세요.";
const MSG_MISMATCH = '확인 문구를 입력해 주세요.';

export interface WithdrawalConfirmModalProps {
  open: boolean;
  submitting: boolean;
  serverError: string | null; // 서버 칸 오류 (confirmText)
  onConfirm: (confirmText: string) => void;
  onCancel: () => void;
}

export function WithdrawalConfirmModal({ open, submitting, serverError, onConfirm, onCancel }: WithdrawalConfirmModalProps) {
  const [text, setText] = useState('');
  const matches = text === WITHDRAWAL_CONFIRM_TEXT;
  const error = text !== '' && !matches ? MSG_MISMATCH : (serverError ?? undefined);

  const cancel = () => {
    setText('');
    onCancel();
  };

  return (
    <Modal open={open} size="sm">
      <div className="withdraw-confirm">
        <h2 className="withdraw-confirm__title">{MSG_TITLE}</h2>
        <p className="withdraw-confirm__body">{MSG_BODY}</p>
        <Input
          value={text}
          onValueChange={setText}
          placeholder={WITHDRAWAL_CONFIRM_TEXT}
          aria-label="확인 문구"
          error={error}
          disabled={submitting}
          autoComplete="off"
        />
        {/* 디자인2 A-25: 오른쪽 아래 [취소] [탈퇴(빨강)] */}
        <div className="withdraw-confirm__actions">
          <Button variant="secondary" disabled={submitting} onClick={cancel}>
            취소
          </Button>
          <Button variant="danger" disabled={!matches} loading={submitting} onClick={() => onConfirm(text)}>
            탈퇴
          </Button>
        </div>
      </div>
    </Modal>
  );
}
