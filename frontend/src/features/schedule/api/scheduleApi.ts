/*
 * 일정·공동 후보·메모 서버 호출. 약속: contracts/schedule.yaml
 * - 공동 후보(PLC-05-01·02·03)
 * - 시간표 조회(SCH-01-01)·일정 저장(SCH-06-01: 추가·삭제·순서·수정·고정·메모를 모두 같은 저장으로)
 * 가짜 데이터(USE_MOCK, trip/api/tripApi.ts)일 때는 trip/mockData.ts의 가짜 후보·시간표를 쓴다.
 */
import { api } from '../../../shared/api/client';
import type { PlaceCategory } from '../../place/api/placeApi';
import type { RouteSegmentInfo } from '../../route/api/routeApi';
import { USE_MOCK } from '../../trip/api/tripApi';
import {
  mockAddCandidate,
  mockDeleteCandidate,
  mockGetCandidatePlaces,
  mockGetCandidates,
  mockGetTimetable,
  mockRefreshSegment,
  mockSaveSchedule,
  mockSetCandidateRequired,
} from '../../trip/mockData';

/** 후보 지도 제공자 (여행 도시와 같음: 국내 KAKAO, 해외 GOOGLE) */
export type CandidateProvider = 'KAKAO' | 'GOOGLE';

/**
 * PLC-05-02 후보 카드 한 장.
 * 구글 장소는 이름·주소·카테고리를 저장하지 않아(11/30 결정) 목록에서는 null이다.
 * 보이는 카드만 getCandidatePlaces로 다시 받는다. 그 응답에서도 null이면 받아 오지 못한 것.
 */
export interface CandidateResponse {
  candidateId: number;
  provider: CandidateProvider;
  placeId: string;
  placeName: string | null;
  address: string | null;
  lat: number | null;
  lng: number | null;
  category: PlaceCategory | null;
  required: boolean; // 필수 방문 (장소명 앞 채운 별)
  addedBy: number | null; // 추가한 사람 회원 ID. 닉네임("지은 추가")은 A 기능이 생기면
  scheduled: boolean; // 이 후보로 만든 일정이 시간표에 있는지. false면 장소명 옆 "일정 없음"
}

/** PLC-05-01 후보 추가 입력값: C 검색 결과의 공통 장소 형식 그대로 */
export interface CandidateAddRequest {
  provider: CandidateProvider;
  placeId: string;
  placeName: string | null;
  address: string | null;
  lat: number;
  lng: number;
  category: PlaceCategory | null;
}

/** 한 번에 장소 정보를 받을 수 있는 최대 후보 수 (서버·C와 같음) */
export const MAX_PLACE_LOOKUP = 100;

/** PLC-05-02 후보 목록 (후보 ID 내림차순, 새 후보가 맨 위) */
export function getCandidates(tripId: number): Promise<CandidateResponse[]> {
  if (USE_MOCK) return mockGetCandidates(tripId);
  return api.get<CandidateResponse[]>(`/api/trips/${tripId}/candidates`);
}

/** PLC-05-02 보이는 카드의 장소 정보 (넘긴 순서대로, 최대 100개). 구글에서 못 받은 후보는 placeName이 null */
export function getCandidatePlaces(tripId: number, candidateIds: number[]): Promise<CandidateResponse[]> {
  if (USE_MOCK) return mockGetCandidatePlaces(tripId, candidateIds);
  return api.get<CandidateResponse[]>(`/api/trips/${tripId}/candidates/places`, { candidateIds: candidateIds.join(',') });
}

/**
 * PLC-05-01 후보 추가. 만든 후보를 돌려준다(구글 장소는 placeName이 null -> 화면이 검색 결과 이름을 그대로 씀).
 * 중복이면 ApiError(code = 'CANDIDATE_DUPLICATE', 409), 100개면 'CANDIDATE_LIMIT_EXCEEDED'(409)
 */
