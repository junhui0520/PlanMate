/*
 * 여행 내부 메모 (SCH-05-01). 시간표 카드 바로 아래로 펼쳐지는 영역(팝업·화면 이동 없음).
 * - 메모가 있으면 읽기: 내용 + "최종 수정 {닉네임} · {기록 시각}" + [수정] [삭제](소유자·편집 참여자만)
 * - 메모가 없거나 [수정]: 여러 줄 입력칸 + "0/1,000" + [완료] [취소]
 *   - 처음 4줄 높이, 내용에 따라 10줄까지 늘어나고 그 이상은 칸 안에서 스크롤
 *   - 1,000자가 되면 더 입력되지 않음. 붙여넣기로 넘치면 앞 1,000자만 + "1,000자까지만 입력돼요."
 *   - [완료]는 내용이 바뀌었을 때만. 내용을 다 지우고 [완료]하면 삭제(서버가 처리)
 *   - [취소]: 입력한 글이 있으면 "작성 중인 메모를 버릴까요?"
 *   - Enter = [완료], Shift+Enter = 줄바꿈. 한글 조합 중 Enter로는 저장하지 않음 (12/07 D 요청)
 * - [삭제]: "메모를 삭제할까요?" -> 바로 저장
 * - 내용은 글자로만 표시(HTML·스크립트 실행 안 함, 링크 자동 실행 안 함). React가 글자로 넣어 준다
 * - 입력칸을 연 동안 다른 참여자가 이 메모를 저장하면, 입력 중인 글은 그대로 두고 입력칸 위에 최신 메모를 보여 준다
 *   (같은 메모를 동시에 고치면 나중에 저장한 값으로 덮어씀, COL-06-02)
 * - "최종 수정 지은 · 14:05": 이름은 서버가 준 닉네임(A MemberService). 없으면(수정자 탈퇴) "탈퇴한 회원"
 */
import { useState, type KeyboardEvent } from 'react';
import { Button } from '../../../shared/components/Button';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { formatRecordedAt } from '../../../shared/utils/date';
import type { VisitMemo } from '../api/scheduleApi';

// 안내 문구 (기능정의서 SCH-05-01 그대로)
const MSG_PLACEHOLDER = '이 일정에 대한 메모를 남겨 보세요';
const MSG_TOO_LONG = '1,000자까지만 입력돼요.';
const MSG_DISCARD = '작성 중인 메모를 버릴까요?';
const MSG_DELETE = '메모를 삭제할까요?';
const MSG_WITHDRAWN = '탈퇴한 회원';
const MSG_NO_PERMISSION = '편집 권한이 없어 메모를 쓸 수 없어요.'; // 조회 참여자가 빈 메모를 열었을 때
const MAX_LENGTH = 1000;
const MIN_ROWS = 4;
const MAX_ROWS = 10;

/** 글자 수 (이모지 같은 글자도 1자로) */
const lengthOf = (text: string) => [...text].length;

export interface MemoPanelProps {
  memo: VisitMemo | null;
  canEdit: boolean;
  saving: boolean;
  /** [완료] (내용을 다 지웠으면 삭제로 처리됨). 성공하면 true */
  onSave: (content: string) => Promise<boolean>;
  /** [삭제] 확인 뒤. 성공하면 true */
  onDelete: () => Promise<boolean>;
  /** 영역 닫기 (Timetable이 한 번에 하나만 열리게 관리) */
  onClose: () => void;
  /** 입력칸에 바뀐 글이 있는지 (다른 카드 메모를 열 때 버릴지 묻기 위해) */
  onDirtyChange: (dirty: boolean) => void;
}

