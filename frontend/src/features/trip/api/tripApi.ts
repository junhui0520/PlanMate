/*
 * 여행 서버 호출 (TRP-01 여행 만들기, TRP-02-01 내 여행 목록, TRP-02-02 여행 상세 진입, TRP-03-01·03 정보 수정·기간 변경, TRP-05-01 여행 삭제, TRP-05-02·03 휴지통 목록·복원, TRP-02-03 메인 화면).
 * 약속: contracts/trip.yaml
 * 화면 파일은 이 파일의 함수만 부른다(서버 주소·모양을 화면에 흩어 놓지 않기 위해).
 *
 * 지금은 USE_MOCK = true라서 가짜 데이터(../mockData.ts)를 돌려준다.
 * TODO(B): 로그인(ACC-02, A)과 도시 검색 client(C)가 생기면 USE_MOCK을 false로 바꾸고 mockData.ts를 지운다.
 *          (화면 파일은 고치지 않아도 됨)
 */
import { api } from '../../../shared/api/client';
import type { PageResponse } from '../../../shared/api/client';
import { getShareStatus } from '../../community/api/communityApi';
import type { ShareState } from '../../community/api/communityApi';
import {
  mockCheckTripCreatable,
  mockCreateTrip,
  mockGetMyTrips,
  mockChangeTripPeriod,
  mockDeleteTrip,
  mockGetShareStatus,
  mockEmptyTrash,
  mockPurgeTrip,
  mockGetMain,
  mockGetTrash,
  mockRestoreTrip,
  mockGetTripDetail,
  mockUpdateTripInfo,
  mockSearchCities,
  mockSelectCity,
} from '../mockData';

// 다른 화면(여행 화면의 실시간 연결 등)도 가짜 데이터인지 알아야 해서 export
export const USE_MOCK = true;

// ===== 서버와 주고받는 모양 (contracts/trip.yaml components/schemas와 같다) =====

/** 지도 제공자. 대한민국 = KAKAO, 그 밖 = GOOGLE */
export type MapProvider = 'KAKAO' | 'GOOGLE';

/** TRP-01-01 생성 가능 확인 결과 */
export interface TripCreationCheckResponse {
  activeTripCount: number; // 내가 참여 중인 활성 여행 수
  maxTripCount: number; // 최대 개수 (3)
}

/**
 * TRP-01-02 도시 검색 결과 한 줄. 화면 표시 "도쿄 · 일본".
 * 도시 목록은 GeoNames(12/01 결정). 검색어가 다른 한국어 이름에 맞았으면 cityName이 "냐짱(나트랑)"
 */
export interface CitySearchResponse {
  cityId: number; // 고르면 selectCity(cityId)로 시간대·지도 정보를 받는다
  cityName: string;
  countryName: string;
}

/** TRP-01-02 선택한 도시 정보. 칸 아래 "현지 시간 UTC+9 · 지도: 구글" */
export interface CityResponse {
  cityId: number;
  nameKo: string;
  nameEn: string;
  countryCode: string; // 예: JP
  timezone: string; // IANA 이름, 예: Asia/Tokyo
  utcOffset: string; // 예: +09:00
  mapProvider: MapProvider;
  centerLat: number;
  centerLng: number;
}

/** CityResponse.utcOffset 표시: "+09:00" -> "UTC+9", "+05:30" -> "UTC+5:30", "-10:00" -> "UTC-10" */
export function formatUtcOffset(offset: string): string {
  const match = /^([+-])(\d{2}):(\d{2})$/.exec(offset);
  if (!match) return `UTC${offset}`;
  const [, sign, hh, mm] = match;
  const hours = Number(hh);
  return `UTC${hours === 0 && mm === '00' ? '+' : sign}${hours}${mm === '00' ? '' : `:${mm}`}`;
}

/** TRP-01-03 여행 생성 입력 */
export interface TripCreateRequest {
  requestKey: string; // 같은 요청 두 번 처리 방지. 동작 1번에 1개, 다시 시도할 때는 같은 값
  title: string;
  cityId: number;
  startDate: string; // "YYYY-MM-DD" (현지 날짜)
  endDate: string;
  peopleCount: number;
}

/** TRP-01-03 만든 여행 */
export interface TripCreateResponse {
  tripId: number;
}

/** TRP-02-01 목록 탭: 전체 / 다가오는 여행(진행 중 포함) / 지난 여행 */
export type TripTab = 'ALL' | 'UPCOMING' | 'PAST';

/** 여행 안에서 내 역할 (TRIP_MEMBER.ROLE) */
export type TripRole = 'OWNER' | 'EDITOR' | 'VIEWER';

/** TRP-02-01 검색어 최대 글자 수 */
export const TRIP_SEARCH_MAX = 50;

