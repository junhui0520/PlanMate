/*
 * 시간표의 방문 일정 한 개 (SCH-01-01 항목 표시, SCH-02-01 [...] > [삭제]).
 * - 순서 번호(= 지도 핀 번호), 고정이면 번호 왼쪽 위 압정(마우스를 올리면 '날짜 고정'·'시간 고정')
 * - "오전 10:00~오전 11:30", 장소명, 카테고리 · 체류시간 "90분"
 * - 메모가 있으면 채운 메모 아이콘 + 카드 아래 첫 줄 미리보기(최대 1줄)
 * - 오른쪽 [...] 메뉴: [수정] [삭제] (소유자·편집 참여자만). 고정 항목은 [삭제]를 누를 수 없음
 * - 카드를 누르면 지도에서 그 핀을 강조, 지도에서 핀을 누르면 이 카드가 테두리 강조
 * - 고정 압정을 누르면 "고정을 해제할까요?" (소유자·편집 참여자, SCH-04-02)
 * - 경고(겹침·이동시간·활동시간·자정)가 있으면 카드를 구별되게 표시, 마우스를 올리면 내용 (SCH-04-01, 개수 없음)
 * TODO(B, 다음 PR): 드래그 순서 변경(SCH-03-01), 메모 펼치기(SCH-05-01)
 */
import { useEffect, useRef, useState } from 'react';
import { formatTime } from '../../../shared/utils/date';
import { PLACE_CATEGORY_LABEL } from '../../place/api/placeApi';
import { endTimeOf } from '../api/scheduleApi';
import type { VisitItem as Visit, VisitWarning } from '../api/scheduleApi';
import type { PlaceCategory } from '../../place/api/placeApi';

// 안내 문구 (기능정의서 SCH-02-01·SCH-04-02 그대로)
const MSG_PINNED_DELETE = '고정을 해제한 뒤 삭제할 수 있어요.';
const PIN_LABEL = { DATE: '날짜 고정', TIME: '시간 고정' } as const;

export interface VisitItemProps {
  visit: Visit;
  order: number; // 시간표 순서 번호 (지도 핀 번호와 같음)
  placeName: string | null; // 구글 장소는 받아 온 이름. 받는 중이면 null
  placeCategory: PlaceCategory | null; // 구글 장소는 받아 온 카테고리
  placeFailed: boolean; // 구글 장소 이름을 받아 오지 못함
  canEdit: boolean;
  highlighted: boolean;
  deleting: boolean;
  warnings: VisitWarning[]; // SCH-04-01 경고 (없으면 빈 목록)
  onSelect: () => void;
  onEdit: () => void;
  onUnpin: () => void;
  onDelete: () => void;
}

export function VisitItem({
  visit,
  order,
  placeName,
  placeCategory,
  placeFailed,
  canEdit,
  highlighted,
  deleting,
  warnings,
  onSelect,
  onEdit,
  onUnpin,
  onDelete,
}: VisitItemProps) {
  const itemRef = useRef<HTMLLIElement>(null);
  const [menuOpen, setMenuOpen] = useState(false);
  const pinned = visit.pinType !== 'NONE';
  const memoFirstLine = visit.memo?.content.split('\n').find((line) => line.trim() !== '') ?? null;

  // 지도에서 핀을 눌러 강조되면 이 카드가 보이게 스크롤
  useEffect(() => {
    if (highlighted) itemRef.current?.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
  }, [highlighted]);

  return (
    <li
      ref={itemRef}
      className={['visit-item', highlighted ? 'is-highlighted' : '', warnings.length > 0 ? 'has-warning' : '']
        .filter(Boolean)
        .join(' ')}
      title={warnings.length > 0 ? warnings.map((w) => w.message).join('\n') : undefined}
    >
      <div className="visit-item__order">
        <span className="visit-item__number">{order}</span>
        {pinned &&
          (canEdit ? (
            // 누르면 "고정을 해제할까요?"
            <button
              type="button"
              className="visit-item__pin"
              title={PIN_LABEL[visit.pinType as 'DATE' | 'TIME']}
              aria-label={`${PIN_LABEL[visit.pinType as 'DATE' | 'TIME']} 해제`}
              onClick={onUnpin}
            >
              <PinIcon />
            </button>
          ) : (
            <span
              className="visit-item__pin"
              title={PIN_LABEL[visit.pinType as 'DATE' | 'TIME']}
              role="img"
              aria-label={PIN_LABEL[visit.pinType as 'DATE' | 'TIME']}
            >
              <PinIcon />
            </span>
          ))}
      </div>

      <div className="visit-item__main" onClick={onSelect}>
        <p className="visit-item__time">
          {formatTime(visit.startTime)}~{formatTime(endTimeOf(visit.startTime, visit.stayMinutes))}
        </p>
        <p className="visit-item__name">
          {placeName ?? (placeFailed ? '장소 정보를 불러오지 못했어요.' : <span className="visit-item__name--loading" aria-label="장소 정보를 불러오는 중" />)}
        </p>
        <p className="visit-item__sub">
          {placeCategory && `${PLACE_CATEGORY_LABEL[placeCategory]} · `}
          {visit.stayMinutes}분
        </p>
        {memoFirstLine && <p className="visit-item__memo-preview">{memoFirstLine}</p>}
      </div>

      <div className="visit-item__side">
        {/* 메모 아이콘: 채움 = 메모 있음. 펼치기(SCH-05-01)는 다음 PR */}
        <span className="visit-item__memo-icon" role="img" aria-label={visit.memo ? '메모 있음' : '메모 없음'}>
          <MemoIcon filled={visit.memo !== null} />
        </span>

        {canEdit && (
          <div className="visit-item__menu">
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
  );
}

// 고정 압정 아이콘 (번호 왼쪽 위, 글자 없음)
function PinIcon() {
  return (
    <svg width="12" height="12" viewBox="0 0 16 16" aria-hidden="true">
      <path d="M10 1.5 14.5 6l-2 .8-2.6 2.6.2 3.3-1.4 1.4-2.6-2.6L2.5 15 1 13.5l3.6-3.6L2 7.3l1.4-1.4 3.3.2 2.6-2.6Z"
        fill="currentColor" />
    </svg>
  );
}

// 메모 아이콘: 빈 아이콘 = 메모 없음, 채운 아이콘 = 메모 있음
function MemoIcon({ filled }: { filled: boolean }) {
  return (
    <svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true">
      <path d="M3 2.5h10v8l-3 3H3Z" fill={filled ? 'currentColor' : 'none'} stroke="currentColor" strokeWidth="1.3"
        strokeLinejoin="round" />
      <path d="M5.5 6h5M5.5 8.5h3" stroke={filled ? 'var(--color-bg)' : 'currentColor'} strokeWidth="1.2"
        strokeLinecap="round" />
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