export function MemoPanel({ memo, canEdit, saving, onSave, onDelete, onClose, onDirtyChange }: MemoPanelProps) {
  // 메모가 없으면 바로 입력칸 (조회 참여자는 메모 없는 카드를 열 수 없음)
  const [editing, setEditing] = useState(memo === null && canEdit);
  const [text, setText] = useState(memo?.content ?? '');
  const [tooLong, setTooLong] = useState(false);
  const [confirm, setConfirm] = useState<'discard' | 'delete' | null>(null);
  const [baseVersion, setBaseVersion] = useState(memo?.version ?? 0); // 입력칸을 열 때의 메모 버전

  const original = memo?.content ?? '';
  const changedByOther = editing && (memo?.version ?? 0) !== baseVersion;
  const dirty = editing && text !== original;
  const rows = Math.min(Math.max(text.split('\n').length, MIN_ROWS), MAX_ROWS);

  const change = (value: string) => {
    const chars = [...value];
    const over = chars.length > MAX_LENGTH;
    const next = over ? chars.slice(0, MAX_LENGTH).join('') : value;
    setTooLong(over);
    setText(next);
    onDirtyChange(next !== original);
  };

  const stopEditing = () => {
    onDirtyChange(false);
    setTooLong(false);
    if (memo) {
      setText(memo.content);
      setEditing(false); // 읽기로 돌아감
    } else {
      onClose(); // 새 메모 취소: 영역 닫기
    }
  };

  const complete = async () => {
    if (await onSave(text)) {
      onDirtyChange(false);
      onClose(); // [완료] 뒤 영역 닫힘, 아이콘이 채워짐 (안내 메시지 없음)
    }
  };

  // Enter = [완료](바뀐 글이 있고 저장 중이 아닐 때만), Shift+Enter = 줄바꿈(기본 동작). 한글 조합 중 Enter는 무시
  const keyDown = (e: KeyboardEvent<HTMLTextAreaElement>) => {
    if (e.key !== 'Enter' || e.shiftKey || e.nativeEvent.isComposing || e.keyCode === 229) return;
    e.preventDefault();
    if (dirty && !saving) void complete();
  };

  const remove = async () => {
    if (await onDelete()) {
      onDirtyChange(false);
      onClose();
    }
    setConfirm(null);
  };

  return (
    <div className="memo-panel">
      {editing ? (
        <>
          {changedByOther && memo && (
            // 다른 참여자가 방금 저장한 메모 (입력 중인 글은 그대로)
            <div className="memo-panel__latest">
              <p className="memo-panel__content">{memo.content}</p>
              <span className="memo-panel__meta">
                최종 수정 {memo.updatedByNickname ?? MSG_WITHDRAWN} · {formatRecordedAt(memo.updatedAt)}
              </span>
            </div>
          )}
          {/* 디자인2 B-04: 흰 입력 상자(강조 테두리) 안 오른쪽 아래에 글자 수 */}
          <div className="memo-panel__box">
            <textarea
              className="memo-panel__input"
              value={text}
              rows={rows}
              placeholder={MSG_PLACEHOLDER}
              aria-label="메모"
              autoFocus
              disabled={saving}
              onChange={(e) => change(e.target.value)}
              onKeyDown={keyDown}
            />
            <span className="memo-panel__count">
              {lengthOf(text).toLocaleString()}/{MAX_LENGTH.toLocaleString()}
            </span>
          </div>
          <div className="memo-panel__bar">
            {tooLong && <span className="memo-panel__notice">{MSG_TOO_LONG}</span>}
            <div className="memo-panel__buttons">
              <Button variant="secondary" disabled={saving} onClick={() => (dirty ? setConfirm('discard') : stopEditing())}>
                취소
              </Button>
              <Button disabled={!dirty} loading={saving} loadingText="저장 중..." onClick={() => void complete()}>
                완료
              </Button>
            </div>
          </div>
        </>
      ) : !memo ? (
        !canEdit && <p className="memo-panel__notice">{MSG_NO_PERMISSION}</p>
      ) : (
        memo && (
          <>
            <div className="memo-panel__read">
              <span className="memo-note__icon" aria-hidden="true">
                ✎
              </span>
              <p className="memo-panel__content">{memo.content}</p>
            </div>
            <div className="memo-panel__bar">
              <span className="memo-panel__meta">
                최종 수정 {memo.updatedByNickname ?? MSG_WITHDRAWN} · {formatRecordedAt(memo.updatedAt)}
              </span>
              {canEdit && (
                <div className="memo-panel__buttons">
                  <Button
                    variant="secondary"
                    onClick={() => {
                      setBaseVersion(memo.version);
                      setEditing(true);
                    }}
                  >
                    수정
                  </Button>
                  <Button variant="secondary" onClick={() => setConfirm('delete')}>
                    삭제
                  </Button>
                </div>
              )}
            </div>
          </>
        )
      )}

      <ConfirmDialog
        open={confirm === 'discard'}
        message={MSG_DISCARD}
        onConfirm={() => {
          setConfirm(null);
          stopEditing();
        }}
        onCancel={() => setConfirm(null)}
      />
      <ConfirmDialog
        open={confirm === 'delete'}
        message={MSG_DELETE}
        confirmLabel="삭제"
        confirmLoading={saving}
        confirmLoadingText="삭제 중..."
        onConfirm={() => void remove()}
        onCancel={() => setConfirm(null)}
      />
    </div>
  );
}
