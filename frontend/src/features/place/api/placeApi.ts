/*
 * 장소 서버 호출과 공통 장소 형식 (PLC-01 장소 검색·정보 표준화). 약속: contracts/place.yaml
 * 화면 파일은 이 파일의 함수·타입만 쓴다(서버 주소·모양을 화면에 흩어 놓지 않기 위해).
 *
 * A(보관함)·B(공동 후보·일정)·D(공개 화면)도 장소 모양과 카테고리 한글 이름은 여기 것을 가져다 쓴다.
 * (MapView.tsx처럼 C 폴더에 두고 같이 쓴다)
 *
 * 장소 상세(PLC-02-01)·권장 체류시간 호출과 영업시간 글자도 여기 있다.
 */
import { api } from '../../../shared/api/client';
import { formatTime } from '../../../shared/utils/date';

// ===== 서버와 주고받는 모양 (contracts/place.yaml components/schemas와 같다) =====

/** 제공자. KAKAO = 국내, GOOGLE = 해외, ADDRESS = 장소 ID 없는 주소 변환 결과(후보·일정·보관함에 넣을 수 없음) */
export type PlaceProvider = 'KAKAO' | 'GOOGLE' | 'ADDRESS';

/** 내부 카테고리 코드 (PLC-01-02). 한글 이름은 아래 PLACE_CATEGORY_LABEL */
export type PlaceCategory = 'ATTRACTION' | 'FOOD' | 'CAFE' | 'SHOPPING' | 'LODGING' | 'TRANSPORT' | 'ETC';

/**
 * 공통 장소 형식 (PLC-01-02, 팀 공통 C02)
 * - 같은 장소 판단 = provider + placeId
 * - lat·lng가 null이면 '위치 미확인': 목록에는 보여 주고 지도 핀만 뺀다
 */
export interface PlaceResponse {
  provider: PlaceProvider;
  placeId: string | null; // 제공자 고유값. ADDRESS면 null
  placeName: string | null; // ADDRESS면 null
  address: string | null; // 도로명 우선
  lat: number | null; // 위도, 소수 7자리. 위치 미확인이면 null
  lng: number | null; // 경도, 소수 7자리. 위치 미확인이면 null
  category: PlaceCategory | null; // ADDRESS면 null
  fetchedAt: string; // 조회 시각(서버 시각), 예: "2026-11-25T21:15:00"
}

// ===== 화면 표시 =====

/** 카테고리 한글 이름. 일정 화면·보관함·공개 화면이 같은 이름을 쓴다 */
export const PLACE_CATEGORY_LABEL: Record<PlaceCategory, string> = {
  ATTRACTION: '관광명소',
  FOOD: '식당',
  CAFE: '카페',
  SHOPPING: '쇼핑',
  LODGING: '숙소',
  TRANSPORT: '교통',
  ETC: '기타',
};

/** 같은 장소 판단 키 "provider:placeId" (팀 공통 C02). MapView의 placeKey·검색 결과 핀 id와 같은 형식 */
export function placeKey(place: Pick<PlaceResponse, 'provider' | 'placeId'>): string {
  return `${place.provider}:${place.placeId ?? ''}`;
}

/** 거리 표시 (PLC-01-01): 1km 이상 "1.2km"(소수 1자리), 1km 미만 "850m" */
export function formatDistance(meters: number): string {
  if (meters >= 1000) return `${(meters / 1000).toFixed(1)}km`;
  return `${Math.max(0, Math.round(meters))}m`;
}

// ===== PLC-01-01 장소 키워드 검색·자동완성 =====

/** 검색 결과 카드 1개 */
export interface PlaceSearchItem {
  place: PlaceResponse;
  distanceMeters: number; // 여행 도시 중심에서의 직선거리(m)
  farFromCenter: boolean; // 도시 중심에서 100km 넘음 (경고만, 저장은 허용)
}

/** 검색 결과 한 페이지 (10개씩). nextCursor가 null이면 더 없음 */
export interface PlaceSearchResponse {
  places: PlaceSearchItem[];
  nextCursor: string | null;
}

/** 자동완성 후보 1개 (최대 5개). 구글 후보에는 좌표가 없다 */
export interface PlaceSuggestion {
  provider: 'KAKAO' | 'GOOGLE';
  placeId: string;
  mainText: string; // 장소명
  secondaryText: string | null; // 주소 일부 (없을 수 있음)
}

export interface PlaceSearchParams {
  tripId: number;
  q: string; // 앞뒤 공백을 뺀 1~50자
  cursor?: string | null; // 앞 응답의 nextCursor 그대로. 다음 페이지에서 q·lat·lng는 첫 요청과 같아야 한다
  lat?: number; // '이 지역에서 다시 검색' 지도 중심 (lng와 함께)
  lng?: number;
}

/** 장소 키워드 검색. 실패는 ApiError (502 PLACE_SEARCH_FAILED, 429 PLACE_SEARCH_RATE_LIMITED 등) */
export function searchPlaces(params: PlaceSearchParams, signal?: AbortSignal): Promise<PlaceSearchResponse> {
  return api.get<PlaceSearchResponse>(
    '/api/places/search',
    { tripId: params.tripId, q: params.q, cursor: params.cursor, lat: params.lat, lng: params.lng },
    signal,
  );
}

