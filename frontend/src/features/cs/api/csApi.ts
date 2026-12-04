// 고객지원 서버 호출 (ADM-03-01 FAQ 보기, ADM-04-01 FAQ 관리, ADM-05-01·02 1:1 문의). 약속: contracts/cs.yaml
// 화면 파일은 이 파일의 함수만 부른다. 실패하면 ApiError(shared/api/client)가 나가고 message에 서버 안내 문구가 들어 있다.
// - FAQ 보기는 비회원도 부른다(SecurityConfig에서 GET /api/cs/faqs 허용)
// - /api/admin/faqs는 관리자만(아니면 403 ADMIN_ONLY "관리자만 사용할 수 있어요.")
// - /api/cs/inquiries는 로그인 회원(이용 제한 회원 포함). 본인 문의만
import { api, type PageResponse } from '../../../shared/api/client'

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

// ===== ADM-05 1:1 문의 =====

/** 문의 유형: 계정 / 이용 제한 이의 / 오류 / 기타 */
export type InquiryCategory = 'ACCOUNT' | 'RESTRICTION' | 'BUG' | 'ETC'

/** 상태: RECEIVED 접수(답변 전) / ANSWERED 답변 완료 */
export type InquiryStatus = 'RECEIVED' | 'ANSWERED'

export const INQUIRY_CATEGORIES: { value: InquiryCategory; label: string }[] = [
  { value: 'ACCOUNT', label: '계정' },
  { value: 'RESTRICTION', label: '이용 제한 이의' },
  { value: 'BUG', label: '오류' },
  { value: 'ETC', label: '기타' },
]

export const INQUIRY_STATUS_LABEL: Record<InquiryStatus, string> = {
  RECEIVED: '접수',
  ANSWERED: '답변 완료',
}

export function inquiryCategoryLabel(category: InquiryCategory): string {
  return INQUIRY_CATEGORIES.find((c) => c.value === category)?.label ?? category
}

export const INQUIRY_TITLE_MIN = 2
export const INQUIRY_TITLE_MAX = 100
export const INQUIRY_BODY_MIN = 10
export const INQUIRY_BODY_MAX = 3000
export const INQUIRY_TITLE_LENGTH = '제목은 2~100자로 입력해 주세요.'
export const INQUIRY_BODY_LENGTH = '본문은 10자 이상 입력해 주세요.'

/** ADM-05-01 등록·수정 입력값 */
export interface InquiryInput {
  category: InquiryCategory
  title: string // 2~100자 한 줄
  body: string // 10~3,000자 (줄바꿈 허용)
}

/** ADM-05-02 문의 상세. 본문·답변은 줄바꿈 그대로의 글자(HTML로 해석하지 않음) */
export interface InquiryDetail {
  inquiryId: number
  category: InquiryCategory
  title: string
  body: string
  status: InquiryStatus
  answer: string | null // 답변 전이면 null
  createdAt: string // 서버 기록 시각 "2026-12-04T14:05:00"
}

/** ADM-05-02 내 문의 목록 한 줄 */
export interface InquirySummary {
  inquiryId: number
  category: InquiryCategory
  title: string
  status: InquiryStatus
  createdAt: string
}

// ADM-05-01 등록 (같은 회원 1분에 1건, 넘기면 429 "잠시 후 다시 등록해 주세요.")
export function createInquiry(input: InquiryInput): Promise<InquiryDetail> {
  return api.post<InquiryDetail>('/api/cs/inquiries', input)
}

// ADM-05-02 내 문의 목록: 최신순 10개씩 (page는 0부터)
export function getMyInquiries(page = 0): Promise<PageResponse<InquirySummary>> {
  return api.get<PageResponse<InquirySummary>>('/api/cs/inquiries', { page })
}

// ADM-05-02 문의 상세·답변 (남의 문의면 403 "볼 수 없는 문의예요.")
export function getMyInquiry(inquiryId: number): Promise<InquiryDetail> {
  return api.get<InquiryDetail>(`/api/cs/inquiries/${inquiryId}`)
}

// ADM-05-01 수정 (답변 전에만, 아니면 409 "답변이 달린 문의는 고칠 수 없어요.")
export function updateInquiry(inquiryId: number, input: InquiryInput): Promise<InquiryDetail> {
  return api.put<InquiryDetail>(`/api/cs/inquiries/${inquiryId}`, input)
}

// ADM-05-01 삭제 (답변 전에만)
export function deleteInquiry(inquiryId: number): Promise<void> {
  return api.delete<void>(`/api/cs/inquiries/${inquiryId}`)
}
