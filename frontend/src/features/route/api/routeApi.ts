/*
 * 경로 서버 호출과 구간 응답 모양 (RTE-02). 약속: 서버 RouteSegmentResponse (backend route/dto)
 * B 시간표·D 공개 화면은 서버에서 받은 구간을 이 모양으로 읽고, 지도에는 toMapSegment로 바꿔 MapView에 넘긴다.
 * 나의 출발 안내(RTE-04)·카카오맵 길찾기(RTE-05-01)·기본 이동수단(RTE-01-01) 서버 호출도 여기 있다. 약속: contracts/route.yaml
 *
 * 교통비(RTE-03-01)는 구간 응답의 요금 칸(fareAmount·fareCurrency·fareBasis)을 읽어 글자로 바꾼다(서버 호출 없음).
 * 경비 반영(RTE-03-02)은 반영 미리보기·[반영] 서버 호출(getFarePreview·reflectFare)이 있다.
 */
import { api } from '../../../shared/api/client';
import { formatDistance } from '../../place/api/placeApi';
import type { MapSegment, SegmentStatus, SegmentTravelMode } from '../../place/components/MapView';
import type { TravelMode } from '../../trip/api/tripApi';

/** 서버 구간 상태: 확인 / 미확인(0분 아님) / 경로 확인 중 */
export type RouteSegmentStatus = 'CONFIRMED' | 'UNKNOWN' | 'CHECKING';

/**
 * 미확인 이유 (RTE-02-01 오류 문구, contracts/route.yaml '구간 미확인 이유').
 * 한도 초과 / 경로 없음 / 조회 실패. 이유를 모르는 미확인은 null(또는 칸 없음) = "이동시간 미확인"
 */
export type RouteUnknownReason = 'RATE_LIMITED' | 'NO_ROUTE' | 'FAILED';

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
  /** 미확인 이유. 확인·확인 중이거나 이유를 모르면 null. 예전 응답·목 데이터에는 칸이 없을 수 있다 */
  unknownReason?: RouteUnknownReason | null;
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
/** 기능정의서 RTE-02-01 오류 문구: 한도 초과 */
export const SEGMENT_TEXT_RATE_LIMITED = '경로 조회 요청이 많아요. 잠시 후 다시 조회해 주세요.';
/** 기능정의서 RTE-02-01 오류 문구: 경로 없음(미지원·운행 종료) */
export const SEGMENT_TEXT_NO_ROUTE = '이 구간은 경로 정보가 없어요.';

/**
 * 미확인 구간 글자 (RTE-02-01). 한도 초과·경로 없음은 정의서 문구, 조회 실패·이유 모름은 "이동시간 미확인".
 * canRefetch = false([다시 조회] 버튼이 없는 화면: 조회 참여자·공개 화면)면 경로 없음만 문구를 바꾸고,
 * 한도 초과는 보는 사람이 할 수 있는 게 없어 "이동시간 미확인" (12/03 준희님 확정, v35 반영 예정)
 */
export function unknownSegmentText(segment: RouteSegmentInfo, canRefetch = true): string {
  if (segment.unknownReason === 'RATE_LIMITED' && canRefetch) return SEGMENT_TEXT_RATE_LIMITED;
  if (segment.unknownReason === 'NO_ROUTE') return SEGMENT_TEXT_NO_ROUTE;
  return SEGMENT_TEXT_UNKNOWN;
}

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
 * 미확인 이유가 있으면 RTE-02-01 문구: "경로 조회 요청이 많아요. 잠시 후 다시 조회해 주세요." / "이 구간은 경로 정보가 없어요."
 * canRefetch = false([다시 조회]가 없는 화면)면 한도 초과도 "이동시간 미확인" (unknownSegmentText)
 */
