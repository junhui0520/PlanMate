// 장소 보관함 서버 호출 (PLC-04-01 즐겨찾기 저장·삭제, PLC-04-02 내 보관함, PLC-05-01 불러오기용). 약속: contracts/savedplace.yaml
// 모두 로그인 필요(401이면 client.ts가 로그인 화면으로 보냄). 실패하면 ApiError가 나가고 message에 서버 안내 문구가 들어 있다.
// 장소 모양은 C의 공통 장소 형식(PlaceResponse) 그대로.
// - C 하트: 이 파일 대신 hooks/useSavedPlaces.ts의 useSavedPlaces()를 쓴다(확인 창·상태 창까지 처리).
// - B 불러오기: getTripSavedPlaces(tripId, after) — 그 여행 도시의 지도 제공자와 같고 도시 중심 100km 안인 장소만 온다(위경도가 비워진 구글 장소는 포함).
import { api, type PageResponse } from '../../../shared/api/client'
import type { PlaceCategory, PlaceProvider, PlaceResponse } from '../../place/api/placeApi'

/** 보관한 장소 한 개. 구글 장소를 다시 받지 못하면 place.placeName·address·category·fetchedAt이 null (위경도는 저장값, 30일 지나면 null) */
export interface SavedPlaceItem {
  savedId: number
  place: PlaceResponse
  savedAt: string // 담은 시각
}

/** PLC-04-02 [전체] / [국내](카카오) / [해외](구글) */
export type SavedPlaceRegion = 'ALL' | 'DOMESTIC' | 'ABROAD'

export interface SavedPlaceQuery {
  region?: SavedPlaceRegion
  category?: PlaceCategory | null // 없으면 [전체 카테고리]
  q?: string // 장소 이름 0~50자 (카카오 장소에만 걸림)
}

export const SAVED_PLACE_KEYWORD_MAX = 50

// PLC-04-01 담기: 이미 담았으면 그대로 성공. 500개가 차면 409 SAVED_PLACE_LIMIT
export function savePlace(place: PlaceResponse): Promise<SavedPlaceItem> {
  return api.post<SavedPlaceItem>('/api/saved-places', {
    provider: place.provider,
    placeId: place.placeId,
    placeName: place.placeName,
    address: place.address,
    category: place.category,
    lat: place.lat,
    lng: place.lng,
  })
}

// PLC-04-01·02 삭제: 없으면 그대로 성공
export function unsavePlace(provider: PlaceProvider, placeId: string): Promise<void> {
  return api.delete<void>(`/api/saved-places/${provider}/${encodeURIComponent(placeId)}`)
}

// PLC-04-02 [다시 시도]: 정보를 받지 못한 구글 장소 한 줄만 다시 받기
export function refreshSavedPlace(savedId: number): Promise<SavedPlaceItem> {
  return api.get<SavedPlaceItem>(`/api/saved-places/${savedId}`)
}

// PLC-04-01 하트 표시용 키 "KAKAO:123" (C의 placeKey와 같은 모양)
export function getSavedPlaceKeys(): Promise<{ keys: string[] }> {
  return api.get<{ keys: string[] }>('/api/saved-places/keys')
}

// PLC-04-02 내 보관함: 최신순 10개씩. 다음은 마지막 카드의 savedId를 after로
export function getSavedPlaces(query: SavedPlaceQuery, after?: number, page = 0): Promise<PageResponse<SavedPlaceItem>> {
  const q = query.q?.trim()
  return api.get<PageResponse<SavedPlaceItem>>('/api/saved-places', {
    region: query.region ?? 'ALL',
    category: query.category ?? undefined,
    q: q ? q : undefined,
    after,
    page,
  })
}

// PLC-05-01 [내 보관함에서 불러오기] (B 후보 탭): 그 여행 도시의 지도 제공자와 같은 내 보관 장소, 10개씩
export function getTripSavedPlaces(tripId: number, after?: number, page = 0): Promise<PageResponse<SavedPlaceItem>> {
  return api.get<PageResponse<SavedPlaceItem>>(`/api/trips/${tripId}/saved-places`, { after, page })
}
