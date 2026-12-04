/*
 * 장소 서버 호출과 공통 장소 형식 (PLC-01 장소 검색·정보 표준화, PLC-02 장소 상세). 약속: contracts/place.yaml
 * 화면 파일은 이 파일의 함수·타입만 쓴다(서버 주소·모양을 화면에 흩어 놓지 않기 위해).
 *
 * A(보관함)·B(공동 후보·일정)·D(공개 화면)도 장소 모양과 카테고리 한글 이름은 여기 것을 가져다 쓴다.
 * (MapView.tsx처럼 C 폴더에 두고 같이 쓴다)
 */
import { api } from '../../../shared/api/client';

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

/**
 * 장소 상세 (저장하지 않음, 열 때마다 제공자에서 조회). null인 칸은 화면에서 '정보 없음'
 * - status GONE: 제공자에서 사라진 장소(구글만) -> "더 이상 확인되지 않는 장소예요."
 * - place: 제공자에서 다시 받은 장소. 카카오에서 다시 찾지 못하면 null -> 누른 장소 값을 그대로 보여 준다
 * - openingHours: "월~금 오전 10:00~오후 10:00 / 토 오전 10:00~오후 08:00 / 일 휴무". 카카오는 항상 null
 * - closedDays: 휴무일(매주 쉬는 요일, 월요일부터). 예: ["일"]. 쉬는 요일이 없으면 [] -> "없음", 모르면 null(카카오는 항상 null)
 * - websiteUrl(구글): 장소 웹사이트 / providerUrl: 제공자 장소 페이지(카카오맵·구글 지도), 정보 맨 아래 [자세히 보기]. 둘 다 새 탭
 * - recommendedStayMinutes: null이면 표시 안 함(숙소·교통)
 */
export interface PlaceDetailResponse {
  status: 'OK' | 'GONE';
  place: PlaceResponse | null;
  phone: string | null;
  openingHours: string | null;
  closedDays: string[] | null;
  websiteUrl: string | null;
  providerUrl: string | null;
  recommendedStayMinutes: number | null;
  source: 'KAKAO' | 'GOOGLE';
}

/** 정보 출처 이름 ("정보 출처: Google"). 구간 경로 출처(routeApi)와 같은 이름 */
export const PLACE_SOURCE_LABEL: Record<PlaceDetailResponse['source'], string> = {
  KAKAO: '카카오맵',
  GOOGLE: 'Google',
};

/**
 * 장소 상세. 누른 장소의 값을 그대로 보낸다(카카오는 장소 ID 조회가 없어 이름·좌표로 다시 찾음).
 * sessionToken: 검색 화면에서 열 때 그 검색 세션의 토큰(구글 자동완성 세션 마무리). 그 밖에는 null
 * 실패는 ApiError (502 PLACE_SEARCH_FAILED, 429 PLACE_SEARCH_RATE_LIMITED, 404 여행 접근 불가 등)
 */
export function getPlaceDetail(
  tripId: number,
  place: PlaceResponse,
  sessionToken: string | null,
  signal?: AbortSignal,
): Promise<PlaceDetailResponse> {
  return api.get<PlaceDetailResponse>(
    '/api/places/detail',
    {
      tripId,
      provider: place.provider,
      placeId: place.placeId,
      name: place.placeName,
      lat: place.lat,
      lng: place.lng,
      category: place.category,
      sessionToken,
    },
    signal,
  );
}
