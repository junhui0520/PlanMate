/*
 * 내 여행 카드 한 장 (TRP-02-01, 디자인2 B-01 카드 I안).
 * - 위: 영문 도시명 크게("TOKYO") + "도쿄 · 일본" ........ 날짜 알약(D-n / 여행 중, 지난 여행은 없음) + "현지 시간 UTC+9"
 * - 가운데: 제목, 기간
 * - 아래: "4명" ........ 공개 상태(소유자만, "공개"/"비공개", PUB-02-03) · 내 역할
 * 카드를 누르면 여행 화면(/trips/:tripId, TRP-02-02), "공개"를 누르면 공개 상세(/community/:postId, PUB-04-01)로 간다.
 * 링크 안에 링크를 넣을 수 없어서, 카드 전체를 덮는 여행 링크(제목) 위에 "공개" 링크를 따로 올린다.
 * 제목은 글자 그대로 표시한다(React가 HTML로 해석하지 않음, TRP-01-01 XSS 방지).
 */
import { Link } from 'react-router';
import { formatPeriod, todayIn } from '../../../shared/utils/date';
import { formatUtcOffset } from '../api/tripApi';
import type { TripListResponse, TripRole } from '../api/tripApi';
import { countryName } from '../utils/country';
import { tripBadge } from '../utils/tripBadge';
import './TripCard.css';

// 내 역할 글자 (TRP-02-01 '내 역할 배지(소유자·편집·조회)')
const ROLE_LABELS: Record<TripRole, string> = {
  OWNER: '소유자',
  EDITOR: '편집',
  VIEWER: '조회',
};

export interface TripCardProps {
  trip: TripListResponse;
}

export function TripCard({ trip }: TripCardProps) {
  const badge = tripBadge(trip.startDate, trip.endDate, todayIn(trip.timezone));
  return (
    <div className="trip-card">
      <div className="trip-card__top">
        <div className="trip-card__city">
          <span className="trip-card__city-en">{trip.cityNameEn.toUpperCase()}</span>
          <span className="trip-card__city-ko">
            {trip.cityName} · {countryName(trip.countryCode)}
          </span>
        </div>
        <div className="trip-card__time">
          {badge && <span className={`trip-card__pill trip-card__pill--${badge.tone}`}>{badge.label}</span>}
          <span className="trip-card__offset">현지 시간 {formatUtcOffset(trip.utcOffset)}</span>
        </div>
      </div>
      {/* 제목이 카드 전체를 덮는 링크 (CSS ::after) */}
      <Link to={`/trips/${trip.tripId}`} className="trip-card__title">
        {trip.title}
      </Link>
      <span className="trip-card__period">{formatPeriod(trip.startDate, trip.endDate)}</span>
      <div className="trip-card__bottom">
        <span className="trip-card__people">{trip.peopleCount}명</span>
        <ShareLabel trip={trip} />
        <span className="trip-card__role">{ROLE_LABELS[trip.myRole]}</span>
      </div>
    </div>
  );
}

// PUB-02-03 공개 상태 작은 글씨. 색으로 나누지 않고 글자로만(11/02 결정). 소유자 카드가 아니면(null) 표시 안 함
function ShareLabel({ trip }: TripCardProps) {
  if (trip.shareStatus === null) return null;
  if (trip.shareStatus === 'PUBLIC' && trip.publicPostId !== null) {
    return (
      <Link to={`/community/${trip.publicPostId}`} className="trip-card__share trip-card__share--link">
        공개
      </Link>
    );
  }
  return <span className="trip-card__share">비공개</span>;
}
