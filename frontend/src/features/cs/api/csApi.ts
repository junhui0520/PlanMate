// 고객지원 서버 호출 (ADM-03-01 FAQ 보기, ADM-04-01 FAQ 관리). 약속: contracts/cs.yaml
// 화면 파일은 이 파일의 함수만 부른다. 실패하면 ApiError(shared/api/client)가 나가고 message에 서버 안내 문구가 들어 있다.
// - FAQ 보기는 비회원도 부른다(SecurityConfig에서 GET /api/cs/faqs 허용)
// - /api/admin/faqs는 관리자만(아니면 403 ADMIN_ONLY "관리자만 사용할 수 있어요.")
import { api } from '../../../shared/api/client'

/** FAQ 한 개. 답변은 줄바꿈 그대로의 글자(HTML로 해석하지 않음) */
export interface FaqItemData {
  faqId: number
  question: string
  answer: string
  isPublic: boolean // 사용자 목록에서는 늘 true
}

/** ADM-04-01 등록·수정 입력값 */
export interface FaqInput {
  question: string // 2~500자
  answer: string // 5~3,000자
  isPublic: boolean
}

export const FAQ_QUESTION_MIN = 2
export const FAQ_QUESTION_MAX = 500
export const FAQ_ANSWER_MIN = 5
export const FAQ_ANSWER_MAX = 3000
export const FAQ_QUESTION_LENGTH = '질문은 2~500자로 입력해 주세요.'
export const FAQ_ANSWER_LENGTH = '답변은 5~3,000자로 입력해 주세요.'

// ADM-03-01 공개 FAQ 전체 (FAQ ID 순)
export function getFaqs(): Promise<FaqItemData[]> {
  return api.get<FaqItemData[]>('/api/cs/faqs')
}

// ADM-04-01 관리자 목록 (공개·비공개 모두)
export function getAdminFaqs(): Promise<FaqItemData[]> {
  return api.get<FaqItemData[]>('/api/admin/faqs')
}

// ADM-04-01 수정 화면에 채울 FAQ 하나
export function getAdminFaq(faqId: number): Promise<FaqItemData> {
  return api.get<FaqItemData>(`/api/admin/faqs/${faqId}`)
}

// ADM-04-01 등록
export function createFaq(input: FaqInput): Promise<FaqItemData> {
  return api.post<FaqItemData>('/api/admin/faqs', input)
}

// ADM-04-01 수정 (나중에 저장한 값으로 덮어씀)
export function updateFaq(faqId: number, input: FaqInput): Promise<FaqItemData> {
  return api.put<FaqItemData>(`/api/admin/faqs/${faqId}`, input)
}

// ADM-04-01 목록에서 공개 여부만 바꾸기
export function changeFaqPublic(faqId: number, isPublic: boolean): Promise<FaqItemData> {
  return api.patch<FaqItemData>(`/api/admin/faqs/${faqId}/public`, { isPublic })
}
