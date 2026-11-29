/*
 * 내 여행 카드 한 장 (TRP-02-01, Figma B-01).
 * 첫 줄: 제목 + 오른쪽 끝 인원 "4명"
 * 아래 줄: 도시 · 기간 + 내 역할 배지 + "여행 중" 배지
 * 누르면 여행 화면(/trips/:tripId, TRP-02-02)으로 이동한다.
 * 제목은 글자 그대로 표시한다(React가 HTML로 해석하지 않음, TRP-01-01 XSS 방지).
 */
import { Link } from 'react-router';
import { formatPeriod } from '../../../shared/utils/date';
import type { TripListResponse, TripRole } from '../api/tripApi';
import './TripCard.css';

// 내 역할 배지 글자 (TRP-02-01 '내 역할 배지(소유자·편집·조회)')
const ROLE_LABELS: Record<TripRole, string> = {
  OWNER: '소유자',
  EDITOR: '편집',
  VIEWER: '조회',
};

export interface TripCardProps {
  trip: TripListResponse;
}

export function TripCard({ trip }: TripCardProps) {
  return (
    <Link to={`/trips/${trip.tripId}`} className="trip-card">
      <div className="trip-card__row">
        <span className="trip-card__title">{trip.title}</span>
        {/* TODO(D): 소유자에게만 제목 옆 "공개"/"비공개" (PUB-02-03). 받을 값은 D와 정한 뒤 추가 */}
        <span className="trip-card__people">{trip.peopleCount}명</span>
      </div>
      <div className="trip-card__row trip-card__row--sub">
        <span>
          {trip.cityName} · {formatPeriod(trip.startDate, trip.endDate)}
        </span>
        <span className="trip-card__badge">{ROLE_LABELS[trip.myRole]}</span>
        {trip.traveling && <span className="trip-card__badge trip-card__badge--strong">여행 중</span>}
      </div>
    </Link>
  );
}