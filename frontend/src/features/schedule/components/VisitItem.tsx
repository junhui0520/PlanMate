/*
 * 시간표의 방문 일정 한 개 (SCH-01-01 항목 표시, SCH-02-01 [...] > [삭제]).
 * - 순서 번호(= 지도 핀 번호), 고정이면 번호 왼쪽 위 압정(마우스를 올리면 '날짜 고정'·'시간 고정')
 * - 장소명, 그 아래 "오전 10:00~오전 11:30 · 90분" (12/04 B: Figma B-04대로 카테고리는 뺌, 정의서 SCH-01-01 수정 예정)
 * - 메모가 있으면 채운 메모 아이콘 + 카드 바깥 아래 "메모: 첫 줄" 미리보기(최대 1줄, Figma B-04)
 * - 오른쪽 [...] 메뉴: [수정] [삭제] (소유자·편집 참여자만). 고정 항목은 [삭제]를 누를 수 없음
 * - 카드를 누르면 지도에서 그 핀을 강조, 지도에서 핀을 누르면 이 카드가 테두리 강조
 * - 고정 압정을 누르면 "고정을 해제할까요?" (소유자·편집 참여자, SCH-04-02)
 * - 경고(겹침·이동시간·활동시간·자정)가 있으면 카드를 구별되게 표시, 마우스를 올리면 내용 (SCH-04-01, 개수 없음)
 * - 왼쪽 손잡이(가로줄 3개)를 끌어 같은 날 안에서 순서 변경 (SCH-03-01, 시간 고정 항목은 손잡이 비활성)
 * - 메모 아이콘을 누르면 카드 바로 아래로 메모 영역이 펼쳐짐 (SCH-05-01). 메모가 없는데 조회 참여자가 누르면 권한 안내
 */
import { useEffect, useRef, useState } from 'react';
import type { DragEvent, ReactNode } from 'react';
import { formatTime } from '../../../shared/utils/date';
import { endTimeOf } from '../api/scheduleApi';
import type { VisitItem as Visit, VisitWarning } from '../api/scheduleApi';
import { WarnBadge } from './WarnBadge';

// 안내 문구 (기능정의서 SCH-02-01·SCH-04-02 그대로)
const MSG_PINNED_DELETE = '고정을 해제한 뒤 삭제할 수 있어요.';
const PIN_LABEL = { DATE: '날짜 고정', TIME: '시간 고정' } as const;
const MSG_TIME_PINNED_DRAG = '시간이 고정된 일정은 옮길 수 없어요.'; // SCH-03-01

export interface VisitItemProps {
  visit: Visit;
  order: number; // 시간표 순서 번호 (지도 핀 번호와 같음)
  placeName: string | null; // 구글 장소는 받아 온 이름. 받는 중이면 null
  placeFailed: boolean; // 구글 장소 이름을 받아 오지 못함
  canEdit: boolean;
  highlighted: boolean;
  changed: boolean; // 바뀐 항목 점 (COL-06-01)
  deleting: boolean;
  warnings: VisitWarning[]; // SCH-04-01 경고 (없으면 빈 목록)
  onSelect: () => void; // 카드 이름·시간을 누름 -> 지도 핀만 강조
  onOpenDetail: () => void; // [상세정보] -> 장소 상세 (PLC-02-01)
  onEdit: () => void;
  onUnpin: () => void;
  onDelete: () => void;
  // SCH-03-01 드래그 (소유자·편집 참여자만)
  dragging: boolean; // 끄는 중인 항목: 반투명
  dropLine: 'before' | 'after' | null; // 놓일 자리 선
  onDragStart: (e: DragEvent) => void;
  onDragEnd: () => void;
  onDragOver: (e: DragEvent<HTMLLIElement>) => void;
  onDrop: (e: DragEvent<HTMLLIElement>) => void;
  // SCH-05-01 메모
  memoOpen: boolean;
  onToggleMemo: () => void;
  memoPanel: ReactNode; // 펼쳤을 때 카드 아래에 보일 메모 영역
}