export function addCandidate(tripId: number, request: CandidateAddRequest): Promise<CandidateResponse> {
  if (USE_MOCK) return mockAddCandidate(tripId, request);
  return api.post<CandidateResponse>(`/api/trips/${tripId}/candidates`, request);
}

/** PLC-05-01 후보 삭제. 시간표에 일정이 있으면 ApiError(code = 'CANDIDATE_IN_SCHEDULE', 409) */
export function deleteCandidate(tripId: number, candidateId: number): Promise<void> {
  if (USE_MOCK) return mockDeleteCandidate(tripId, candidateId);
  return api.delete<void>(`/api/trips/${tripId}/candidates/${candidateId}`);
}

/** PLC-05-03 필수 방문 표시(true)·해제(false) */
export function setCandidateRequired(tripId: number, candidateId: number, required: boolean): Promise<void> {
  if (USE_MOCK) return mockSetCandidateRequired(tripId, candidateId, required);
  const path = `/api/trips/${tripId}/candidates/${candidateId}/required`;
  return required ? api.put<void>(path) : api.delete<void>(path);
}

// ===== SCH-01-01 시간표 · SCH-06-01 일정 저장 =====

/** 고정 상태 (SCH-04-02): 고정 안 함 / 날짜 고정 / 시간 고정(날짜 + 방문시간 + 체류시간) */
export type PinType = 'NONE' | 'DATE' | 'TIME';

/** 방문한 장소 = 그 방문의 공동 후보. 구글 장소는 placeName·address·category가 null(후보처럼 getCandidatePlaces로 채움) */
export interface VisitPlace {
  provider: CandidateProvider;
  placeId: string;
  placeName: string | null;
  address: string | null;
  lat: number | null;
  lng: number | null;
  category: PlaceCategory | null;
  required: boolean; // 필수 방문 (지도 핀 별)
}

/** 메모 (SCH-05-01). updatedBy가 null이면 수정자가 탈퇴함("탈퇴한 회원"). 닉네임은 A 기능이 생기면 */
export interface VisitMemo {
  content: string;
  updatedBy: number | null;
  updatedAt: string; // "2026-11-30T14:05:00" (서버 시각)
  version: number;
}

/** 방문 항목 하나 (시간표 카드 1장 = 지도 핀 1개) */
export interface VisitItem {
  visitId: number;
  candidateId: number;
  startTime: string; // "HH:mm" 현지 24시간
  stayMinutes: number;
  pinType: PinType;
  version: number;
  place: VisitPlace;
  memo: VisitMemo | null;
}

/** 일차 하나. 방문이 없으면 visits = [] ("이 날은 아직 일정이 없어요.") */
export interface TimetableDay {
  dayNo: number;
  date: string; // "2026-12-20"
  visits: VisitItem[]; // 방문시간 -> 추가된 순서. 목록 순서 = 순서 번호 = 지도 핀 번호
  /**
   * 구간 이동 정보 (C 공통 구간 형식, RTE-02-01). segments[i] = visits[i] -> visits[i+1] (방문 n개면 n-1개).
   * 새 구간·24시간 지난 구간은 status = 'CHECKING'으로 오고, 조회가 끝나면 ROUTE_SEGMENT 알림이 온다
   */
  segments: RouteSegmentInfo[];
}

/** SCH-01-01 여행 전체 시간표 */
export interface TimetableResponse {
  tripId: number;
  days: TimetableDay[];
}

/** 편집 동작 1건 (contracts/schedule.yaml ScheduleChange). 비운 칸은 지금 값 그대로 */
export type ScheduleChange =
  | { type: 'ADD'; candidateId: number; dayNo: number; startTime?: string; stayMinutes?: number } // 시간을 비우면 서버가 기본값
  | {
      type: 'UPDATE';
      visitId: number;
      dayNo?: number;
      startTime?: string;
      stayMinutes?: number;
      pinType?: PinType;
      releasePin?: boolean; // [풀고 저장]
    }
  | { type: 'DELETE'; visitId: number }
  | { type: 'MEMO_SAVE'; visitId: number; content: string }
  | { type: 'MEMO_DELETE'; visitId: number };