/** TRP-02-01 목록 조건 (GET /api/trips 매개변수) */
export interface TripListQuery {
  tab: TripTab;
  q?: string; // 검색어 (없으면 검색하지 않음)
  after?: number; // 지금까지 받은 마지막 카드의 tripId (없으면 첫 10개)
  page?: number; // 몇 번째 요청인지(0부터)
}

/** TRP-02-01 여행 카드 한 장 */
export interface TripListResponse {
  tripId: number;
  title: string;
  cityName: string; // 도시명 한글
  startDate: string; // "YYYY-MM-DD" (현지 날짜)
  endDate: string;
  peopleCount: number;
  myRole: TripRole;
  traveling: boolean; // 진행 중이면 true -> "여행 중" 배지
  // PUB-02-03 커뮤니티 공개 상태 (소유자 카드에만, 아니면 null). PUBLIC = "공개", 나머지 = "비공개"
  shareStatus: ShareState | null;
  publicPostId: number | null; // 공개 중이면 게시물 ID ("공개"를 누르면 /community/:postId)
}

/** 기본 이동수단 (RTE-01-01) */
export type TravelMode = 'TRANSIT_WALK' | 'CAR';

/** 일차 하나. 예: 1일차 2026-12-20 */
export interface TripDay {
  dayNo: number;
  dayDate: string; // "YYYY-MM-DD" (현지 날짜)
}

/** TRP-02-02 여행 화면 기본 정보 */
export interface TripDetailResponse {
  tripId: number;
  title: string;
  city: CityResponse; // 도시 이름·시간대·지도 제공자
  startDate: string;
  endDate: string;
  peopleCount: number;
  travelMode: TravelMode;
  myRole: TripRole; // 여는 시점의 내 역할. VIEWER는 읽기 전용
  days: TripDay[]; // 1일차부터 순서대로
  otherParticipantCount: number; // 소유자를 뺀 참여자 수 (삭제 확인 창 "참여자 n명이...")
}

/** TRP-03-01 여행 정보 수정 입력 (제목·인원) */
export interface TripUpdateRequest {
  title: string;
  peopleCount: number;
}

/** TRP-03-03 새 기간 */
export interface TripPeriodChangeRequest {
  startDate: string; // "YYYY-MM-DD" (현지 날짜)
  endDate: string;
}

/** TRP-05-02 휴지통 여행 한 줄 */
export interface TrashListResponse {
  tripId: number;
  title: string;
  cityName: string;
  startDate: string;
  endDate: string;
  deletedAt: string; // 삭제 시각 "2026-11-29T21:15:30" (서버 시각)
  purgeAt: string; // 영구 삭제 예정 시각 = 삭제 시각 + 7일
}

/** TRP-02-03 다가오는 여행 카드 (아직 모르는 개수는 null) */
export interface UpcomingTrip {
  tripId: number;
  title: string;
  cityName: string;
  startDate: string;
  endDate: string;
  peopleCount: number;
  myRole: TripRole;
  traveling: boolean; // 진행 중이면 "여행 중"
  daysLeft: number | null; // D-n, 진행 중이면 null
  visitCount: number | null; // 일정 n곳
  candidateCount: number | null; // 후보 n곳
  checklistDone: number | null; // 체크리스트 n/전체 완료
  checklistTotal: number | null;
}

/** TRP-02-03 회원 메인 데이터 */
export interface MainResponse {
  upcomingTrip: UpcomingTrip | null;
}

// ===== 서버 호출 함수 =====

/** TRP-01-01 생성 가능 확인. 이미 3개면 ApiError(code = 'TRIP_LIMIT_EXCEEDED', 409) */
export function checkTripCreatable(): Promise<TripCreationCheckResponse> {
  if (USE_MOCK) return mockCheckTripCreatable();
  return api.get<TripCreationCheckResponse>('/api/trips/creation-check');
}

/** TRP-01-02 도시 검색 (최대 3개, 없으면 빈 배열). signal로 이전 검색을 취소할 수 있다 */
export function searchCities(keyword: string, signal?: AbortSignal): Promise<CitySearchResponse[]> {
  if (USE_MOCK) return mockSearchCities(keyword);
  return api.get<CitySearchResponse[]>('/api/cities/search', { keyword }, signal);
}

/** TRP-01-02 도시 선택: 고른 도시의 시간대·지도 정보 (도시는 미리 들어 있어서 조회만) */
export function selectCity(cityId: number): Promise<CityResponse> {
  if (USE_MOCK) return mockSelectCity(cityId);
  return api.get<CityResponse>(`/api/cities/${cityId}`);
}

/** TRP-01-03 여행 생성 */
export function createTrip(request: TripCreateRequest): Promise<TripCreateResponse> {
  if (USE_MOCK) return mockCreateTrip(request);
  return api.post<TripCreateResponse>('/api/trips', request);
}

