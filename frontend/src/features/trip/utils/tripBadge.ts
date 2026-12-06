import { countDays } from '../../../shared/utils/date';

/**
 * 여행 머리·카드의 날짜 알약 (디자인2 B-01·B-03).
 * - 시작 전: "D-8" (파랑)
 * - 여행 중(시작일 <= 현지 오늘 <= 종료일): "여행 중" (보조 파랑)
 * - 지난 여행: 알약 없음(null)
 * today는 여행 도시 현지 날짜 "YYYY-MM-DD" (todayIn(timezone)).
 */
export type TripBadge = { label: string; tone: 'upcoming' | 'traveling' };

export function tripBadge(startDate: string, endDate: string, today: string): TripBadge | null {
  if (today < startDate) {
    // countDays는 양 끝을 포함해 세므로 1을 뺀다 (내일 출발이면 D-1)
    return { label: `D-${countDays(today, startDate) - 1}`, tone: 'upcoming' };
  }
  if (today <= endDate) return { label: '여행 중', tone: 'traveling' };
  return null;
}
