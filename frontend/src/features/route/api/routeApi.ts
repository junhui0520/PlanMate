/*
 * 경로 서버 호출과 구간 응답 모양 (RTE-02). 약속: 서버 RouteSegmentResponse (backend route/dto)
 * B 시간표·D 공개 화면은 서버에서 받은 구간을 이 모양으로 읽고, 지도에는 toMapSegment로 바꿔 MapView에 넘긴다.
 *
 * [다시 조회]·교통비 서버 호출 함수는 만들 때 여기에 더한다.
 */
import type { MapSegment, SegmentStatus, SegmentTravelMode } from '../../place/components/MapView';

/** 서버 구간 상태: 확인 / 미확인(0분 아님) / 경로 확인 중 */
export type RouteSegmentStatus = 'CONFIRMED' | 'UNKNOWN' | 'CHECKING';

/** 서버 공통 구간 형식 (RouteSegmentResponse). 미확인이면 이동시간·거리·경로·요금이 비어 있다 */
export interface RouteSegmentInfo {
  fromVisitId: number;
  toVisitId: number;
  provider: 'KAKAO' | 'GOOGLE' | null;
  fromPlaceId: string | null;
  toPlaceId: string | null;
  travelMode: SegmentTravelMode | null; // 직선 700m 이하는 WALK
  status: RouteSegmentStatus;
  durationMin: number | null;
  distanceM: number | null;
  path: { lat: number; lng: number }[] | null; // 경로 좌표. 없으면 빈 목록
  transitSummary: string | null; // "버스 76 → 지하철 신분당선 · 환승 1회"
  fareAmount: number | null; // null = 요금 미확인 (공개 화면은 항상 null)
  fareCurrency: string | null;
  fareBasis: 'PER_PERSON' | 'PER_VEHICLE' | null;
  source: 'KAKAO' | 'KAKAO_MOBILITY' | 'GOOGLE' | null; // 출처 표시 "경로 정보: Google" 등
  fetchedAt: string | null;
  departTimeApplied: boolean | null; // false면 '(예상)'
}

const STATUS_FOR_MAP: Record<RouteSegmentStatus, SegmentStatus> = {
  CONFIRMED: 'CONFIRMED',
  UNKNOWN: 'UNCONFIRMED',
  CHECKING: 'LOADING',
};

/**
 * 서버 구간 하나 -> 지도 경로선 구간 (PLC-03-03).
 * 지도 핀 id가 방문 항목 ID와 같아야 선이 이어진다(B 시간표 핀 id = VISIT_ID).
 *
 * @param day 이 구간의 일차 (서버 응답에는 없어서 부르는 쪽이 넣는다)
 */
export function toMapSegment(segment: RouteSegmentInfo, day: number): MapSegment {
  const path = (segment.path ?? [])
    .map((point) => [Number(point.lat), Number(point.lng)] as [number, number])
    .filter(([lat, lng]) => Number.isFinite(lat) && Number.isFinite(lng));
  return {
    fromId: segment.fromVisitId,
    toId: segment.toVisitId,
    day,
    status: STATUS_FOR_MAP[segment.status] ?? 'UNCONFIRMED',
    travelMode: segment.travelMode ?? 'WALK',
    path: path.length >= 2 ? path : null,
  };
}
