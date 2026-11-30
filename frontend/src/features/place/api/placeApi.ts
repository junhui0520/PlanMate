/*
 * 장소 서버 호출과 공통 장소 형식 (PLC-01 장소 검색·정보 표준화). 약속: contracts/place.yaml
 * 화면 파일은 이 파일의 함수·타입만 쓴다(서버 주소·모양을 화면에 흩어 놓지 않기 위해).
 *
 * A(보관함)·B(공동 후보·일정)·D(공개 화면)도 장소 모양과 카테고리 한글 이름은 여기 것을 가져다 쓴다.
 * (MapView.tsx처럼 C 폴더에 두고 같이 쓴다)
 *
 * 지금은 모양(타입)과 카테고리 한글 이름만 있다.
 * 장소 검색(PLC-01-01)·장소 상세(PLC-02-01) 호출 함수는 만들 때 여기에 더한다.
 */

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