/** SCH-06-01 일정 저장 입력값 */
export interface ScheduleSaveRequest {
  requestKey: string; // 편집 동작마다 새로(newRequestKey), [다시 시도]는 같은 값
  changes: ScheduleChange[];
}

/** SCH-02-01 하루 방문 항목 최대 개수 */
export const MAX_VISITS_PER_DAY = 25;

/** 편집 동작 1번에 쓸 새 요청 식별값 */
export function newRequestKey(): string {
  return crypto.randomUUID();
}

/** SCH-01-01 여행 전체 시간표 (참여자 모두) */
export function getTimetable(tripId: number): Promise<TimetableResponse> {
  if (USE_MOCK) return mockGetTimetable(tripId);
  return api.get<TimetableResponse>(`/api/trips/${tripId}/schedule`);
}

/**
 * SCH-06-01 일정 저장. 성공하면 저장한 뒤의 여행 전체 시간표.
 * 실패 code: SCHEDULE_INVALID(400, fieldErrors) · VISIT_PINNED(409, fieldErrors) · VISIT_ALREADY_DELETED(409)
 *           · SCHEDULE_EDIT_PERMISSION_CHANGED(403) · RESOURCE_NOT_ACCESSIBLE(404)
 */
export function saveSchedule(tripId: number, request: ScheduleSaveRequest): Promise<TimetableResponse> {
  if (USE_MOCK) return mockSaveSchedule(tripId, request);
  return api.post<TimetableResponse>(`/api/trips/${tripId}/schedule`, request);
}

/**
 * RTE-02-01 구간 [다시 조회] (소유자·편집 참여자). 그 방문 -> 같은 날 다음 방문 구간. 보통 'CHECKING'을 돌려준다.
 * 그사이 그 구간이 없어졌으면 ApiError(code = 'RESOURCE_NOT_ACCESSIBLE', 404) -> 시간표를 다시 받는다
 */
export function refreshSegment(tripId: number, fromVisitId: number): Promise<RouteSegmentInfo> {
  if (USE_MOCK) return mockRefreshSegment(tripId, fromVisitId);
  return api.post<RouteSegmentInfo>(`/api/trips/${tripId}/schedule/segments/${fromVisitId}/refresh`);
}

// ===== 시간표 도우미 (화면 여러 곳에서 같이 씀) =====

/** "HH:mm" + 분 -> 끝나는 시각 "HH:mm" (자정을 넘으면 다음날 시각) */
export function endTimeOf(startTime: string, stayMinutes: number): string {
  const total = Number(startTime.slice(0, 2)) * 60 + Number(startTime.slice(3, 5)) + stayMinutes;
  const minutes = total % (24 * 60);
  return `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}`;
}

/** 구글 장소 이름 받기 상태 (카카오 장소는 저장된 이름을 바로 씀) */
export type PlaceNameLoad =
  | { status: 'loading' }
  | { status: 'loaded'; placeName: string; category: PlaceCategory | null }
  | { status: 'failed' };

/** 방문 장소의 카테고리: 카카오는 저장값, 구글은 받아 온 값 */
export function visitPlaceCategory(visit: VisitItem, placeNames: Map<number, PlaceNameLoad>): PlaceCategory | null {
  if (visit.place.category) return visit.place.category;
  const load = placeNames.get(visit.candidateId);
  return load?.status === 'loaded' ? load.category : null;
}

/** 방문의 장소명: 카카오는 저장된 이름, 구글은 받아 온 이름(받는 중·실패면 null) */
export function visitPlaceName(visit: VisitItem, placeNames: Map<number, PlaceNameLoad>): string | null {
  if (visit.place.placeName) return visit.place.placeName;
  const load = placeNames.get(visit.candidateId);
  return load?.status === 'loaded' ? load.placeName : null;
}
