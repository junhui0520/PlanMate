/*
 * 참여자 목록 (A-13·A-14 여행 설정 창 > 참여자 관리). COL-03-01 목록, COL-03-02 역할 변경, COL-04-02 내보내기.
 * 순서는 서버가 정한다(소유자 → 편집 → 조회, 같은 역할 안에서는 참여 순).
 * 이름은 displayName(같은 닉네임이 있을 때만 "지은 (2)")을 보여 주고, 본인 줄에는 "나" 표시.
 * - 내가 소유자면(목록의 내 줄 기준) 편집·조회 참여자 줄에 역할 드롭박스(편집/조회)와 [⋯] → [내보내기]
 * - 편집·조회 참여자에게는 역할 칩만
 * 역할 변경·내보내기는 성공하면 서버가 돌려준 새 목록으로 바꾼다(성공 안내 없음).
 * 편집 참여자 줄의 [⋯]에는 [소유권 이전 요청](COL-05-01, 확인 창 뒤 요청 → 이전 요청 카드는 ParticipantPanel이 보여 줌).
 */
import { useEffect, useRef, useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { Loading } from '../../../shared/components/Loading';
import { useToast } from '../../../shared/hooks/useToast';
import {
  changeParticipantRole,
  fetchParticipants,
  kickParticipant,
  requestOwnershipTransfer,
  ROLE_LABELS,
} from '../api/participantApi';
import type { ParticipantItem, ParticipantList as ParticipantListData, TripRole } from '../api/participantApi';
import './ParticipantList.css';

// 안내 문구 (기능정의서 COL-03-01·COL-04-02, contracts/participant.yaml 화면 전용 문구)
const MSG_LOAD_FAILED = '참여자 목록을 불러오지 못했어요. 다시 시도해 주세요.';
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';
const msgKickConfirm = (name: string) =>
  `${name}님을 내보낼까요? ${name}님의 개인 경비·개인 체크리스트·출발 정보는 삭제되고, 다른 기록은 남아요.`;
// COL-05-01 이전 영향 안내 (12/5 사용자 확정)
const msgTransferConfirm = (name: string) =>
  `${name}님에게 소유권 이전을 요청할까요? 수락하면 ${name}님이 소유자가 되고 나는 편집 참여자가 돼요. ` +
  '공개 게시물이 있으면 작성자도 바뀌어요. 48시간 안에 수락하지 않으면 요청이 만료돼요.';
// 실패하면 목록을 다시 읽어야 하는 코드(대상이 바뀜·이미 나감·내가 소유자가 아님)
const RELOAD_CODES = ['PARTICIPANT_STATE_CHANGED', 'PARTICIPANT_ALREADY_LEFT', 'KICK_OWNER_ONLY', 'TRANSFER_EDITOR_ONLY'];

type ListState = { kind: 'loading' } | { kind: 'ready'; data: ParticipantListData } | { kind: 'failed'; message: string };
type EditableRole = Exclude<TripRole, 'OWNER'>;

// 동그라미 바탕색 (참여 순서대로 돌려 쓴다, Figma 참여자 카드 색)
const AVATAR_COLORS = [
  'var(--color-primary-light)',
  'var(--color-purple-light)',
  'var(--color-success-light)',
  'var(--color-warning-light)',
  'var(--color-danger-light)',
];

export interface ParticipantListProps {
  tripId: number;
  onTransferChanged?: () => void; // COL-05-01 이전 요청을 보냈거나 이미 있음 → 이전 요청 카드를 다시 읽게
}

export function ParticipantList({ tripId, onTransferChanged }: ParticipantListProps) {
  const toast = useToast();
  const [state, setState] = useState<ListState>({ kind: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);
  const [busyMemberId, setBusyMemberId] = useState<number | null>(null); // 역할 바꾸는 중인 줄
  const [menuMemberId, setMenuMemberId] = useState<number | null>(null); // [⋯] 메뉴가 열린 줄
  const [kickTarget, setKickTarget] = useState<ParticipantItem | null>(null); // 내보내기 확인 창
  const [kicking, setKicking] = useState(false);
  const [transferTarget, setTransferTarget] = useState<ParticipantItem | null>(null); // 소유권 이전 요청 확인 창
  const [requesting, setRequesting] = useState(false);

  useEffect(() => {
    let active = true;
    fetchParticipants(tripId).then(
      (data) => {
        if (active) setState({ kind: 'ready', data });
      },
      (error: unknown) => {
        if (!active) return;
        if (error instanceof ApiError && error.status === 401) return; // 로그인 화면으로 보내는 건 useAuth가 한다
        // 권한 없음(참여가 끝남 등)은 서버 문구, 500·네트워크는 목록 실패 문구
        const message = error instanceof ApiError && error.status > 0 && error.status < 500 && error.message ? error.message : MSG_LOAD_FAILED;
        setState({ kind: 'failed', message });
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

  // 실패 안내: 서버 문구 그대로(없으면 공통 실패 문구), 대상·내 역할이 바뀌었으면 목록을 다시 읽는다
  const showError = (error: unknown) => {
    if (error instanceof ApiError && error.status === 401) return;
    const message = error instanceof ApiError && error.status !== 0 && error.message ? error.message : MSG_REQUEST_FAILED;
    toast.show({ message, type: 'error' });
    if (error instanceof ApiError && error.code && RELOAD_CODES.includes(error.code)) reload();
  };

  // COL-03-02 역할 변경: 고르자마자 저장 (확인 창 없음, 정의서 1)~4))
  const changeRole = async (member: ParticipantItem, role: EditableRole) => {
    if (busyMemberId !== null || role === member.role) return;
    setBusyMemberId(member.memberId);
    try {
      setState({ kind: 'ready', data: await changeParticipantRole(tripId, member.memberId, role) });
    } catch (error) {
      showError(error);
    } finally {
      setBusyMemberId(null);
    }
  };

  // COL-04-02 확인 창 [내보내기]
  const confirmKick = async () => {
    if (!kickTarget) return;
    setKicking(true);
    try {
      setState({ kind: 'ready', data: await kickParticipant(tripId, kickTarget.memberId) });
    } catch (error) {
      showError(error);
    } finally {
      setKicking(false);
      setKickTarget(null);
    }
  };

  // COL-05-01 확인 창 [요청]: 성공하면 이전 요청 카드(A-13)가 나타난다. 이미 대기 요청이 있으면 안내 후 카드를 다시 읽는다
  const confirmTransfer = async () => {
    if (!transferTarget) return;
    setRequesting(true);
    try {
      await requestOwnershipTransfer(tripId, transferTarget.memberId);
      onTransferChanged?.();
    } catch (error) {
      showError(error);
      if (error instanceof ApiError && error.code === 'TRANSFER_PENDING_EXISTS') onTransferChanged?.();
    } finally {
      setRequesting(false);
      setTransferTarget(null);
    }
  };

  if (state.kind === 'loading') {
    return (
      <div className="participant-list" aria-busy="true">
        <Loading variant="line" count={3} />
      </div>
    );
  }
  if (state.kind === 'failed') {
    return (
      <div className="participant-list participant-list--failed">
        <p>{state.message}</p>
        <Button variant="secondary" onClick={reload}>
          다시 시도
        </Button>
      </div>
    );
  }

  const { data } = state;
  // 지금 목록 기준으로 내가 소유자인지 (실제 권한은 서버가 다시 확인)
  const iAmOwner = data.participants.some((participant) => participant.me && participant.role === 'OWNER');

  return (
    <div className="participant-list">
      <h3 className="participant-list__count">참여자 {data.count}명</h3>
      <ul className="participant-list__items">
        {data.participants.map((participant, index) => {
          const manageable = iAmOwner && participant.role !== 'OWNER';
          return (
            <li key={participant.memberId} className="participant-list__item">
              <span
                className="participant-list__avatar"
                style={{ background: AVATAR_COLORS[index % AVATAR_COLORS.length] }}
                aria-hidden="true"
              >
                {participant.nickname.slice(0, 1)}
              </span>
              <span className="participant-list__name">{participant.displayName}</span>
              {participant.me && <span className="participant-list__me">나</span>}
              {manageable ? (
                <div className="participant-list__controls">
                  <RoleSelect
                    name={participant.displayName}
                    role={participant.role as EditableRole}
                    disabled={busyMemberId !== null}
                    onChange={(role) => void changeRole(participant, role)}
                  />
                  <MoreMenu
                    name={participant.displayName}
                    open={menuMemberId === participant.memberId}
                    onToggle={(open) => setMenuMemberId(open ? participant.memberId : null)}
                    onKick={() => {
                      setMenuMemberId(null);
                      setKickTarget(participant);
                    }}
                    // COL-05-01 대상은 지금 편집 참여자만
                    onRequestTransfer={
                      participant.role === 'EDITOR'
                        ? () => {
                            setMenuMemberId(null);
                            setTransferTarget(participant);
                          }
                        : undefined
                    }
                  />
                </div>
              ) : (
                <span className={`participant-list__role participant-list__role--${participant.role.toLowerCase()}`}>
                  {ROLE_LABELS[participant.role]}
                </span>
              )}
            </li>
          );
        })}
      </ul>

      <ConfirmDialog
        open={kickTarget !== null}
        message={kickTarget ? msgKickConfirm(kickTarget.displayName) : ''}
        confirmLabel="내보내기"
        confirmLoading={kicking}
        onConfirm={() => void confirmKick()}
        onCancel={() => setKickTarget(null)}
      />
      <ConfirmDialog
        open={transferTarget !== null}
        message={transferTarget ? msgTransferConfirm(transferTarget.displayName) : ''}
        confirmLabel="요청"
        confirmLoading={requesting}
        onConfirm={() => void confirmTransfer()}
        onCancel={() => setTransferTarget(null)}
      />
    </div>
  );
}

// 역할 드롭박스 (Figma A-13: 입력칸 모양 110×39, "편집"/"조회" + ▼). 기본 <select>를 꾸며 쓴다
function RoleSelect({
  name,
  role,
  disabled,
  onChange,
}: {
  name: string;
  role: EditableRole;
  disabled: boolean;
  onChange: (role: EditableRole) => void;
}) {
  return (
    <span className="participant-list__select">
      <select
        value={role}
        disabled={disabled}
        aria-label={`${name} 역할`}
        onChange={(event) => onChange(event.target.value as EditableRole)}
      >
        <option value="EDITOR">{ROLE_LABELS.EDITOR}</option>
        <option value="VIEWER">{ROLE_LABELS.VIEWER}</option>
      </select>
      <span className="participant-list__select-arrow" aria-hidden="true">
        ▼
      </span>
    </span>
  );
}

// [⋯] 메뉴 (Figma A-13: 회색 작은 네모 → 아래에 [내보내기] [소유권 이전 요청]). 바깥을 누르거나 Esc면 닫힌다
function MoreMenu({
  name,
  open,
  onToggle,
  onKick,
  onRequestTransfer,
}: {
  name: string;
  open: boolean;
  onToggle: (open: boolean) => void;
  onKick: () => void;
  onRequestTransfer?: () => void; // 편집 참여자 줄에만
}) {
  const rootRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    const onPointerDown = (event: MouseEvent) => {
      if (rootRef.current && !rootRef.current.contains(event.target as Node)) onToggle(false);
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') onToggle(false);
    };
    document.addEventListener('mousedown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      document.removeEventListener('mousedown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [open, onToggle]);

  return (
    <div className="participant-list__more" ref={rootRef}>
      <button
        type="button"
        className="participant-list__more-button"
        aria-label={`${name} 메뉴`}
        aria-haspopup="menu"
        aria-expanded={open}
        onClick={() => onToggle(!open)}
      >
        ⋯
      </button>
      {open && (
        <div className="participant-list__menu" role="menu">
          <button type="button" role="menuitem" className="participant-list__menu-item" onClick={onKick}>
            내보내기
          </button>
          {onRequestTransfer && (
            <button type="button" role="menuitem" className="participant-list__menu-item" onClick={onRequestTransfer}>
              소유권 이전 요청
            </button>
          )}
        </div>
      )}
    </div>
  );
}
