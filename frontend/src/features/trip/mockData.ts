/*
 * 가짜 데이터 (개발용). api/tripApi.ts의 USE_MOCK이 true일 때만 쓴다.
 * TODO(B): 로그인(ACC-02)과 도시 검색 client(C)가 생기면 이 파일을 지운다.
 */
import type {
  CityResponse,
  CitySearchResponse,
  TripCreateRequest,
  TripCreateResponse,
  TripCreationCheckResponse,
} from './api/tripApi';

// 서버를 부른 것처럼 잠깐 기다린다 (버튼 '...중' 표시를 눈으로 확인하려고)
function wait(ms = 400): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

// 검색에 쓸 도시 목록 (검색 결과 + 선택했을 때 돌려줄 도시 정보)
const MOCK_CITIES: (CitySearchResponse & Omit<CityResponse, 'cityId'>)[] = [
  { googlePlaceId: 'mock-seoul', cityName: '서울', countryName: '대한민국', nameKo: '서울', nameEn: 'Seoul', countryCode: 'KR', timezone: 'Asia/Seoul', utcOffset: '+09:00', mapProvider: 'KAKAO', centerLat: 37.5665, centerLng: 126.978 },
  { googlePlaceId: 'mock-busan', cityName: '부산', countryName: '대한민국', nameKo: '부산', nameEn: 'Busan', countryCode: 'KR', timezone: 'Asia/Seoul', utcOffset: '+09:00', mapProvider: 'KAKAO', centerLat: 35.1796, centerLng: 129.0756 },
  { googlePlaceId: 'mock-tokyo', cityName: '도쿄', countryName: '일본', nameKo: '도쿄', nameEn: 'Tokyo', countryCode: 'JP', timezone: 'Asia/Tokyo', utcOffset: '+09:00', mapProvider: 'GOOGLE', centerLat: 35.6764, centerLng: 139.65 },
  { googlePlaceId: 'mock-osaka', cityName: '오사카', countryName: '일본', nameKo: '오사카', nameEn: 'Osaka', countryCode: 'JP', timezone: 'Asia/Tokyo', utcOffset: '+09:00', mapProvider: 'GOOGLE', centerLat: 34.6937, centerLng: 135.5023 },
  { googlePlaceId: 'mock-paris', cityName: '파리', countryName: '프랑스', nameKo: '파리', nameEn: 'Paris', countryCode: 'FR', timezone: 'Europe/Paris', utcOffset: '+01:00', mapProvider: 'GOOGLE', centerLat: 48.8566, centerLng: 2.3522 },
  { googlePlaceId: 'mock-honolulu', cityName: '호놀룰루', countryName: '미국', nameKo: '호놀룰루', nameEn: 'Honolulu', countryCode: 'US', timezone: 'Pacific/Honolulu', utcOffset: '-10:00', mapProvider: 'GOOGLE', centerLat: 21.3099, centerLng: -157.8581 },
];

export async function mockCheckTripCreatable(): Promise<TripCreationCheckResponse> {
  await wait();
  return { activeTripCount: 1, maxTripCount: 3 };
}

// 도시명(한·영)·국가명에 검색어가 들어 있으면 결과, 최대 3개
export async function mockSearchCities(keyword: string): Promise<CitySearchResponse[]> {
  await wait(300);
  const q = keyword.trim().toLowerCase();
  return MOCK_CITIES.filter(
    (c) => c.cityName.includes(q) || c.nameEn.toLowerCase().includes(q) || c.countryName.includes(q),
  )
    .slice(0, 3)
    .map(({ googlePlaceId, cityName, countryName }) => ({ googlePlaceId, cityName, countryName }));
}

export async function mockSelectCity(googlePlaceId: string): Promise<CityResponse> {
  await wait(300);
  const index = MOCK_CITIES.findIndex((c) => c.googlePlaceId === googlePlaceId);
  const { nameKo, nameEn, countryCode, timezone, utcOffset, mapProvider, centerLat, centerLng } = MOCK_CITIES[index];
  return { cityId: index + 1, nameKo, nameEn, countryCode, timezone, utcOffset, mapProvider, centerLat, centerLng };
}

export async function mockCreateTrip(request: TripCreateRequest): Promise<TripCreateResponse> {
  await wait(800);
  console.info('[mock] 여행 생성 요청', request);
  return { tripId: 1 };
}