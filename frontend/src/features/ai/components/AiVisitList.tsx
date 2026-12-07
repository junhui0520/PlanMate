/*
 * AI 미리보기·비교의 시간표 카드 목록 (읽기 전용). 카드 모양은 B 시간표 카드(SCH-01-01)를 따라 간단히 만들었다(확정 필요).
 * - 카드: 순서 번호(= 지도 핀 번호), 장소명, "오전 10:00~오전 11:30 · 카테고리 · 90분" (디자인2 C-10)
 * - 미리보기: 고정 항목만 '고정' 표시. 비교 화면만 '새 장소'·'시간 변경'(파란 테두리)·'빠짐'(흐리게) 표시 (AIT-05-01 v37)
 * - 미확인 정보: '영업시간 미확인', 이동시간 미확인은 '추정' 값과 함께 (AIT-05-01)
 * - 카드를 누르면 지도에서 그 핀 강조
 */
import { formatTime } from '../../../shared/utils/date';
import { PLACE_CATEGORY_LABEL } from '../../place/api/placeApi';
import { endTimeOf } from '../../schedule/api/scheduleApi';
import { AI_TEXT } from '../api/aiApi';
import type { AiVisitRow } from '../api/aiApi';

export interface AiVisitListProps {
  rows: AiVisitRow[];
  highlightedKey?: string | null;
  onSelect?: (key: string) => void;
}

export function AiVisitList({ rows, highlightedKey, onSelect }: AiVisitListProps) {
  if (rows.length === 0) return <p className="ai-visits__empty">{AI_TEXT.emptyDay}</p>;
  return (
    <ol className="ai-visits">
      {rows.map((row) => (
        <li key={row.key} className="ai-visits__row">
          {row.travelText && (
            <p className={`ai-visits__travel${row.travelUnknown ? ' ai-visits__travel--unknown' : ''}`}>
              <span className="ai-visits__travel-line" aria-hidden="true">
                ┊
              </span>
              {row.travelText}
            </p>
          )}
          <button
            type="button"
            className={`ai-visits__card${row.key === highlightedKey ? ' is-highlighted' : ''}${
              row.change === 'NEW' || row.change === 'TIME' ? ' is-changed' : ''
            }${row.change === 'REMOVED' ? ' is-removed' : ''}`}
            onClick={() => onSelect?.(row.key)}
          >
            <span className="ai-visits__number">{row.order}</span>
            {/* 디자인2 C-10: 장소명 위, "시간 · 머무는 시간" 아래, 표시(고정 등)는 오른쪽 */}
            <span className="ai-visits__main">
              <span className="ai-visits__name">
                {row.placeName ?? (row.placeFailed ? AI_TEXT.placeFailed : <span className="ai-visits__name--loading" aria-label="장소 정보를 불러오는 중" />)}
              </span>
              <span className="ai-visits__sub">
                {formatTime(row.startTime)}~{formatTime(endTimeOf(row.startTime, row.stayMinutes))} ·{' '}
                {row.category ? `${PLACE_CATEGORY_LABEL[row.category]} · ` : ''}
                {row.stayMinutes}분
              </span>
            </span>
            {(row.pinned || row.hoursUnknown || row.change) && (
              <span className="ai-visits__tags">
                {row.change === 'NEW' && <span className="ai-visits__tag ai-visits__tag--new">{AI_TEXT.newPlace}</span>}
                {row.change === 'TIME' && <span className="ai-visits__tag ai-visits__tag--time">{AI_TEXT.timeChanged}</span>}
                {row.change === 'REMOVED' && <span className="ai-visits__tag ai-visits__tag--removed">{AI_TEXT.removed}</span>}
                {row.pinned && <span className="ai-visits__tag ai-visits__tag--pin">{AI_TEXT.pinned}</span>}
                {row.hoursUnknown && <span className="ai-visits__tag">{AI_TEXT.hoursUnknown}</span>}
              </span>
            )}
          </button>
        </li>
      ))}
    </ol>
  );
}
