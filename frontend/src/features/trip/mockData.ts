/*
 * 가짜 데이터 (개발용). api/tripApi.ts의 USE_MOCK이 true일 때만 쓴다.
 * TODO(B): 로그인(ACC-02)과 도시 검색 client(C)가 생기면 이 파일을 지운다.
 *
 * 여행 만들기 실패 화면 확인용: 제목에 아래 글자를 넣으면 서버가 그 오류를 돌려준 것처럼 한다
 * - "[3개]": 활성 여행 3개 초과 (409 TRIP_LIMIT_EXCEEDED)
 * - "[실패]": 저장 실패 (500 TRIP_CREATE_FAILED)
 * - "[기간]": 시작일 범위 오류 (400 TRIP_START_DATE_OUT_OF_RANGE)
 *
 * 내 여행 목록 화면 확인용
 * - MOCK_TRIP_COUNT를 바꾸면 내 여행 수가 바뀐다.
 *   0: 여행 없음 화면 / 2: 2/3, [새 여행 만들기]로 생성 화면 이동 / 3: 3/3, 개수 초과 안내 창 / 12: 무한 스크롤
 * - 검색어에 "[실패]"를 넣으면 목록 조회 실패 (500)
 *
 * 여행 화면 확인용
 * - 목록 카드를 누르면 그 여행 정보. 주소를 /trips/999로 바꾸면 들어갈 수 없는 여행(404)
 * - 여행 설정 창에서 고친 제목·인원·기간은 새로고침 전까지 기억한다
 * - 고칠 때 제목에 "[실패]"를 넣으면 저장 실패(500), 조회 참여자(부산 당일치기)는 편집 권한 없음(403)
 * - 여행 삭제: 소유자 여행(제주)만 지울 수 있고, 지운 여행은 새로고침 전까지 목록·상세에서 빠진다
 *   제목에 "[실패]"가 들어간 여행은 삭제 실패(500)
 * - 휴지통: 지운 여행이 보이고 [복원]하면 목록으로 돌아온다. 제목에 "[만료]"가 들어간 여행은 보관 기간 지남(409)
 *
 * 메인 화면 확인용
 * - 로그인 없이 회원 메인을 보려면 MOCK_MEMBER_PREVIEW를 true로 (로그인 화면(A)·실제 서버를 켜기 전까지만)
 *   이때 커뮤니티 인기 여행(D 실제 서버)은 부르지 않는다
 */

// 회원 메인 미리 보기 (true면 로그인하지 않아도 회원 메인을 보여 준다)
export const MOCK_MEMBER_PREVIEW = false;

// 실시간 연결 미리 보기 (true면 가짜 데이터여도 여행 화면이 /api/ws에 연결을 시도한다)
// 서버를 끈 채로 켜면 "연결이 끊겼어요. 다시 연결하는 중..." -> 1·2·4·8·16·30초 재시도 -> "연결이 불안정해요." 순서를 볼 수 있다
export const MOCK_SYNC_PREVIEW = false;
import { ApiError } from '../../shared/api/client';
import type { PageResponse } from '../../shared/api/client';
import { addDays, todayIn } from '../../shared/utils/date';
import type { ShareState } from '../community/api/communityApi';
import type { RouteSegmentInfo } from '../route/api/routeApi';
import type {
  CandidateAddRequest,
  CandidateResponse,
  ScheduleSaveRequest,
  TimetableResponse,
  VisitItem,
} from '../schedule/api/scheduleApi';
import type {
  CityResponse,
  CitySearchResponse,
  TripCreateRequest,
  TripCreateResponse,
  TripCreationCheckResponse,
  TripDetailResponse,
  TripListQuery,
  TripListResponse,
  MainResponse,
  TrashListResponse,
  TripPeriodChangeRequest,
  TripUpdateRequest,
} from './api/tripApi';

// 서버를 부른 것처럼 잠깐 기다린다 (버튼 '...중' 표시를 눈으로 확인하려고)
function wait(ms = 400): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

// 검색에 쓸 도시 목록 (검색 결과 + 선택했을 때 돌려줄 도시 정보)
const MOCK_CITIES: (CitySearchResponse & Omit<CityResponse, 'cityId'>)[] = [
  { cityId: 1, cityName: '서울', countryName: '대한민국', nameKo: '서울', nameEn: 'Seoul', countryCode: 'KR', timezone: 'Asia/Seoul', utcOffset: '+09:00', mapProvider: 'KAKAO', centerLat: 37.5665, centerLng: 126.978 },
  { cityId: 2, cityName: '제주', countryName: '대한민국', nameKo: '제주', nameEn: 'Jeju', countryCode: 'KR', timezone: 'Asia/Seoul', utcOffset: '+09:00', mapProvider: 'KAKAO', centerLat: 33.4996, centerLng: 126.5312 },
  { cityId: 3, cityName: '부산', countryName: '대한민국', nameKo: '부산', nameEn: 'Busan', countryCode: 'KR', timezone: 'Asia/Seoul', utcOffset: '+09:00', mapProvider: 'KAKAO', centerLat: 35.1796, centerLng: 129.0756 },
  { cityId: 4, cityName: '도쿄', countryName: '일본', nameKo: '도쿄', nameEn: 'Tokyo', countryCode: 'JP', timezone: 'Asia/Tokyo', utcOffset: '+09:00', mapProvider: 'GOOGLE', centerLat: 35.6764, centerLng: 139.65 },
  { cityId: 5, cityName: '오사카', countryName: '일본', nameKo: '오사카', nameEn: 'Osaka', countryCode: 'JP', timezone: 'Asia/Tokyo', utcOffset: '+09:00', mapProvider: 'GOOGLE', centerLat: 34.6937, centerLng: 135.5023 },
  { cityId: 6, cityName: '파리', countryName: '프랑스', nameKo: '파리', nameEn: 'Paris', countryCode: 'FR', timezone: 'Europe/Paris', utcOffset: '+01:00', mapProvider: 'GOOGLE', centerLat: 48.8566, centerLng: 2.3522 },
  { cityId: 7, cityName: '호놀룰루', countryName: '미국', nameKo: '호놀룰루', nameEn: 'Honolulu', countryCode: 'US', timezone: 'Pacific/Honolulu', utcOffset: '-10:00', mapProvider: 'GOOGLE', centerLat: 21.3099, centerLng: -157.8581 },
];

