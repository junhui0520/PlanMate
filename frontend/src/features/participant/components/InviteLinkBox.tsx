/*
 * 초대 링크 칸 (A-13 여행 설정 창 > 참여자 관리, 소유자만). COL-01-01 발급·복사, COL-01-02 폐기.
 * - 유효한 링크가 있으면 링크·[복사]·"만료 날짜 · 기본 역할 조회 참여자"·[링크 폐기]
 * - 없거나 만료됐으면 [초대 링크 만들기] (만들면 서버가 만료된 이전 행을 지우고 새로 만든다)
 * - 서버가 링크를 풀지 못하면(inviteUrl null) "초대 링크를 만들지 못했어요." + [링크 폐기]만
 * 링크(토큰 포함)는 로그·콘솔에 남기지 않는다.
 */
import { useEffect, useRef, useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { Loading } from '../../../shared/components/Loading';
import { useToast } from '../../../shared/hooks/useToast';
import { formatDate } from '../../../shared/utils/date';
import { fetchInviteLink, issueInviteLink, revokeInviteLink } from '../api/participantApi';
import type { InviteLink } from '../api/participantApi';
import './InviteLinkBox.css';

// 안내 문구 (기능정의서 COL-01-01·02, contracts/participant.yaml)
const MSG_COPY_FAILED = '링크를 선택해 직접 복사해 주세요.';
const MSG_REVOKE_CONFIRM = '링크를 폐기할까요?';
const MSG_CREATE_FAILED = '초대 링크를 만들지 못했어요.';
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';

type LinkState = { kind: 'loading' } | { kind: 'ready'; link: InviteLink | null } | { kind: 'failed'; message: string };

// 서버 문구 그대로, 네트워크·문구 없음은 기능별 실패 문구
function errorMessage(error: unknown, fallback: string): string {
  return error instanceof ApiError && error.status !== 0 && error.message ? error.message : fallback;
}

export interface InviteLinkBoxProps {
  tripId: number;
}

export function InviteLinkBox({ tripId }: InviteLinkBoxProps) {
  const toast = useToast();
  const [state, setState] = useState<LinkState>({ kind: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);
  const [issuing, setIssuing] = useState(false);
  const [revokeOpen, setRevokeOpen] = useState(false);
  const [revoking, setRevoking] = useState(false);
  const inputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    let active = true;
    fetchInviteLink(tripId).then(
      (link) => {
        if (active) setState({ kind: 'ready', link });
      },
      (error: unknown) => {
        if (!active) return;
        if (error instanceof ApiError && error.status === 401) return; // 로그인 화면으로 보내는 건 useAuth가 한다
        setState({ kind: 'failed', message: errorMessage(error, MSG_REQUEST_FAILED) });
      },
    );
    return () => {
      active = false;
    };
  }, [tripId, reloadKey]);

  const reload = () => {
    setState({ kind: 'loading' });
    setReloadKey((key) => key + 1);
  };

  // COL-01-01 [초대 링크 만들기]: 성공 안내 없이 링크를 보여 준다
  const issue = async () => {
    if (issuing) return;
    setIssuing(true);
    try {
      const link = await issueInviteLink(tripId);
      setState({ kind: 'ready', link });
    } catch (error) {
      if (!(error instanceof ApiError && error.status === 401)) {
        toast.show({ message: errorMessage(error, MSG_CREATE_FAILED), type: 'error' });
      }
    } finally {
      setIssuing(false);
    }
  };

  // COL-01-01 [복사]: 클립보드에 넣지 못하면 링크 칸을 선택해 두고 직접 복사 안내
  const copy = async (url: string) => {
    try {
      await navigator.clipboard.writeText(url);
    } catch {
      inputRef.current?.select();
      toast.show({ message: MSG_COPY_FAILED, type: 'error' });
    }
  };

  // COL-01-02 확인 창 [폐기]: 성공하면 [초대 링크 만들기]로. 이미 폐기·만료면 안내 후 지금 링크를 다시 읽는다
  const revoke = async (inviteId: number) => {
    setRevoking(true);
    try {
      await revokeInviteLink(tripId, inviteId);
      setState({ kind: 'ready', link: null });
    } catch (error) {
      if (!(error instanceof ApiError && error.status === 401)) {
        toast.show({ message: errorMessage(error, MSG_REQUEST_FAILED), type: 'error' });
        if (error instanceof ApiError && error.code === 'INVITE_ALREADY_REVOKED') reload();
      }
    } finally {
      setRevoking(false);
      setRevokeOpen(false);
    }
  };

  if (state.kind === 'loading') {
    return (
      <div className="invite-link" aria-busy="true">
        <Loading variant="line" count={1} />
      </div>
    );
  }
  if (state.kind === 'failed') {
    return (
      <div className="invite-link invite-link--failed">
        <p>{state.message}</p>
        <Button variant="secondary" onClick={reload}>
          다시 시도
        </Button>
      </div>
    );
  }

  const { link } = state;
  if (!link || link.expired) {
    return (
      <div className="invite-link">
        <Button onClick={() => void issue()} loading={issuing}>
          초대 링크 만들기
        </Button>
      </div>
    );
  }

  const { inviteUrl } = link;
  const revokeButton = (
    <button type="button" className="invite-link__revoke" onClick={() => setRevokeOpen(true)}>
      링크 폐기
    </button>
  );
  return (
    <div className="invite-link">
      {inviteUrl === null ? (
        // 서버가 링크를 풀지 못함(공용 DB에서 다른 키로 만든 링크 등): 안내 + [링크 폐기]만, 폐기 뒤 [초대 링크 만들기]
        <div className="invite-link__meta">
          <span>{MSG_CREATE_FAILED}</span>
          {revokeButton}
        </div>
      ) : (
        <>
          <div className="invite-link__field">
            <input
              ref={inputRef}
              className="invite-link__input"
              value={inviteUrl}
              readOnly
              aria-label="초대 링크"
              onFocus={(event) => event.currentTarget.select()}
            />
            <Button variant="secondary" onClick={() => void copy(inviteUrl)}>
              복사
            </Button>
          </div>
          <div className="invite-link__meta">
            <span>만료 {formatDate(link.expiresAt.slice(0, 10))} · 기본 역할 조회 참여자</span>
            {revokeButton}
          </div>
        </>
      )}

      <ConfirmDialog
        open={revokeOpen}
        message={MSG_REVOKE_CONFIRM}
        confirmLabel="폐기"
        confirmLoading={revoking}
        onConfirm={() => void revoke(link.inviteId)}
        onCancel={() => setRevokeOpen(false)}
      />
    </div>
  );
}
