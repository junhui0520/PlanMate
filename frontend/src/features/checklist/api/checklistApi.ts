// 체크리스트 서버 호출 (SUP-02-01~04). 약속: contracts/checklist.yaml
// 화면 파일은 이 파일의 함수만 부른다. 실패하면 ApiError(shared/api/client)가 나가고 message에 서버 안내 문구가 들어 있다.
// 추가·수정·삭제·체크 뒤에는 체크리스트 탭 전체(ChecklistData)를 돌려받는다.
import { api } from '../../../shared/api/client'

export type TripRole = 'OWNER' | 'EDITOR' | 'VIEWER'

/** 공동 항목 한 줄: 내용 · "checkedCount/memberCount" · 내 체크 */
export interface SharedItem {
  itemId: number
  content: string
  checkedCount: number // 지금 소유자·편집 참여자 중 체크한 사람 수
  memberCount: number // 지금 소유자·편집 참여자 수
  checkedByMe: boolean
  completed: boolean // 모두 체크
  unchecked: ChecklistMember[] // 소유자·편집 참여자 중 아직 체크 안 한 사람 (참여자 순서, 탈퇴 회원 제외, 완료면 빈 목록)
}

/** SUP-02-01 공동 항목의 "아직: 지은, 민수" 한 사람 */
export interface ChecklistMember {
  memberId: number
  nickname: string
}

export interface PersonalItem {
  itemId: number
  content: string
  completed: boolean
}

/** 참여자 한 명의 개인 체크리스트 칸 */
export interface PersonalSection {
  memberId: number
  nickname: string
  me: boolean
  doneCount: number
  totalCount: number
  items: PersonalItem[]
}

export interface ChecklistData {
  tripId: number
  myMemberId: number
  myRole: TripRole
  canEdit: boolean // 공동 항목을 바꿀 수 있는지 (소유자·편집 참여자). 내 개인 칸은 조회 참여자도 바꿀 수 있음
  shared: { doneCount: number; totalCount: number; memberCount: number; items: SharedItem[] }
  personal: PersonalSection[] // 내 칸이 맨 앞
}

export const CONTENT_MAX = 100

const base = (tripId: number) => `/api/trips/${tripId}/checklist`

// SUP-02-01·04 목록 (정렬: 항목 ID 순 = 넣은 순서, 완료해도 자리 그대로, 12/07 D 결정)
export function getChecklist(tripId: number): Promise<ChecklistData> {
  return api.get<ChecklistData>(base(tripId))
}

// SUP-02-02 공동 항목 추가 (여행당 200개, 넘으면 409 "체크리스트는 최대 200개까지 만들 수 있어요.")
export function addSharedItem(tripId: number, content: string): Promise<ChecklistData> {
  return api.post<ChecklistData>(`${base(tripId)}/shared`, { content })
}

// SUP-02-04 내 개인 항목 추가 (1인당 200개)
export function addPersonalItem(tripId: number, content: string): Promise<ChecklistData> {
  return api.post<ChecklistData>(`${base(tripId)}/personal`, { content })
}

// SUP-02-02·04 내용 수정 (나중에 저장한 값으로 덮어씀)
export function updateItem(tripId: number, itemId: number, content: string): Promise<ChecklistData> {
  return api.put<ChecklistData>(`${base(tripId)}/items/${itemId}`, { content })
}

// SUP-02-02·04 삭제
export function deleteItem(tripId: number, itemId: number): Promise<ChecklistData> {
  return api.delete<ChecklistData>(`${base(tripId)}/items/${itemId}`)
}

// SUP-02-03 공동 항목 내 체크 켜기·끄기
export function checkSharedItem(tripId: number, itemId: number, checked: boolean): Promise<ChecklistData> {
  return api.put<ChecklistData>(`${base(tripId)}/items/${itemId}/check`, { checked })
}

// SUP-02-04 내 개인 항목 체크 켜기·끄기
export function completePersonalItem(tripId: number, itemId: number, checked: boolean): Promise<ChecklistData> {
  return api.put<ChecklistData>(`${base(tripId)}/items/${itemId}/complete`, { checked })
}