export function VisitItem({
  visit,
  order,
  placeName,
  placeFailed,
  canEdit,
  highlighted,
  changed,
  deleting,
  warnings,
  onSelect,
  onOpenDetail,
  onEdit,
  onUnpin,
  onDelete,
  dragging,
  dropLine,
  onDragStart,
  onDragEnd,
  onDragOver,
  onDrop,
  memoOpen,
  onToggleMemo,
  memoPanel,
}: VisitItemProps) {
  const itemRef = useRef<HTMLLIElement>(null);
  const [menuOpen, setMenuOpen] = useState(false);
  const menuRef = useRef<HTMLDivElement>(null);
  const pinned = visit.pinType !== 'NONE';
  const memoFirstLine = visit.memo?.content.split('\n').find((line) => line.trim() !== '') ?? null;

  // 지도에서 핀을 눌러 강조되면 이 카드가 보이게 스크롤
  useEffect(() => {
    if (highlighted) itemRef.current?.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
  }, [highlighted]);

  // [...] 메뉴: 바깥을 누르거나 Esc면 닫는다. 다른 카드의 [...]를 눌러도 바깥이라 먼저 열린 메뉴가 닫혀, 메뉴는 한 번에 하나만 열린다
  useEffect(() => {
    if (!menuOpen) return;
    const onPointerDown = (event: MouseEvent) => {
      if (!menuRef.current?.contains(event.target as Node)) setMenuOpen(false);
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') setMenuOpen(false);
    };
    document.addEventListener('mousedown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      document.removeEventListener('mousedown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [menuOpen]);

  return (
    <>
      <li
        ref={itemRef}
        className={[
          'visit-item',
          highlighted ? 'is-highlighted' : '',
          memoOpen ? 'is-memo-open' : '', // 디자인2 B-04: 메모를 펼친 카드는 강조 테두리
          warnings.length > 0 ? 'has-warning' : '',
          dragging ? 'is-dragging' : '',
          dropLine ? `drop-${dropLine}` : '',
        ]
          .filter(Boolean)
          .join(' ')}
        title={warnings.length > 0 ? warnings.map((w) => w.message).join('\n') : undefined}
        onDragOver={onDragOver}
        onDrop={onDrop}
      >
        {/* COL-06-01 바뀐 항목 점: 다른 참여자가 바꿨고 내가 아직 알림을 안 읽음. 카드 오른쪽 위 테두리에 걸치게 */}
        {changed && <span className="changed-dot" role="img" aria-label="다른 참여자가 바꾼 항목" />}
        {warnings.length > 0 && <WarnBadge size={18} />}
        {canEdit && (
          // 손잡이를 끌면 카드 전체가 따라온다. 시간 고정 항목은 끌 수 없음
          <span
            className={visit.pinType === 'TIME' ? 'visit-item__handle is-disabled' : 'visit-item__handle'}
            draggable={visit.pinType !== 'TIME'}
            title={visit.pinType === 'TIME' ? MSG_TIME_PINNED_DRAG : '끌어서 순서 바꾸기'}
            aria-label={visit.pinType === 'TIME' ? MSG_TIME_PINNED_DRAG : '끌어서 순서 바꾸기'}
            role="img"
            onDragStart={(e) => {
              if (itemRef.current) e.dataTransfer.setDragImage(itemRef.current, 16, 16);
              onDragStart(e);
            }}
            onDragEnd={onDragEnd}
          >
            <HandleIcon />
          </span>
        )}
        <div className="visit-item__order">
          <span className="visit-item__number">{order}</span>
          {pinned &&
            (canEdit ? (
              // 누르면 "고정을 해제할까요?"
              <button
                type="button"
                className="visit-item__pin"
                data-label={PIN_LABEL[visit.pinType as 'DATE' | 'TIME']}
                aria-label={`${PIN_LABEL[visit.pinType as 'DATE' | 'TIME']} 해제`}
                onClick={onUnpin}
              >
                <PinIcon />
              </button>
            ) : (
              <span
                className="visit-item__pin"
                data-label={PIN_LABEL[visit.pinType as 'DATE' | 'TIME']}
                role="img"
                aria-label={PIN_LABEL[visit.pinType as 'DATE' | 'TIME']}
              >
                <PinIcon />
              </span>
            ))}
        </div>

        <div className="visit-item__main" onClick={onSelect}>
          {/* 시간 줄 바로 옆 [상세정보] 글씨 버튼: 이것만 장소 상세를 연다 (12/08 C 요청) */}
          <div className="visit-item__time-row">
            <p className="visit-item__time">
              {formatTime(visit.startTime)}~{formatTime(endTimeOf(visit.startTime, visit.stayMinutes))} ·{' '}
              {visit.stayMinutes}분
            </p>
            <button
              type="button"
              className="visit-item__detail"
              onClick={(e) => {
                e.stopPropagation();
                onOpenDetail();
              }}
            >
              상세정보
            </button>
          </div>
          <p className="visit-item__name">
            {placeName ?? (placeFailed ? '장소 정보를 불러오지 못했어요.' : <span className="visit-item__name--loading" aria-label="장소 정보를 불러오는 중" />)}
          </p>
        </div>

        <div className="visit-item__side">
          {/* 메모 버튼 ✎: 회색 = 메모 없음, 보조 파랑 = 메모 있음·펼침 (디자인2 B-03·B-04). 누르면 카드 아래로 펼침 */}
          <button
            type="button"
            className={visit.memo || memoOpen ? 'visit-item__memo-icon has-memo' : 'visit-item__memo-icon'}
            aria-label={visit.memo ? '메모 보기' : '메모 쓰기'}
            aria-expanded={memoOpen}
            onClick={onToggleMemo}
          >
            <span aria-hidden="true">✎</span>
          </button>

          {canEdit && (
            <div ref={menuRef} className="visit-item__menu">
              <button
                type="button"
                className="visit-item__menu-button"
                aria-label="일정 메뉴"
                aria-expanded={menuOpen}
                onClick={() => setMenuOpen((open) => !open)}
              >
                <DotsIcon />
              </button>
              {menuOpen && (
                <ul className="visit-item__menu-list" role="menu">
                  {/* SCH-04-01 [수정] 창 */}
                  <li role="none">
                    <button
                      type="button"
                      role="menuitem"
                      onClick={() => {
                        setMenuOpen(false);
                        onEdit();
                      }}
                    >
                      수정
                    </button>
                  </li>
                  <li role="none">
                    <button
                      type="button"
                      role="menuitem"
                      disabled={pinned || deleting}
                      title={pinned ? MSG_PINNED_DELETE : undefined}
                      onClick={() => {
                        setMenuOpen(false);
                        onDelete();
                      }}
                    >
                      {deleting ? '삭제 중...' : '삭제'}
                    </button>
                  </li>
                  {pinned && <li className="visit-item__menu-note">{MSG_PINNED_DELETE}</li>}
                </ul>
              )}
            </div>
          )}
        </div>
      </li>
      {/* 카드 바로 아래 연파랑 쪽지: 펼친 메모 영역, 접혀 있으면 "✎ 메모: 첫 줄" (디자인2 B-04) */}
      {(memoOpen || memoFirstLine) && (
        <li className="visit-item__below">
          {memoOpen ? (
            memoPanel
          ) : (
            <p className="visit-item__memo-preview">
              <span className="memo-note__icon" aria-hidden="true">
                ✎
              </span>
              <span className="visit-item__memo-text">메모: {memoFirstLine}</span>
            </p>
          )}
        </li>
      )}
    </>
  );
}

// 드래그 손잡이 (가로줄 3개 "≡", Figma B-04)
function HandleIcon() {
  return (
    <svg width="14" height="14" viewBox="0 0 14 14" aria-hidden="true">
      {[3, 7, 11].map((y) => (
        <rect key={y} x="1" y={y - 0.6} width="12" height="1.2" rx="0.6" fill="currentColor" />
      ))}
    </svg>
  );
}

// 고정 압정 아이콘 (번호 동그라미 왼쪽 위에 걸침, 머리는 왼쪽 위·바늘은 동그라미 쪽, 글자 없음)
function PinIcon() {
  return (
    <svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true">
      <path d="M10 1.5 14.5 6l-2 .8-2.6 2.6.2 3.3-1.4 1.4-2.6-2.6L2.5 15 1 13.5l3.6-3.6L2 7.3l1.4-1.4 3.3.2 2.6-2.6Z"
        fill="currentColor" />
    </svg>
  );
}

// [...] 아이콘 (점 3개)
function DotsIcon() {
  return (
    <svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true">
      <circle cx="3.5" cy="8" r="1.3" fill="currentColor" />
      <circle cx="8" cy="8" r="1.3" fill="currentColor" />
      <circle cx="12.5" cy="8" r="1.3" fill="currentColor" />
    </svg>
  );
}