/**
 * 장소 자동완성 (최대 5개).
 * sessionToken: 검색 세션마다 새로 만든 값(crypto.randomUUID()). 구글은 자동완성 여러 번 + 상세 1번이 한 세션으로 묶인다.
 */
export function autocompletePlaces(
  tripId: number,
  q: string,
  sessionToken: string | null,
  signal?: AbortSignal,
): Promise<PlaceSuggestion[]> {
  return api.get<PlaceSuggestion[]>('/api/places/autocomplete', { tripId, q, sessionToken }, signal);
}

// ===== PLC-02-01 장소 상세·권장 체류시간 =====

/** 카테고리별 권장 체류시간. 숙소·교통이거나 기준 값이 없으면 stayMinutes = null(표시 안 함) */
export interface RecommendedStay {
  category: PlaceCategory;
  stayMinutes: number | null;
}

/** 권장 체류시간 7개 (기준 데이터라 화면이 한 번 받아 두고 쓴다) */
export function getRecommendedStays(signal?: AbortSignal): Promise<RecommendedStay[]> {
  return api.get<RecommendedStay[]>('/api/places/recommended-stays', undefined, signal);
}

/** 카카오맵 장소 상세 링크 (카카오 키워드 검색 응답의 place_url 형식) */
export function kakaoPlaceUrl(placeId: string): string {
  return `http://place.map.kakao.com/${encodeURIComponent(placeId)}`;
}

/** 요일별 영업 시간 한 칸. day: 0 = 일 ~ 6 = 토, open·close: "HH:mm"(close가 open보다 작으면 다음 날까지) */
export interface OpeningPeriod {
  day: number;
  open: string;
  close: string;
}

/**
 * 장소 상세 (서버 응답, 해외 구글). 없는 항목은 null -> 화면에 '정보 없음'(임의로 만들지 않음).
 * 사진은 요청하지 않는다(11/05 결정). 국내 카카오는 상세 조회 API가 없어 서버를 부르지 않는다.
 */
export interface PlaceDetailInfo {
  provider: 'KAKAO' | 'GOOGLE';
  placeId: string;
  placeName: string | null;
  category: PlaceCategory | null;
  address: string | null;
  lat: number | null;
  lng: number | null;
  phone: string | null;
  website: string | null;
  providerUrl: string | null; // 구글 지도 상세 링크
  openingHours: OpeningPeriod[] | null; // null = 정보 없음
}

/**
 * 구글 장소 상세 (열 때마다 조회, 캐시 없음).
 * sessionToken: 검색창 자동완성 세션 토큰(상세 1번으로 세션을 끝낸다). 다시 시도할 때는 null
 * 실패는 ApiError (404 = 제공자에서 사라진 장소)
 */
export function getGooglePlaceDetail(
  placeId: string,
  sessionToken: string | null,
  signal?: AbortSignal,
): Promise<PlaceDetailInfo> {
  return api.get<PlaceDetailInfo>('/api/places/detail', { provider: 'GOOGLE', placeId, sessionToken }, signal);
}

// 월요일부터 (기능정의서 예: "월~금 … / 토 … / 일 휴무")
const WEEK_ORDER = [1, 2, 3, 4, 5, 6, 0];
const DAY_LABEL = ['일', '월', '화', '수', '목', '금', '토'];
function dayText(periods: OpeningPeriod[], day: number): string {
  const today = periods.filter((period) => period.day === day).sort((a, b) => a.open.localeCompare(b.open));
  if (today.length === 0) return '휴무';
  return today
    .map((period) =>
      period.open === '00:00' && (period.close === '24:00' || period.close === '00:00')
        ? '24시간'
        : `${formatTime(period.open)}~${formatTime(period.close)}`,
    )
    .join(', ');
}

/**
 * 영업시간 한 줄 (PLC-02-01 화면 표시).
 * 예: "월~금 오전 10:00~오후 10:00 / 토 오전 10:00~오후 08:00 / 일 휴무". 같은 시간이 이어지는 요일은 묶는다.
 * 정보가 없으면(null·빈 목록) null -> 화면에 '정보 없음'
 */
export function formatOpeningHours(periods: OpeningPeriod[] | null): string | null {
  if (!periods || periods.length === 0) return null;
  const groups: { from: number; to: number; text: string }[] = [];
  for (const day of WEEK_ORDER) {
    const text = dayText(periods, day);
    const last = groups[groups.length - 1];
    if (last && last.text === text) last.to = day;
    else groups.push({ from: day, to: day, text });
  }
  return groups
    .map((group) =>
      group.from === group.to
        ? `${DAY_LABEL[group.from]} ${group.text}`
        : `${DAY_LABEL[group.from]}~${DAY_LABEL[group.to]} ${group.text}`,
    )
    .join(' / ');
}

/** 휴무 요일 (영업 시간이 없는 요일, 월요일부터). 정보가 없으면 null, 휴무 요일이 없으면 빈 목록 */
export function closedDays(periods: OpeningPeriod[] | null): string[] | null {
  if (!periods || periods.length === 0) return null;
  return WEEK_ORDER.filter((day) => !periods.some((period) => period.day === day)).map((day) => DAY_LABEL[day]);
}

