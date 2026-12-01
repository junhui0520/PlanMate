/*
 * 일차 선택 탭 (SCH-01-01, Figma B-03).
 * "1일차 11.20(금)" 형식. 여행 화면 안이라 올해면 연도 없이, 올해가 아니면 연도까지(formatDateShort).
 * 날짜가 많아 한 줄을 넘으면 좌우로 스크롤한다.
 * 경고가 있는 날짜 탭은 구별되게 표시(점선 테두리, 경고 개수는 표시하지 않음, SCH-04-01)
 */
import { formatDateShort } from '../../../shared/utils/date';
import type { TripDay } from '../../trip/api/tripApi';
import './DayTabs.css';

export interface DayTabsProps {
  days: TripDay[];
  selectedDayNo: number;
  onSelect: (dayNo: number) => void;
  warningDayNos?: Set<number>; // 경고가 있는 일차
}

export function DayTabs({ days, selectedDayNo, onSelect, warningDayNos }: DayTabsProps) {
  return (
    <div className="day-tabs" role="tablist" aria-label="일차">
      {days.map((day) => {
        const selected = day.dayNo === selectedDayNo;
        return (
          <button
            key={day.dayNo}
            type="button"
            role="tab"
            aria-selected={selected}
            className={['day-tabs__tab', selected ? 'is-active' : '', warningDayNos?.has(day.dayNo) ? 'has-warning' : '']
              .filter(Boolean)
              .join(' ')}
            onClick={() => onSelect(day.dayNo)}
          >
            {day.dayNo}일차 {formatDateShort(day.dayDate)}
          </button>
        );
      })}
    </div>
  );
}