/** TRP-02-01 내 여행 목록·검색 (10개씩) */
export function getMyTrips(query: TripListQuery): Promise<PageResponse<TripListResponse>> {
  if (USE_MOCK) return mockGetMyTrips(query);
  return api.get<PageResponse<TripListResponse>>('/api/trips', { ...query });
}

/**
 * TRP-02-02 여행 상세 진입 (여행 화면을 열 때마다 부름).
 * 들어갈 수 없으면 ApiError(code = 'RESOURCE_NOT_ACCESSIBLE', 404)
 */
export function getTripDetail(tripId: number): Promise<TripDetailResponse> {
  if (USE_MOCK) return mockGetTripDetail(tripId);
  return api.get<TripDetailResponse>(`/api/trips/${tripId}`);
}

/** TRP-03-01 여행 정보 수정 (제목·인원 바로 저장). 바뀐 여행 정보를 돌려준다 */
export function updateTripInfo(tripId: number, request: TripUpdateRequest): Promise<TripDetailResponse> {
  if (USE_MOCK) return mockUpdateTripInfo(tripId, request);
  return api.patch<TripDetailResponse>(`/api/trips/${tripId}`, request);
}

/** TRP-03-03 기간 변경 확정 (일정의 방문 항목을 모두 뺌). 바뀐 여행 정보(새 일차 목록 포함)를 돌려준다 */
export function changeTripPeriod(tripId: number, request: TripPeriodChangeRequest): Promise<TripDetailResponse> {
  if (USE_MOCK) return mockChangeTripPeriod(tripId, request);
  return api.put<TripDetailResponse>(`/api/trips/${tripId}/period`, request);
}

/** TRP-05-01 여행 삭제 = 휴지통으로 옮기기 (소유자만). 소유자가 아니면 ApiError(code = 'TRIP_DELETE_OWNER_ONLY', 403) */
export function deleteTrip(tripId: number): Promise<void> {
  if (USE_MOCK) return mockDeleteTrip(tripId);
  return api.delete<void>(`/api/trips/${tripId}`);
}

/** TRP-05-02 휴지통 목록 (내가 소유한 휴지통 여행, 삭제 시각 최신순) */
export function getTrash(): Promise<TrashListResponse[]> {
  if (USE_MOCK) return mockGetTrash();
  return api.get<TrashListResponse[]>('/api/trips/trash');
}

/**
 * TRP-05-03 여행 복원.
 * 보관 기간이 지났으면 ApiError(code = 'TRIP_RESTORE_EXPIRED', 409), 개수가 넘으면 'TRIP_RESTORE_LIMIT_EXCEEDED'(409)
 */
export function restoreTrip(tripId: number): Promise<void> {
  if (USE_MOCK) return mockRestoreTrip(tripId);
  return api.post<void>(`/api/trips/${tripId}/restore`);
}

/**
 * TRP-05-05 휴지통 비우기 (휴지통의 내 여행 전부 영구 삭제, 되돌릴 수 없음).
 * 일부라도 실패하면 ApiError(code = 'TRASH_EMPTY_FAILED', 500). 지워진 여행은 그대로라 다시 시도하면 남은 것만 지운다
 */
export function emptyTrash(): Promise<void> {
  if (USE_MOCK) return mockEmptyTrash();
  return api.delete<void>('/api/trips/trash');
}

/**
 * TRP-05-05 개별 영구 삭제 (되돌릴 수 없음).
 * 실패하면 ApiError(code = 'TRIP_PURGE_FAILED', 500), 그사이 이미 지워졌으면 'RESOURCE_NOT_ACCESSIBLE'(404)
 */
export function purgeTrip(tripId: number): Promise<void> {
  if (USE_MOCK) return mockPurgeTrip(tripId);
  return api.delete<void>(`/api/trips/trash/${tripId}`);
}

/**
 * PUB-01-01 여행 화면 [공유하기] 상태 (D GET /api/trips/{tripId}/post, 소유자만). 공개 중(PUBLIC)이면 [공유하기]를 끈다.
 * 실제 호출은 D의 communityApi.getShareStatus. 가짜 데이터일 때만 여기서 가짜 값을 준다
 */
export function getTripShareStatus(tripId: number): Promise<ShareState> {
  if (USE_MOCK) return mockGetShareStatus(tripId);
  return getShareStatus(tripId).then((res) => res.status);
}

/** TRP-02-03 회원 메인 (다가오는 여행 1개). 인기 여행은 D의 getPublicPosts({ sort: 'LIKES' })로 따로 */
export function getMain(): Promise<MainResponse> {
  if (USE_MOCK) return mockGetMain();
  return api.get<MainResponse>('/api/main');
}
