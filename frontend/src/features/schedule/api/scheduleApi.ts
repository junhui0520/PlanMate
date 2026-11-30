/*
 * 일정·공동 후보·메모 서버 호출. 약속: contracts/schedule.yaml
 * 지금은 공동 후보(PLC-05-01·02·03)만 있다. 시간표·방문 일정·메모는 만들 때 더한다.
 * 가짜 데이터(USE_MOCK, trip/api/tripApi.ts)일 때는 trip/mockData.ts의 가짜 후보를 쓴다.
 */
import { api } from '../../../shared/api/client';
import type { PlaceCategory } from '../../place/api/placeApi';
import { USE_MOCK } from '../../trip/api/tripApi';
import {
  mockAddCandidate,
  mockDeleteCandidate,
  mockGetCandidatePlaces,
  mockGetCandidates,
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
  scheduled: boolean; // 이 후보로 만든 일정이 시간표에 있는지. false면 카드를 흐리게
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
