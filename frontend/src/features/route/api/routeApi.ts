/*
 * 경로 서버 호출과 구간 응답 모양 (RTE-02). 약속: 서버 RouteSegmentResponse (backend route/dto)
 * B 시간표·D 공개 화면은 서버에서 받은 구간을 이 모양으로 읽고, 지도에는 toMapSegment로 바꿔 MapView에 넘긴다.
 *
 * [다시 조회]·교통비 서버 호출 함수는 만들 때 여기에 더한다.
 */
import { formatDistance } from '../../place/api/placeApi';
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

// ===== 구간 이동 정보 글자 (RTE-02-02). B 시간표·D 공개 화면이 같은 글자를 쓴다 =====

/** 이동수단 이름 */
export const TRAVEL_MODE_LABEL: Record<SegmentTravelMode, string> = {
  TRANSIT_WALK: '대중교통',
  CAR: '자동차',
  WALK: '도보',
};

/** 출처 이름 ("경로 정보: Google"처럼 제공자만) */
export const ROUTE_SOURCE_LABEL: Record<NonNullable<RouteSegmentInfo['source']>, string> = {
  KAKAO: '카카오맵',
  KAKAO_MOBILITY: '카카오모빌리티',
  GOOGLE: 'Google',
};

/** 기능정의서 문구 */
export const SEGMENT_TEXT_UNKNOWN = '이동시간 미확인';
export const SEGMENT_TEXT_CHECKING = '경로 확인 중...';

/** 이동시간이 확인된 구간인지 (이동시간 0분·음수는 확인으로 보지 않음) */
export function isConfirmed(segment: RouteSegmentInfo): boolean {
  return segment.status === 'CONFIRMED' && segment.durationMin !== null && segment.durationMin > 0;
}

/** '(예상)' 표시: 대중교통인데 출발 시각을 넣어 조회하지 못한 구간 (국내 대중교통은 항상 예상) */
export function isExpected(segment: RouteSegmentInfo): boolean {
  return segment.travelMode === 'TRANSIT_WALK' && segment.departTimeApplied !== true;
}

/**
 * 구간 한 줄 (RTE-02-02 화면 표시).
 * "대중교통 25분(예상) · 3.2km" / "자동차 15분 · 6.0km" / "도보 8분 · 650m" / "경로 확인 중..." / "이동시간 미확인"
 */
export function segmentLineText(segment: RouteSegmentInfo): string {
  if (segment.status === 'CHECKING') return SEGMENT_TEXT_CHECKING;
  if (!isConfirmed(segment)) return SEGMENT_TEXT_UNKNOWN; // 0분으로 표시하지 않음
  const mode = segment.travelMode ? TRAVEL_MODE_LABEL[segment.travelMode] : '';
  const time = `${mode} ${segment.durationMin}분${isExpected(segment) ? '(예상)' : ''}`.trim();
  return segment.distanceM !== null && segment.distanceM >= 0 ? `${time} · ${formatDistance(segment.distanceM)}` : time;
}

/**
 * 시간표 목록 맨 아래 출처 한 줄 (RTE-02-02·SCH-01-01). 확인된 구간의 출처만, 처음 나온 순서대로.
 * 예: "경로 정보: 카카오맵, 카카오모빌리티" / "경로 정보: Google". 확인된 구간이 없으면 null
 */
export function routeSourceText(segments: RouteSegmentInfo[]): string | null {
  const names: string[] = [];
  for (const segment of segments) {
    if (!isConfirmed(segment) || !segment.source) continue;
    const name = ROUTE_SOURCE_LABEL[segment.source];
    if (name && !names.includes(name)) names.push(name);
  }
  return names.length > 0 ? `경로 정보: ${names.join(', ')}` : null;
}