// 내 여행 수 (위 설명 참고). 실제 서버에서는 활성 여행이 최대 3개라 12는 화면 확인용
const MOCK_TRIP_COUNT: 0 | 2 | 3 | 12 = 3;

export async function mockCheckTripCreatable(): Promise<TripCreationCheckResponse> {
  await wait();
  const count = mockTrips().length; // 휴지통으로 옮긴 여행은 빠진다
  if (count >= 3) {
    throw new ApiError(409, 'TRIP_LIMIT_EXCEEDED', [], '참여 중인 여행을 포함해 여행은 최대 3개까지 가질 수 있어요. 기존 여행을 삭제하거나 나가면 더 만들 수 있어요.');
  }
  return { activeTripCount: count, maxTripCount: 3 };
}

// 설정 창에서 고친 제목·인원·기간 (여행 ID별)
const mockEdits = new Map<number, Partial<TripListResponse>>();
// 휴지통으로 옮긴 여행 ID -> 삭제 시각 (목록·상세에서 빠짐)
const mockTrashed = new Map<number, Date>();
// 영구 삭제한 여행 ID (어디에도 나오지 않음, 새로고침하면 처음으로)
const mockPurged = new Set<number>();

// "2026-11-29T21:15:30" (서버 기록 시각과 같은 모양, 브라우저 시각 기준)
function toLocalDateTime(date: Date): string {
  const p = (n: number) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${p(date.getMonth() + 1)}-${p(date.getDate())}T${p(date.getHours())}:${p(date.getMinutes())}:${p(date.getSeconds())}`;
}

// 가짜 내 여행 (날짜는 서울 오늘 기준으로 만든다). 배열 앞쪽이 최근에 만든 여행
// 휴지통 여행까지 모두 (휴지통 목록·복원용)
function allMockTrips(): (TripListResponse & { nameEn: string })[] {
  const today = todayIn('Asia/Seoul');
  const base: (TripListResponse & { nameEn: string })[] = [
    // 진행 중 (어제 ~ 내일) -> '다가오는 여행' + "여행 중"
    // 소유자 + 커뮤니티 공개 중 -> 카드 "공개", 여행 화면 [공유하기] 꺼짐
    { tripId: 3, title: '제주 2박 3일', cityName: '제주', nameEn: 'Jeju', startDate: addDays(today, -1), endDate: addDays(today, 1), peopleCount: 3, myRole: 'OWNER', traveling: true, shareStatus: 'PUBLIC', publicPostId: 1 },
    // 다가오는 여행
    { tripId: 2, title: '도쿄 3박 4일 가족여행', cityName: '도쿄', nameEn: 'Tokyo', startDate: addDays(today, 20), endDate: addDays(today, 23), peopleCount: 4, myRole: 'EDITOR', traveling: false, shareStatus: null, publicPostId: null },
    // 지난 여행
    { tripId: 1, title: '부산 당일치기', cityName: '부산', nameEn: 'Busan', startDate: addDays(today, -30), endDate: addDays(today, -30), peopleCount: 2, myRole: 'VIEWER', traveling: false, shareStatus: null, publicPostId: null },
  ];
  // 설정 창에서 고친 값 반영 (새로고침하면 처음으로)
  for (const trip of base) {
    Object.assign(trip, mockEdits.get(trip.tripId));
    trip.traveling = trip.startDate <= today && today <= trip.endDate; // 기간을 바꾸면 "여행 중"도 다시 계산
  }
  if (MOCK_TRIP_COUNT <= 3) return base.slice(0, MOCK_TRIP_COUNT).filter((t) => !mockPurged.has(t.tripId));
  // 12개: 다가오는 여행을 더 만든다 (ID가 클수록 최근)
  const extra = Array.from({ length: MOCK_TRIP_COUNT - 3 }, (_, i) => ({
    tripId: 100 - i,
    title: `오사카 여행 ${i + 1}`,
    cityName: '오사카',
    nameEn: 'Osaka',
    startDate: addDays(today, 40 + i),
    endDate: addDays(today, 41 + i),
    peopleCount: 1,
    myRole: 'OWNER' as const,
    traveling: false,
    shareStatus: 'NONE' as const, // 공유한 적 없음 -> 카드 "비공개"
    publicPostId: null,
  }));
  return [...extra, ...base].filter((t) => !mockPurged.has(t.tripId));
}

// 내 활성 여행 (휴지통 여행은 빠짐)
function mockTrips(): (TripListResponse & { nameEn: string })[] {
  return allMockTrips().filter((t) => !mockTrashed.has(t.tripId));
}

// TRP-02-01 서버와 같은 규칙: 탭·검색(제목·도시명 한·영, 대소문자 무시) -> 마지막 카드 다음부터 10개
export async function mockGetMyTrips(query: TripListQuery): Promise<PageResponse<TripListResponse>> {
  await wait(600);
  const keyword = (query.q ?? '').trim().toLowerCase();
  if (keyword.includes('[실패]')) {
    throw new ApiError(500, 'INTERNAL_SERVER_ERROR', [], '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.');
  }
  const today = todayIn('Asia/Seoul');
  const matched = mockTrips()
    .filter((t) => {
      const upcoming = t.endDate >= today; // "YYYY-MM-DD"는 글자 비교로 날짜 순서를 알 수 있음
      if (query.tab === 'UPCOMING' && !upcoming) return false;
      if (query.tab === 'PAST' && upcoming) return false;
      return (
        keyword === '' ||
        t.title.toLowerCase().includes(keyword) ||
        t.cityName.includes(keyword) ||
        t.nameEn.toLowerCase().includes(keyword)
      );
    })
    .map(({ nameEn: _nameEn, ...card }) => card);
  const start = query.after === undefined ? 0 : matched.findIndex((t) => t.tripId === query.after) + 1;
  const rest = matched.slice(start);
  return {
    content: rest.slice(0, 10),
    page: query.page ?? 0,
    size: 10,
    totalElements: matched.length,
    totalPages: Math.ceil(matched.length / 10),
    hasNext: rest.length > 10,
  };
}

// 도시명(한·영)·국가명에 검색어가 들어 있으면 결과, 최대 3개
export async function mockSearchCities(keyword: string): Promise<CitySearchResponse[]> {
  await wait(300);
  const q = keyword.trim().toLowerCase();
  return MOCK_CITIES.filter(
    (c) => c.cityName.includes(q) || c.nameEn.toLowerCase().includes(q) || c.countryName.includes(q),
  )
    .slice(0, 3)
    .map(({ cityId, cityName, countryName }) => ({ cityId, cityName, countryName }));
}

export async function mockSelectCity(cityId: number): Promise<CityResponse> {
  await wait(300);
  const city = MOCK_CITIES.find((c) => c.cityId === cityId)!;
  const { nameKo, nameEn, countryCode, timezone, utcOffset, mapProvider, centerLat, centerLng } = city;
  return { cityId, nameKo, nameEn, countryCode, timezone, utcOffset, mapProvider, centerLat, centerLng };
}

export async function mockCreateTrip(request: TripCreateRequest): Promise<TripCreateResponse> {
  await wait(800);
  console.info('[mock] 여행 생성 요청', request);
  if (request.title.includes('[3개]')) {
    throw new ApiError(409, 'TRIP_LIMIT_EXCEEDED', [], '참여 중인 여행을 포함해 여행은 최대 3개까지 가질 수 있어요. 기존 여행을 삭제하거나 나가면 더 만들 수 있어요.');
  }
  if (request.title.includes('[실패]')) {
    throw new ApiError(500, 'TRIP_CREATE_FAILED', [], '여행을 만들지 못했어요. 잠시 후 다시 시도해 주세요.');
  }
  if (request.title.includes('[기간]')) {
    throw new ApiError(400, 'TRIP_START_DATE_OUT_OF_RANGE', [], '시작일은 오늘부터 1년 후까지 고를 수 있어요.');
  }
  return { tripId: 1 };
}

// TRP-02-02 여행 상세: 목록의 가짜 여행이면 그 정보, 아니면 들어갈 수 없음(404)
// 주소를 /trips/999처럼 바꾸면 "이 여행에 더 이상 접근할 수 없어요." 창을 볼 수 있다
export async function mockGetTripDetail(tripId: number): Promise<TripDetailResponse> {
  await wait(500);
  // 휴지통으로 옮긴 가짜 여행: 가짜 데이터의 내 여행 삭제는 소유자만 되므로 소유자 응답 (TRP-02-02)
  if (mockTrashed.has(tripId)) {
    throw new ApiError(404, 'TRIP_IN_TRASH', [], '휴지통에 있는 여행이에요.');
  }
  const trip = mockTrips().find((t) => t.tripId === tripId);
  const index = MOCK_CITIES.findIndex((c) => c.nameKo === trip?.cityName);
  if (!trip || index < 0) {
    throw new ApiError(404, 'RESOURCE_NOT_ACCESSIBLE', [], '이미 삭제되었거나 볼 수 없는 내용이에요.');
  }
  const { nameKo, nameEn, countryCode, timezone, utcOffset, mapProvider, centerLat, centerLng } = MOCK_CITIES[index];
  const days = [];
  for (let date = trip.startDate, dayNo = 1; date <= trip.endDate; date = addDays(date, 1), dayNo++) {
    days.push({ dayNo, dayDate: date });
  }
  return {
    tripId: trip.tripId,
    title: trip.title,
    city: { cityId: index + 1, nameKo, nameEn, countryCode, timezone, utcOffset, mapProvider, centerLat, centerLng },
    startDate: trip.startDate,
    endDate: trip.endDate,
    peopleCount: trip.peopleCount,
    travelMode: 'TRANSIT_WALK',
    myRole: trip.myRole,
    days,
    otherParticipantCount: Math.max(trip.peopleCount - 1, 0), // 가짜: 인원 - 1
  };
}

// TRP-03-01·03, PLC-05 공통: 조회 참여자면 403
function mockRequireEditor(tripId: number): void {
  const trip = mockTrips().find((t) => t.tripId === tripId);
  if (!trip) throw new ApiError(404, 'RESOURCE_NOT_ACCESSIBLE', [], '이미 삭제되었거나 볼 수 없는 내용이에요.');
  if (trip.myRole === 'VIEWER') throw new ApiError(403, 'EDIT_PERMISSION_DENIED', [], '편집 권한이 없어요.');
}

// TRP-03-01 제목·인원 바로 저장
export async function mockUpdateTripInfo(tripId: number, request: TripUpdateRequest): Promise<TripDetailResponse> {
  await wait(600);
  mockRequireEditor(tripId);
  if (request.title.includes('[실패]')) {
    throw new ApiError(500, 'INTERNAL_SERVER_ERROR', [], '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.');
  }
  mockEdits.set(tripId, { ...mockEdits.get(tripId), title: request.title, peopleCount: request.peopleCount });
  return mockGetTripDetail(tripId);
}

// TRP-03-03 기간 변경 (지금은 방문 항목이 없어서 일차만 새로 만든다)
export async function mockChangeTripPeriod(tripId: number, request: TripPeriodChangeRequest): Promise<TripDetailResponse> {
  await wait(600);
  mockRequireEditor(tripId);
  mockEdits.set(tripId, { ...mockEdits.get(tripId), startDate: request.startDate, endDate: request.endDate });
  mockVisits.set(tripId, []); // 서버처럼 일정(방문·메모)을 모두 비운다. 후보는 그대로
  return mockGetTripDetail(tripId);
}

// TRP-05-01 여행 삭제 (소유자만)
export async function mockDeleteTrip(tripId: number): Promise<void> {
  await wait(600);
  const trip = mockTrips().find((t) => t.tripId === tripId);
  if (!trip) throw new ApiError(404, 'RESOURCE_NOT_ACCESSIBLE', [], '이미 삭제되었거나 볼 수 없는 내용이에요.');
  if (trip.myRole !== 'OWNER') throw new ApiError(403, 'TRIP_DELETE_OWNER_ONLY', [], '여행 삭제는 소유자만 할 수 있어요.');
  if (trip.title.includes('[실패]')) throw new ApiError(500, 'TRIP_DELETE_FAILED', [], '삭제하지 못했어요. 다시 시도해 주세요.');
  mockTrashed.set(tripId, new Date());
}

// TRP-05-02 휴지통 목록 (가짜 여행 중 휴지통에 있는 것, 삭제 시각 최신순)
export async function mockGetTrash(): Promise<TrashListResponse[]> {
  await wait(500);
  return allMockTrips()
    .filter((t) => mockTrashed.has(t.tripId))
    .map((t) => {
      const deletedAt = mockTrashed.get(t.tripId) as Date;
      const purgeAt = new Date(deletedAt.getTime() + 7 * 24 * 60 * 60 * 1000);
      return {
        tripId: t.tripId,
        title: t.title,
        cityName: t.cityName,
        startDate: t.startDate,
        endDate: t.endDate,
        deletedAt: toLocalDateTime(deletedAt),
        purgeAt: toLocalDateTime(purgeAt),
      };
    })
    .sort((a, b) => b.deletedAt.localeCompare(a.deletedAt));
}

// TRP-05-03 복원
export async function mockRestoreTrip(tripId: number): Promise<void> {
  await wait(600);
  const trip = allMockTrips().find((t) => t.tripId === tripId);
  if (!trip || !mockTrashed.has(tripId)) {
    throw new ApiError(404, 'RESOURCE_NOT_ACCESSIBLE', [], '이미 삭제되었거나 볼 수 없는 내용이에요.');
  }
  if (trip.title.includes('[만료]')) {
    throw new ApiError(409, 'TRIP_RESTORE_EXPIRED', [], '보관 기간이 지나 복원할 수 없어요.');
  }
  if (mockTrips().length >= 3) {
    throw new ApiError(409, 'TRIP_RESTORE_LIMIT_EXCEEDED', [], '참여 중인 여행을 포함해 여행은 최대 3개까지 가질 수 있어요. 다른 여행을 삭제하거나 나간 뒤 복원해 주세요.');
  }
  mockTrashed.delete(tripId);
}

// PUB-01-01 [공유하기] 상태 (소유자 여행만 있다고 보고 카드 값 그대로)
export async function mockGetShareStatus(tripId: number): Promise<ShareState> {
  await wait(300);
  return mockTrips().find((t) => t.tripId === tripId)?.shareStatus ?? 'NONE';
}

// TRP-05-05 휴지통 비우기: 휴지통 여행 전부 영구 삭제. 제목에 "[실패]"가 있는 여행만 남기고 실패 응답 (나머지는 지워짐)
export async function mockEmptyTrash(): Promise<void> {
  await wait(800);
  let failed = false;
  for (const trip of allMockTrips().filter((t) => mockTrashed.has(t.tripId))) {
    if (trip.title.includes('[실패]')) {
      failed = true;
      continue;
    }
    mockTrashed.delete(trip.tripId);
    mockPurged.add(trip.tripId);
  }
  if (failed) throw new ApiError(500, 'TRASH_EMPTY_FAILED', [], '휴지통을 비우지 못했어요. 다시 시도해 주세요.');
}

// TRP-05-05 개별 영구 삭제. 제목에 "[실패]"가 있으면 실패 응답
export async function mockPurgeTrip(tripId: number): Promise<void> {
  await wait(600);
  const trip = allMockTrips().find((t) => t.tripId === tripId);
  if (!trip || !mockTrashed.has(tripId)) {
    throw new ApiError(404, 'RESOURCE_NOT_ACCESSIBLE', [], '이미 삭제되었거나 볼 수 없는 내용이에요.');
  }
  if (trip.title.includes('[실패]')) throw new ApiError(500, 'TRIP_PURGE_FAILED', [], '삭제하지 못했어요. 다시 시도해 주세요.');
  mockTrashed.delete(tripId);
  mockPurged.add(tripId);
}

// TRP-02-03 다가오는 여행: 종료일 >= 오늘인 여행 중 시작일이 가장 가까운 1개
export async function mockGetMain(): Promise<MainResponse> {
  await wait(500);
  const today = todayIn('Asia/Seoul');
  const next = mockTrips()
    .filter((t) => t.endDate >= today)
    .sort((a, b) => a.startDate.localeCompare(b.startDate) || a.tripId - b.tripId)[0];
  if (!next) return { upcomingTrip: null };
  const traveling = next.startDate <= today;
  const daysLeft = traveling ? null : Math.round((Date.parse(next.startDate) - Date.parse(today)) / 86_400_000);
  return {
    upcomingTrip: {
      tripId: next.tripId,
      title: next.title,
      cityName: next.cityName,
      startDate: next.startDate,
      endDate: next.endDate,
      peopleCount: next.peopleCount,
      myRole: next.myRole,
      traveling,
      daysLeft,
      visitCount: null,
      candidateCount: null,
      checklistDone: null,
      checklistTotal: null,
    },
  };
}

// ===== PLC-05 공동 후보 (가짜) =====
// scheduled(일정에 있는지)는 아래 가짜 시간표(mockVisits)로 매번 계산한다
// 제주(3, 소유자·카카오): 이름이 저장돼 있음 / 도쿄(2, 편집·구글): 이름이 비어 있어 보이는 카드만 다시 받음
// 부산(1, 조회·카카오): 조회 참여자 화면 확인용. 구글 장소 ID에 "fail"이 있으면 다시 받기 실패
let mockCandidateSeq = 400;
const mockCandidates = new Map<number, CandidateResponse[]>([
  [3, [
    { candidateId: 303, provider: 'KAKAO', placeId: 'kakao-303', placeName: '동문재래시장', address: '제주 제주시 관덕로14길 20', lat: 33.5118, lng: 126.5283, category: 'FOOD', required: false, addedBy: 1, addedByNickname: '하영', scheduled: true },
    { candidateId: 302, provider: 'KAKAO', placeId: 'kakao-302', placeName: '우도', address: '제주 제주시 우도면', lat: 33.5064, lng: 126.9543, category: 'ATTRACTION', required: false, addedBy: 2, addedByNickname: '지은', scheduled: true },
    { candidateId: 301, provider: 'KAKAO', placeId: 'kakao-301', placeName: '성산일출봉', address: '제주 서귀포시 성산읍 성산리 1', lat: 33.4581, lng: 126.9426, category: 'ATTRACTION', required: true, addedBy: 1, addedByNickname: '하영', scheduled: false },
  ]],
  [2, [
    { candidateId: 203, provider: 'GOOGLE', placeId: 'ChIJ-fail-203', placeName: null, address: null, lat: 35.6595, lng: 139.7005, category: null, required: false, addedBy: 1, addedByNickname: '하영', scheduled: false },
    { candidateId: 202, provider: 'GOOGLE', placeId: 'ChIJ-202', placeName: null, address: null, lat: 35.6586, lng: 139.7454, category: null, required: true, addedBy: 2, addedByNickname: '지은', scheduled: true },
    { candidateId: 201, provider: 'GOOGLE', placeId: 'ChIJ-201', placeName: null, address: null, lat: 35.7148, lng: 139.7967, category: null, required: false, addedBy: 1, addedByNickname: '하영', scheduled: false },
  ]],
  [1, [
    { candidateId: 101, provider: 'KAKAO', placeId: 'kakao-101', placeName: '해운대해수욕장', address: '부산 해운대구 우동', lat: 35.1587, lng: 129.1604, category: 'ATTRACTION', required: true, addedBy: 1, addedByNickname: '하영', scheduled: true },
  ]],
]);
// 구글에서 "다시 받은" 이름 (가짜)
const MOCK_GOOGLE_NAMES: Record<string, { placeName: string; address: string; category: CandidateResponse['category'] }> = {
  'ChIJ-201': { placeName: '센소지', address: '2 Chome-3-1 Asakusa, Taito City, Tokyo', category: 'ATTRACTION' },
  'ChIJ-202': { placeName: '도쿄 타워', address: '4 Chome-2-8 Shibakoen, Minato City, Tokyo', category: 'ATTRACTION' },
};

function mockCandidateList(tripId: number): CandidateResponse[] {
  if (!mockTrips().some((t) => t.tripId === tripId)) {
    throw new ApiError(404, 'RESOURCE_NOT_ACCESSIBLE', [], '이미 삭제되었거나 볼 수 없는 내용이에요.');
  }
  const list = mockCandidates.get(tripId) ?? [];
  mockCandidates.set(tripId, list);
  return list;
}

export async function mockGetCandidates(tripId: number): Promise<CandidateResponse[]> {
  await wait(500);
  return mockCandidateList(tripId).map((c) => ({ ...c, scheduled: mockIsScheduled(tripId, c.candidateId) }));
}

export async function mockGetCandidatePlaces(tripId: number, candidateIds: number[]): Promise<CandidateResponse[]> {
  await wait(700);
  const list = mockCandidateList(tripId);
  return candidateIds
    .map((id) => list.find((c) => c.candidateId === id))
    .filter((c): c is CandidateResponse => c !== undefined)
    .map((c) => ({ ...c, scheduled: mockIsScheduled(tripId, c.candidateId) }))
    .map((c) => (c.provider === 'GOOGLE' ? { ...c, ...MOCK_GOOGLE_NAMES[c.placeId] } : c));
}

export async function mockAddCandidate(tripId: number, request: CandidateAddRequest): Promise<CandidateResponse> {
  await wait(500);
  mockRequireEditor(tripId);
  const list = mockCandidateList(tripId);
  if (list.some((c) => c.provider === request.provider && c.placeId === request.placeId)) {
    throw new ApiError(409, 'CANDIDATE_DUPLICATE', [], '이미 이 여행 후보에 있는 장소예요.');
  }
  if (list.length >= 100) throw new ApiError(409, 'CANDIDATE_LIMIT_EXCEEDED', [], '후보는 최대 100개까지 추가할 수 있어요.');
  const google = request.provider === 'GOOGLE';
  const created: CandidateResponse = {
    candidateId: ++mockCandidateSeq,
    provider: request.provider,
    placeId: request.placeId,
    placeName: google ? null : request.placeName,
    address: google ? null : request.address,
    lat: request.lat,
    lng: request.lng,
    category: google ? null : request.category,
    required: false,
    addedBy: 1,
    addedByNickname: '하영',
    scheduled: false,
  };
  list.unshift(created);
  return { ...created };
}

export async function mockDeleteCandidate(tripId: number, candidateId: number): Promise<void> {
  await wait(500);
  mockRequireEditor(tripId);
  const list = mockCandidateList(tripId);
  const index = list.findIndex((c) => c.candidateId === candidateId);
  if (index < 0) throw new ApiError(404, 'RESOURCE_NOT_ACCESSIBLE', [], '이미 삭제되었거나 볼 수 없는 내용이에요.');
  if (mockIsScheduled(tripId, candidateId)) {
    throw new ApiError(409, 'CANDIDATE_IN_SCHEDULE', [], '이 장소의 일정이 시간표에 있어서 후보에서 삭제할 수 없어요. 시간표에서 일정을 먼저 삭제해 주세요.');
  }
  list.splice(index, 1);
}

export async function mockSetCandidateRequired(tripId: number, candidateId: number, required: boolean): Promise<void> {
  await wait(400);
  mockRequireEditor(tripId);
  const candidate = mockCandidateList(tripId).find((c) => c.candidateId === candidateId);
  if (!candidate) throw new ApiError(404, 'RESOURCE_NOT_ACCESSIBLE', [], '이미 삭제되었거나 볼 수 없는 내용이에요.');
  candidate.required = required;
}

// ===== SCH-01-01 시간표 · SCH-06-01 일정 저장 (가짜) =====
// 제주(3, 소유자): 1일차 우도(시간 고정·메모) + 동문재래시장, 2·3일차 비어 있음
// 도쿄(2, 편집): 1일차 도쿄 타워(날짜 고정) / 부산(1, 조회): 1일차 해운대(메모)
type MockVisit = Omit<VisitItem, 'place'> & { dayNo: number };
let mockVisitSeq = 600;
const mockVisits = new Map<number, MockVisit[]>([
  [3, [
    { visitId: 501, candidateId: 302, dayNo: 1, startTime: '10:00', stayMinutes: 180, pinType: 'TIME', version: 2,
      memo: { content: '배 시간 확인하기\n왕복 표 미리 사기', updatedBy: 2, updatedByNickname: '지은', updatedAt: '2026-11-30T14:05:00', version: 1 } },
    { visitId: 502, candidateId: 303, dayNo: 1, startTime: '13:30', stayMinutes: 90, pinType: 'NONE', version: 1, memo: null },
  ]],
  [2, [
    { visitId: 401, candidateId: 202, dayNo: 1, startTime: '14:00', stayMinutes: 90, pinType: 'DATE', version: 1, memo: null },
  ]],
  [1, [
    { visitId: 301, candidateId: 101, dayNo: 1, startTime: '09:00', stayMinutes: 120, pinType: 'NONE', version: 1,
      memo: { content: '파라솔 자리 일찍 잡기', updatedBy: null, updatedByNickname: null, updatedAt: '2026-10-28T09:12:00', version: 3 } },
  ]],
]);

function mockVisitList(tripId: number): MockVisit[] {
  mockCandidateList(tripId); // 없는 여행이면 404
  const list = mockVisits.get(tripId) ?? [];
  mockVisits.set(tripId, list);
  return list;
}

function mockIsScheduled(tripId: number, candidateId: number): boolean {
  return (mockVisits.get(tripId) ?? []).some((v) => v.candidateId === candidateId);
}

function mockDayCount(tripId: number): number {
  const trip = mockTrips().find((t) => t.tripId === tripId);
  if (!trip) return 0;
  let count = 0;
  for (let date = trip.startDate; date <= trip.endDate; date = addDays(date, 1)) count++;
  return count;
}

// 시간표 순서: 일차 -> 방문시간 -> 방문 항목 ID
function mockSortVisits(list: MockVisit[]): void {
  list.sort((a, b) => a.dayNo - b.dayNo || a.startTime.localeCompare(b.startTime) || a.visitId - b.visitId);
}

// 구간 (가짜): 직선거리로 이동시간을 흉내 낸다. 우도 -> 다음 장소는 '미확인'([다시 조회] 확인용, 다시 조회하면 확인됨)
const mockRefreshed = new Set<string>();
function mockSegment(tripId: number, from: MockVisit, to: MockVisit, fromC: CandidateResponse, toC: CandidateResponse): RouteSegmentInfo {
  const key = `${tripId}:${from.visitId}:${to.visitId}`;
  const base = {
    fromVisitId: from.visitId, toVisitId: to.visitId, provider: fromC.provider, fromPlaceId: fromC.placeId,
    toPlaceId: toC.placeId, path: [] as { lat: number; lng: number }[], transitSummary: null, fareAmount: null,
    fareCurrency: null, fareBasis: null, fetchedAt: null, departTimeApplied: false,
  };
  if (fromC.candidateId === 302 && !mockRefreshed.has(key)) {
    return { ...base, travelMode: null, status: 'UNKNOWN', durationMin: null, distanceM: null, source: null };
  }
  const km = Math.hypot(((fromC.lat ?? 0) - (toC.lat ?? 0)) * 111, ((fromC.lng ?? 0) - (toC.lng ?? 0)) * 89);
  const walk = km <= 0.7;
  return {
    ...base,
    travelMode: walk ? 'WALK' : 'TRANSIT_WALK',
    status: 'CONFIRMED',
    durationMin: Math.max(5, Math.round(walk ? km * 15 : km * 3 + 10)),
    distanceM: Math.round(km * 1000),
    transitSummary: walk ? null : '버스 201 → 버스 711 · 환승 1회',
    // 교통비 (RTE-03-01): 대중교통은 1인 요금 예시, 도보는 C가 "0원"으로 보여 줌
    ...(walk
      ? {}
      : fromC.provider === 'GOOGLE'
        ? { fareAmount: 210, fareCurrency: 'JPY', fareBasis: 'PER_PERSON' as const }
        : { fareAmount: 1500, fareCurrency: 'KRW', fareBasis: 'PER_PERSON' as const }),
    path: [{ lat: fromC.lat ?? 0, lng: fromC.lng ?? 0 }, { lat: toC.lat ?? 0, lng: toC.lng ?? 0 }],
    source: fromC.provider === 'GOOGLE' ? 'GOOGLE' : 'KAKAO',
  };
}

export async function mockRefreshSegment(tripId: number, fromVisitId: number): Promise<RouteSegmentInfo> {
  await wait(400);
  mockRequireEditor(tripId);
  const day = mockTimetable(tripId).days.find((d) => d.segments.some((s) => s.fromVisitId === fromVisitId));
  const segment = day?.segments.find((s) => s.fromVisitId === fromVisitId);
  if (!segment) throw new ApiError(404, 'RESOURCE_NOT_ACCESSIBLE', [], '이미 삭제되었거나 볼 수 없는 내용이에요.');
  mockRefreshed.add(`${tripId}:${segment.fromVisitId}:${segment.toVisitId}`);
  return mockTimetable(tripId).days.flatMap((d) => d.segments).find((s) => s.fromVisitId === fromVisitId)!;
}

function mockTimetable(tripId: number): TimetableResponse {
  const trip = mockTrips().find((t) => t.tripId === tripId);
  const visits = mockVisitList(tripId);
  mockSortVisits(visits);
  const candidates = mockCandidateList(tripId);
  const days = [];
  for (let date = trip!.startDate, dayNo = 1; date <= trip!.endDate; date = addDays(date, 1), dayNo++) {
    const no = dayNo;
    const dayVisits = visits.filter((v) => v.dayNo === no);
    const byId = (id: number) => candidates.find((candidate) => candidate.candidateId === id)!;
    days.push({
      dayNo: no,
      date,
      segments: dayVisits.slice(1).map((to, i) => mockSegment(tripId, dayVisits[i], to, byId(dayVisits[i].candidateId), byId(to.candidateId))),
      visits: visits
        .filter((v) => v.dayNo === no)
        .map((v) => {
          const c = candidates.find((candidate) => candidate.candidateId === v.candidateId)!;
          return {
            ...v,
            memo: v.memo ? { ...v.memo } : null,
            place: {
              provider: c.provider, placeId: c.placeId, placeName: c.placeName, address: c.address,
              lat: c.lat, lng: c.lng, category: c.category, required: c.required,
            },
          };
        }),
    });
  }
  return { tripId, days };
}

export async function mockGetTimetable(tripId: number): Promise<TimetableResponse> {
  await wait(500);
  return mockTimetable(tripId);
}

const MOCK_STAY: Partial<Record<NonNullable<CandidateResponse['category']>, number>> = {
  ATTRACTION: 180, FOOD: 90, CAFE: 60, SHOPPING: 90, ETC: 60,
};
const toMinutes = (hhmm: string) => Number(hhmm.slice(0, 2)) * 60 + Number(hhmm.slice(3, 5));
const toHhMm = (minutes: number) => `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}`;
const isStartTime = (value: string) => /^([01]\d|2[0-3]):[0-5]\d$/.test(value) && toMinutes(value) % 5 === 0;
const isStay = (value: number) => Number.isInteger(value) && value >= 10 && value <= 720 && value % 5 === 0;

/** 서버 ScheduleSaveService와 같은 규칙을 간단히 흉내 낸다(하나라도 오류면 아무것도 저장하지 않음) */
export async function mockSaveSchedule(tripId: number, request: ScheduleSaveRequest): Promise<TimetableResponse> {
  await wait(500);
  const trip = mockTrips().find((t) => t.tripId === tripId);
  if (!trip) throw new ApiError(404, 'RESOURCE_NOT_ACCESSIBLE', [], '이미 삭제되었거나 볼 수 없는 내용이에요.');
  if (trip.myRole === 'VIEWER') {
    throw new ApiError(403, 'SCHEDULE_EDIT_PERMISSION_CHANGED', [], '편집 권한이 바뀌어 저장할 수 없어요.');
  }
  const candidates = mockCandidateList(tripId);
  const dayCount = mockDayCount(tripId);
  const work = mockVisitList(tripId).map((v) => ({ ...v, memo: v.memo ? { ...v.memo } : null }));
  const invalid: { field: string; message: string }[] = [];
  const pinned: { field: string; message: string }[] = [];
  const touched = new Map<MockVisit, string>();

  request.changes.forEach((change, index) => {
    const field = `changes[${index}]`;
    if (change.type === 'ADD') {
      const candidate = candidates.find((c) => c.candidateId === change.candidateId);
      if (!candidate || change.dayNo < 1 || change.dayNo > dayCount) {
        invalid.push({ field, message: '입력값을 확인해 주세요.' });
        return;
      }
      const sameDay = work.filter((v) => v.dayNo === change.dayNo);
      mockSortVisits(sameDay);
      const last = sameDay[sameDay.length - 1];
      const end = last ? Math.ceil((toMinutes(last.startTime) + last.stayMinutes) / 5) * 5 : toMinutes('09:00');
      const category = candidate.provider === 'GOOGLE' ? MOCK_GOOGLE_NAMES[candidate.placeId]?.category : candidate.category;
      const visit: MockVisit = {
        visitId: ++mockVisitSeq,
        candidateId: candidate.candidateId,
        dayNo: change.dayNo,
        startTime: change.startTime ?? toHhMm(Math.min(end, toMinutes('23:55'))),
        stayMinutes: change.stayMinutes ?? (category ? (MOCK_STAY[category] ?? 30) : 30),
        pinType: 'NONE',
        version: 1,
        memo: null,
      };
      work.push(visit);
      touched.set(visit, field);
      return;
    }
    const visit = work.find((v) => v.visitId === change.visitId);
    if (!visit) throw new ApiError(409, 'VISIT_ALREADY_DELETED', [], '이미 삭제된 일정이라 저장할 수 없어요.');
    if (change.type === 'DELETE') {
      if (visit.pinType !== 'NONE') {
        pinned.push({ field, message: '고정을 해제한 뒤 삭제할 수 있어요.' });
        return;
      }
      work.splice(work.indexOf(visit), 1);
      return;
    }
    if (change.type === 'MEMO_SAVE' || change.type === 'MEMO_DELETE') {
      const content = change.type === 'MEMO_SAVE' ? change.content : '';
      if ([...content].length > 1000) {
        invalid.push({ field, message: '입력값을 확인해 주세요.' });
        return;
      }
      visit.memo = content.trim() === ''
        ? null
        : { content, updatedBy: 1, updatedByNickname: '하영', updatedAt: new Date().toISOString().slice(0, 19), version: (visit.memo?.version ?? 0) + 1 };
      return;
    }
    // UPDATE
    const dayNo = change.dayNo ?? visit.dayNo;
    const startTime = change.startTime ?? visit.startTime;
    const stayMinutes = change.stayMinutes ?? visit.stayMinutes;
    const dayChanged = dayNo !== visit.dayNo;
    const timeChanged = startTime !== visit.startTime || stayMinutes !== visit.stayMinutes;
    if (!change.releasePin && ((visit.pinType === 'TIME' && (dayChanged || timeChanged)) || (visit.pinType === 'DATE' && dayChanged))) {
      pinned.push({ field, message: '고정을 풀어야 바꿀 수 있어요.' });
      return;
    }
    if (dayNo < 1 || dayNo > dayCount) {
      invalid.push({ field, message: '입력값을 확인해 주세요.' });
      return;
    }
    if (!isStartTime(startTime)) {
      invalid.push({ field, message: '방문시간은 5분 단위로 입력해 주세요.' });
      return;
    }
    if (!isStay(stayMinutes)) {
      invalid.push({ field, message: '체류시간은 10분~720분 사이로 입력해 주세요.' });
      return;
    }
    Object.assign(visit, {
      dayNo,
      startTime,
      stayMinutes,
      pinType: change.pinType ?? (change.releasePin ? 'NONE' : visit.pinType),
      version: visit.version + 1,
    });
    touched.set(visit, field);
  });

  // 하루 최대 25개
  touched.forEach((field, visit) => {
    if (work.includes(visit) && work.filter((v) => v.dayNo === visit.dayNo).length > 25) {
      invalid.push({ field, message: '그날은 이미 25개의 일정이 있어요.' });
    }
  });
  if (pinned.length > 0) {
    throw new ApiError(409, 'VISIT_PINNED', pinned, '다른 참여자가 고정한 일정이 있어 저장하지 못했어요. 표시된 일정을 확인해 주세요.');
  }
  if (invalid.length > 0) {
    throw new ApiError(400, 'SCHEDULE_INVALID', invalid, '확인이 필요한 일정이 n개 있어요. 아무 변경도 저장되지 않았어요.');
  }
  mockVisits.set(tripId, work);
  return mockTimetable(tripId);
}