export function segmentLineText(segment: RouteSegmentInfo, canRefetch = true): string {
  if (segment.status === 'CHECKING') return SEGMENT_TEXT_CHECKING;
  if (!isConfirmed(segment)) return unknownSegmentText(segment, canRefetch); // 0분으로 표시하지 않음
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

// ===== 교통비 (RTE-03-01). 구간 응답의 요금을 그대로 보여 준다(저장·환산 없음, 원화 환산은 D) =====

/** 기능정의서 문구 */
export const FARE_TEXT_UNKNOWN = '요금 미확인';

/**
 * 금액 글자 (기능정의서: 원화 "1,500원", 엔화 "¥210", 천 단위 쉼표).
 * 그 밖의 통화는 정의서에 형식이 없어 "USD 12.5"처럼 통화 코드 + 금액으로 쓴다(확정 필요)
 */
export function formatFare(amount: number, currency: string): string {
  const number = amount.toLocaleString('ko-KR', { maximumFractionDigits: 2 });
  if (currency === 'KRW') return `${number}원`;
  if (currency === 'JPY') return `¥${number}`;
  return `${currency} ${number}`;
}

// 도보 구간: 실제 무료라 0원 (미확인과 구분, 기능정의서 RTE-03-01)
function isFreeWalk(segment: RouteSegmentInfo): boolean {
  return segment.travelMode === 'WALK' && isConfirmed(segment);
}

// 요금을 아는 구간인지 (금액·통화가 있고 음수가 아님)
function hasFare(segment: RouteSegmentInfo): segment is RouteSegmentInfo & { fareAmount: number; fareCurrency: string } {
  return segment.fareAmount !== null && segment.fareCurrency !== null && Number(segment.fareAmount) >= 0;
}

/**
 * 구간 옆 요금 (RTE-03-01). 이동시간이 확인된 구간에만 붙인다(미확인·확인 중 구간은 구간 글자가 이미 미확인).
 * "1,500원" / "¥210" / 도보 "0원" / 요금 칸이 비었으면 "요금 미확인"(0원으로 바꾸지 않음)
 */
export function segmentFareText(segment: RouteSegmentInfo): string | null {
  if (!isConfirmed(segment)) return null;
  if (isFreeWalk(segment)) return '0원';
  return hasFare(segment) ? formatFare(Number(segment.fareAmount), segment.fareCurrency) : FARE_TEXT_UNKNOWN;
}

/**
 * 일차 교통비 요약 (RTE-03-01). 확인된 금액만 같은 통화끼리 더하고, 요금을 모르는 구간은 세어서 따로 보인다.
 * - "교통비 3,000원 · 미확인 2건 제외" / 미확인이 없으면 "교통비 3,000원"
 * - 통화가 섞이면 통화별로 한 줄씩. 미확인 건수는 마지막 줄 뒤에 붙인다(확정 필요)
 * - 도보만 있는 날: "교통비 0원"
 * - 확인된 금액이 하나도 없으면 0원을 만들지 않고 "교통비 미확인 n건"(정의서에 없는 문구, 확정 필요)
 * - 구간이 없는 날: 빈 목록(요약을 보이지 않음)
 * 미확인 = 이동시간 미확인·확인 중 구간 + 요금 칸이 빈 구간 (도보는 0원이라 넣지 않음)
 */
export function dayFareLines(segments: RouteSegmentInfo[]): string[] {
  if (segments.length === 0) return [];
  const totals = new Map<string, number>(); // 통화 -> 합계 (처음 나온 차례)
  let unknown = 0;
  let free = 0;
  for (const segment of segments) {
    if (isFreeWalk(segment)) {
      free += 1;
    } else if (isConfirmed(segment) && hasFare(segment)) {
      totals.set(segment.fareCurrency, (totals.get(segment.fareCurrency) ?? 0) + Number(segment.fareAmount));
    } else {
      unknown += 1;
    }
  }
  const suffix = unknown > 0 ? ` · 미확인 ${unknown}건 제외` : '';
  if (totals.size === 0) {
    return unknown > 0 ? [`교통비 미확인 ${unknown}건`] : free > 0 ? ['교통비 0원'] : [];
  }
  const lines = [...totals].map(([currency, total]) => `교통비 ${formatFare(total, currency)}`);
  lines[lines.length - 1] += suffix;
  return lines;
}

// ===== 교통비 경비 반영 (RTE-03-02). 약속: contracts/route.yaml /fare-reflect =====
// 금액은 보내지 않는다. 서버가 지금 시간표의 교통비로 다시 계산한다(사용자가 확인한 금액만 D 경비로)

/** 구간 요금 종류: 확인된 요금 / 도보(실제 무료, 반영할 것 없음) / 미확인(고를 수 없음) */
export type FareKind = 'FARE' | 'FREE' | 'UNKNOWN';
/** PER_PERSON = 1인 금액(경비 '1인당', 인원 곱하기는 D) / PER_VEHICLE = 전체 금액 */
export type FareBasis = 'PER_PERSON' | 'PER_VEHICLE';
/** 반영 단위: 일차별 합계 / 구간별 */
export type FareReflectUnit = 'DAY' | 'SEGMENT';

/** 이미 반영한 경비 (amount·currency는 반영할 때의 교통비) */
export interface FareReflected {
  itemId: number;
  amount: number;
  currency: string;
}

/** 반영 미리보기 (한 일차) */
export interface FarePreview {
  dayNo: number;
  dayUnitAvailable: boolean; // [일차별 합계]를 고를 수 있음 (이 일차를 구간별로 반영하지 않음)
  segmentUnitAvailable: boolean; // [구간별]을 고를 수 있음 (이 일차를 일차별 합계로 반영하지 않음)
  dayTotals: { currency: string; amount: number; fareBasis: FareBasis | null; reflected: FareReflected | null }[];
  segments: {
    fromVisitId: number;
    toVisitId: number;
    kind: FareKind;
    amount: number | null;
    currency: string | null;
    fareBasis: FareBasis | null;
    reflected: FareReflected | null;
  }[];
  unknownCount: number;
  changedLinks: { itemId: number; amount: number; currency: string }[]; // "연결 구간이 바뀌었어요"
}

export interface FareReflectRequest {
  dayNo: number;
  unit: FareReflectUnit;
  /**
   * 구간별만. fromName·toName은 경비 이름("1일차 교통비 하카타역→텐진역")에 쓰는 장소 이름(선택).
   * 구글 장소 이름은 서버에 없어서 화면이 보낸다. 50자를 넘으면 서버가 줄인다
   */
  segments?: { fromVisitId: number; toVisitId: number; fromName?: string; toName?: string }[];
  updateReflected: boolean; // 이미 반영된 일차·구간을 새 금액으로 바꿀지 (false면 건너뜀)
}

/** 반영 결과: 새로 만든 경비·금액을 바꾼 경비·그대로 둔 수 */
export interface FareReflectResult {
  created: number;
  updated: number;
  skipped: number;
}

/** 기능정의서 RTE-03-02·BUD-02-02 문구. '확정 필요'는 정의서에 없어 정한 글자 */
export const FARE_REFLECT_TEXT = {
  button: '경비에 반영',
  title: '경비에 반영', // 창 제목 (확정 필요)
  unitDay: '일차별 합계',
  unitSegment: '구간별',
  perPerson: '1인 금액',
  total: '전체 금액',
  free: '도보 0원',
  reflectedBadge: '반영됨', // 이미 반영한 일차·구간 표시 (확정 필요)
  unknown: (count: number) => `미확인 ${count}건은 직접 입력해 주세요`,
  changed: '연결 구간이 바뀌었어요',
  reflect: '반영',
  reflecting: '반영 중...',
  cancel: '취소',
  success: '경비에 반영 완료',
  failed: '경비에 반영하지 못했어요. 다시 시도해 주세요.',
  nothing: '반영할 수 있는 확인된 교통비가 없어요.',
  loadFailed: '교통비를 불러오지 못했어요.', // 미리보기를 못 받았을 때 (확정 필요)
  amountChanged: '반영한 교통비와 새 조회 금액이 달라요. 바꿀까요?',
  amountChangedConfirm: '바꾸기',
  amountChangedKeep: '그대로 두기',
  alreadyReflected: '이미 반영된 교통비가 있어요. 새 금액으로 바꿀까요?',
} as const;

/** 요금 기준 글자: 대중교통 "1인 금액" / 통행료 "전체 금액" */
export function fareBasisText(basis: FareBasis | null): string | null {
  if (basis === 'PER_PERSON') return FARE_REFLECT_TEXT.perPerson;
  if (basis === 'PER_VEHICLE') return FARE_REFLECT_TEXT.total;
  return null;
}

/** 반영한 금액과 지금 교통비가 다른지 */
export function reflectedAmountChanged(reflected: FareReflected, amount: number | null, currency: string | null) {
  return amount === null || Number(reflected.amount) !== Number(amount) || reflected.currency !== currency;
}

/** RTE-03-02 반영 미리보기 (여행 참여자). 저장하지 않는다 */
export function getFarePreview(tripId: number, dayNo: number): Promise<FarePreview> {
  return api.get<FarePreview>(`/api/trips/${tripId}/fare-reflect`, { dayNo });
}

/**
 * RTE-03-02 [반영] (소유자·편집 참여자). 실패 문구는 서버 메시지 그대로:
 * 권한 없음 "편집 권한이 없어요." / 반영할 것 없음 "반영할 수 있는 확인된 교통비가 없어요." / 그 밖 "경비에 반영하지 못했어요. 다시 시도해 주세요."
 */
export function reflectFare(tripId: number, request: FareReflectRequest): Promise<FareReflectResult> {
  return api.post<FareReflectResult>(`/api/trips/${tripId}/fare-reflect`, request);
}

// ===== 나의 출발 안내 (RTE-04-01·04-02). 본인 것만 오고 다른 참여자 화면에는 없다 =====

/** 국내 공항 15곳 코드 */
export type AirportCode =
  | 'KWJ' | 'KUV' | 'GMP' | 'PUS' | 'TAE' | 'MWX' | 'HIN' | 'YNY'
  | 'RSU' | 'USN' | 'WJU' | 'ICN' | 'CJU' | 'CJJ' | 'KPO';

/** 집 주소 (A 내 정보, ACC-05-02와 같은 형식) */
export interface HomeAddress {
  zipCode: string;
  address: string; // 기본 주소 (우편번호 서비스)
  addressDetail: string | null; // 나머지 주소
}

/** 서버 PersonalTransferResponse */
export interface PersonalTransferInfo {
  airportCode: AirportCode | null; // 전에 저장한 출발 공항. 없으면 null (12/03부터 화면은 저장하지 않음)
  airportName: string | null; // "인천공항"
  homeAddress: HomeAddress | null; // 내 정보 집 주소(A, 가입 때 필수). 출발 장소 처음 값. 옛 회원은 없을 수 있음 -> "출발 장소 미정"
  airports: { code: AirportCode; name: string }[]; // 15곳, 가나다순. name은 "인천공항"
}

/** 길찾기 한쪽 끝 (이름·좌표) */
export interface RoutePoint {
  name: string;
  lat: number;
  lng: number;
}

/** 서버 RoutePoints: 출발 장소 -> 출발 공항 */
export interface RoutePoints {
  origin: RoutePoint;
  destination: RoutePoint;
}

/**
 * 문구 (RTE-04-01·04-02·05-01). 기능정의서 문구 + 12/03 와이어프레임(B 하영) + 12/04 Figma 변경 목록 10번.
 * 정의서 반영 전 문구(cardGuide·open·route·detailPlaceholder·noSave)는 확정 필요
 */
export const PERSONAL_TRANSFER_TEXT = {
  title: '나의 출발 안내',
  onlyMe: '나에게만 보여요',
  cardGuide: '공항까지 가는 경로 확인하러 가기', // Figma 12/04 (와이어프레임은 "가는 법")
  originUnset: '출발 장소 미정', // 집 주소가 없는 옛 회원: 창의 기본 주소 칸에 회색 글자
  open: '확인하기',
  route: '길찾기',
  detailPlaceholder: '나머지 주소 (선택 입력 가능)',
  noSave: '입력한 주소는 저장하지 않고 카카오맵으로만 넘겨요.',
  confirm: '선택한 지도 서비스에 출발·도착 위치가 전달돼요.',
  notSet: '출발 장소와 공항을 먼저 설정해 주세요.',
  openFailed: '지도 서비스를 열지 못했어요. 잠시 후 다시 시도해 주세요.',
} as const;

/** 출발 공항 버튼 글자: "인천공항" -> "인천", "포항경주공항" -> "포항경주" (와이어프레임) */
export function airportShortName(name: string): string {
  return name.endsWith('공항') && name.length > 2 ? name.slice(0, -2) : name;
}

/** RTE-04-02 나의 출발 안내 (본인 것만) */
export function getPersonalTransfer(tripId: number): Promise<PersonalTransferInfo> {
  return api.get<PersonalTransferInfo>(`/api/trips/${tripId}/personal-transfer`);
}

/**
 * RTE-05-01 카카오맵 길찾기 좌표. 주소가 URL에 남지 않게 POST 본문으로 보낸다.
 * 실패는 모두 ApiError(502 ROUTE_LINK_FAILED 등) -> 화면 문구 PERSONAL_TRANSFER_TEXT.openFailed
 */
export function getRoutePoints(tripId: number, originAddress: string, airportCode: AirportCode): Promise<RoutePoints> {
  return api.post<RoutePoints>(`/api/trips/${tripId}/personal-transfer/route-points`, { originAddress, airportCode });
}

/**
 * 카카오맵 길찾기 링크 (카카오맵 공식 '길찾기 바로가기' 형식, 정해 둔 형식만 사용).
 * https://map.kakao.com/link/from/이름,위도,경도/to/이름,위도,경도
 * 이름에 쉼표가 있으면 형식이 깨져서 쉼표는 공백으로 바꾼다. 링크는 저장하지 않는다.
 */
export function kakaoDirectionsUrl(points: RoutePoints): string {
  const part = (point: RoutePoint) =>
    [encodeURIComponent(point.name.replaceAll(',', ' ')), point.lat, point.lng].join(',');
  return `https://map.kakao.com/link/from/${part(points.origin)}/to/${part(points.destination)}`;
}

// ===== 여행 기본 이동수단 (RTE-01-01). 여행 상세(B)의 travelMode를 바꾼다 =====

/** 기능정의서 문구 (RTE-01-01) */
export const TRAVEL_MODE_TEXT = {
  options: [
    { mode: 'TRANSIT_WALK', label: '대중교통+도보' },
    { mode: 'CAR', label: '자동차' },
  ] as const satisfies readonly { mode: TravelMode; label: string }[],
  confirm: '이동수단을 바꾸면 모든 구간의 경로를 다시 조회해요. 이전 AI 추천은 다시 받아야 해요.',
  changing: '바꾸는 중...',
  changed: '이동수단 변경 완료',
  changeFailed: '이동수단을 바꾸지 못했어요. 다시 시도해 주세요.',
} as const;

/**
 * RTE-01-01 기본 이동수단 바꾸기 (소유자·편집 참여자). 바로 저장되고 다른 참여자에게 TRIP_INFO로 전파된다.
 * 서버가 모든 구간을 다시 넘겨서, 시간표를 다시 받으면 바뀐 구간은 '경로 확인 중'으로 온다.
 * 권한 없음: ApiError(403 EDIT_PERMISSION_DENIED, "편집 권한이 없어요.")
 */
export async function changeTravelMode(tripId: number, travelMode: TravelMode): Promise<TravelMode> {
  const result = await api.put<{ travelMode: TravelMode }>(`/api/trips/${tripId}/travel-mode`, { travelMode });
  return result.travelMode;
}

