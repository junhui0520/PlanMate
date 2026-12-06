/*
 * 운영 조치 전 본인 재확인 창 (ACC-07-03, A-P12). 조치 API가 ADMIN_REAUTH_REQUIRED를 보내면 상세 화면이 연다.
 * - 안내 "보안을 위해 본인 확인을 다시 진행해 주세요."(정의서) + 비밀번호 칸 → [확인]
 * - 성공하면 onSuccess (부른 쪽이 원래 조치를 1번만 다시 보낸다)
 * - 틀리면 칸 아래 "현재 비밀번호가 일치하지 않아요."(서버 문구, 소셜 관리자도 같은 문구)
 * 비밀번호는 화면 메모리에만 두고 로그·콘솔에 남기지 않는다. 창을 닫으면 지운다(창이 열릴 때마다 새로 그림).
 */
import { useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Input } from '../../../shared/components/Input';
import { Modal } from '../../../shared/components/Modal';
import { useToast } from '../../../shared/hooks/useToast';
import { REAUTH_PASSWORD_MAX, reauthAdmin } from '../api/adminApi';
import './RestrictionModal.css'; // 관리자 창 공통 모양 (A-20·21과 같은 틀)

const MSG_REAUTH = '보안을 위해 본인 확인을 다시 진행해 주세요.'; // ACC-07-03
const MSG_FAILED = '저장하지 못했어요. 다시 시도해 주세요.'; // 연결 실패·서버 오류 (다른 화면과 같은 문구)

interface ReauthModalProps {
  onSuccess: () => void;
  onCancel: () => void;
}

export function ReauthModal({ onSuccess, onCancel }: ReauthModalProps) {
  const toast = useToast();
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string>();
  const [busy, setBusy] = useState(false);

  const submit = async () => {
    if (busy || password === '') return;
    setBusy(true);
    setError(undefined);
    try {
      await reauthAdmin(password);
      onSuccess();
    } catch (e) {
      setBusy(false);
      // 401은 client.ts가 로그인 화면으로 보낸다
      if (e instanceof ApiError && e.status === 401) return;
      if (e instanceof ApiError && e.code === 'CURRENT_PASSWORD_MISMATCH') {
        setError(e.message);
        return;
      }
      toast.show({ message: e instanceof ApiError && e.code && e.message ? e.message : MSG_FAILED, type: 'error' });
    }
  };

  return (
    <Modal
      open
      size="sm"
      footer={
        <>
          <Button variant="secondary" onClick={onCancel} disabled={busy}>
            취소
          </Button>
          <Button onClick={submit} disabled={password === ''} loading={busy}>
            확인
          </Button>
        </>
      }
    >
      <form
        className="admin-modal__form"
        onSubmit={(event) => {
          event.preventDefault();
          void submit();
        }}
      >
        <p className="admin-modal__notice">{MSG_REAUTH}</p>
        <Input
          type="password"
          label="비밀번호"
          autoComplete="current-password"
          value={password}
          onValueChange={(value) => {
            setPassword(value);
            setError(undefined);
          }}
          maxChars={REAUTH_PASSWORD_MAX}
          overflow="allow"
          error={error}
          disabled={busy}
          autoFocus
        />
      </form>
    </Modal>
  );
}
