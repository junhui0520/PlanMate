// ADM-05-01 1:1 문의 등록·수정 (와이어프레임 E-05). 주소 2개가 이 화면을 쓴다.
//   - /cs/inquiries/new: 새로 쓰기 → [등록] → 상세로 이동 + "등록 완료"
//     이용 제한 안내 띠(ADM-01-04, A)에서 오면 ?restrictionId=제한 ID → 유형 '이용 제한 이의'를 미리 고름.
//     제한 ID는 INQUIRY에 칸이 없어 서버로 보내거나 저장하지 않는다(사유도 옮겨 쓰지 않음).
//   - /cs/inquiries/:inquiryId/edit: 답변 전(접수) 문의만 → 지금 값으로 채움 → [저장] → 상세로 이동 + "수정 완료"(12/04 결정)
// 로그인이 없으면 client.ts가 로그인 화면으로 보낸다(이용 제한 회원도 쓸 수 있음).
import { useEffect, useState } from 'react'
import { useNavigate, useParams, useSearchParams } from 'react-router'
import { ApiError } from '../../../shared/api/client'
import { Button } from '../../../shared/components/Button'
import { EmptyState } from '../../../shared/components/EmptyState'
import { Loading } from '../../../shared/components/Loading'
import { useToast } from '../../../shared/hooks/useToast'
import {
  createInquiry,
  getMyInquiry,
  updateInquiry,
  type InquiryDetail,
  type InquiryInput,
} from '../api/csApi'
import { InquiryForm, type InquiryFieldErrors } from '../components/InquiryForm'
import './InquiryPages.css'

const REGISTERED = '등록 완료' // ADM-05-01 등록 성공
const UPDATED = '수정 완료' // ADM-05-01 수정 성공 (정의서에 없어 12/04 결정)
const SAVE_FAILED = '저장하지 못했어요. 다시 시도해 주세요.' // 정의서에 저장 실패 문구가 없어 다른 화면과 같은 문구
const LOAD_FAILED = '문의를 불러오지 못했어요.' // 정의서에 없어 FAQ 화면과 같은 모양
const ANSWERED = '답변이 달린 문의는 고칠 수 없어요.' // ADM-05-01

// 서버 안내 문구(403·409·429 등)가 있으면 그대로, 없으면(연결 실패 등) 기본 문구
function errorText(e: unknown, fallback: string): string {
  return e instanceof ApiError && e.code && e.message ? e.message : fallback
}

// 서버 칸별 문구(제목·본문 길이)를 칸 아래 오류로
function fieldErrorsOf(e: unknown): InquiryFieldErrors | null {
  if (!(e instanceof ApiError) || e.fieldErrors.length === 0) return null
  const next: InquiryFieldErrors = {}
  for (const f of e.fieldErrors) {
    if (f.field === 'title') next.title = f.message
    if (f.field === 'body') next.body = f.message
  }
  return next.title || next.body ? next : null
}

export default function InquiryWritePage() {
  const { inquiryId } = useParams()
  const id = inquiryId ? Number(inquiryId) : null
  // key로 새로 쓰기·수정(문의별)을 나눠 상태를 처음부터 다시 만든다
  return id === null ? <NewInquiry /> : <EditInquiry key={id} inquiryId={id} />
}

// ===== 새로 쓰기 =====

function NewInquiry() {
  const navigate = useNavigate()
  const toast = useToast()
  const [searchParams] = useSearchParams()
  // ADM-01-04 이용 제한 안내 띠에서 옴: 제한 ID(양의 정수)가 있으면 '이용 제한 이의' 미리 선택
  const fromRestriction = /^[1-9]\d*$/.test(searchParams.get('restrictionId') ?? '')
  const [submitting, setSubmitting] = useState(false)
  const [serverErrors, setServerErrors] = useState<InquiryFieldErrors>()

  const submit = async (input: InquiryInput) => {
    if (submitting) return
    setSubmitting(true)
    try {
      const saved = await createInquiry(input)
      toast.show({ message: REGISTERED })
      navigate(`/cs/inquiries/${saved.inquiryId}`, { replace: true })
    } catch (e) {
      const fields = fieldErrorsOf(e)
      if (fields) setServerErrors(fields)
      else toast.show({ message: errorText(e, SAVE_FAILED), type: 'error' }) // 429 "잠시 후 다시 등록해 주세요."
      setSubmitting(false)
    }
  }

  return (
    <main className="inquiry-page">
      <h1 className="inquiry-page__title">1:1 문의하기</h1>
      <InquiryForm
        initialCategory={fromRestriction ? 'RESTRICTION' : null}
        submitLabel="등록"
        submittingLabel="등록 중..."
        submitting={submitting}
        serverErrors={serverErrors}
        onSubmit={(input) => void submit(input)}
      />
    </main>
  )
}

// ===== 수정 =====

type LoadState = { status: 'loading' } | { status: 'error'; message: string } | { status: 'ready'; inquiry: InquiryDetail }

function EditInquiry({ inquiryId }: { inquiryId: number }) {
  const navigate = useNavigate()
  const toast = useToast()
  const [state, setState] = useState<LoadState>({ status: 'loading' })
  const [reloadKey, setReloadKey] = useState(0)
  const [submitting, setSubmitting] = useState(false)
  const [serverErrors, setServerErrors] = useState<InquiryFieldErrors>()

  useEffect(() => {
    let ignore = false
    getMyInquiry(inquiryId)
      .then((inquiry) => {
        if (ignore) return
        // 답변이 달린 문의는 입력 창을 열지 않음
        setState(inquiry.status === 'ANSWERED' ? { status: 'error', message: ANSWERED } : { status: 'ready', inquiry })
      })
      .catch((e: unknown) => {
        if (!ignore) setState({ status: 'error', message: errorText(e, LOAD_FAILED) })
      })
    return () => {
      ignore = true
    }
  }, [inquiryId, reloadKey])

  const submit = async (input: InquiryInput) => {
    if (submitting) return
    setSubmitting(true)
    try {
      await updateInquiry(inquiryId, input)
      toast.show({ message: UPDATED })
      navigate(`/cs/inquiries/${inquiryId}`, { replace: true })
    } catch (e) {
      const fields = fieldErrorsOf(e)
      if (fields) setServerErrors(fields)
      else toast.show({ message: errorText(e, SAVE_FAILED), type: 'error' }) // 409 답변이 달림, 403 남의 문의
      setSubmitting(false)
    }
  }

  return (
    <main className="inquiry-page">
      <Button variant="text" className="inquiry-page__back" onClick={() => navigate(`/cs/inquiries/${inquiryId}`)}>
        ← 문의 상세
      </Button>
      <h1 className="inquiry-page__title">문의 수정</h1>

      {state.status === 'loading' && <Loading count={3} />}

      {state.status === 'error' && (
        <EmptyState
          message={state.message}
          action={
            state.message === LOAD_FAILED ? (
              <Button
                variant="secondary"
                onClick={() => {
                  setState({ status: 'loading' })
                  setReloadKey((k) => k + 1)
                }}
              >
                다시 시도
              </Button>
            ) : undefined
          }
        />
      )}

      {state.status === 'ready' && (
        <InquiryForm
          initialCategory={state.inquiry.category}
          initialTitle={state.inquiry.title}
          initialBody={state.inquiry.body}
          submitLabel="저장"
          submittingLabel="저장 중..."
          submitting={submitting}
          serverErrors={serverErrors}
          onSubmit={(input) => void submit(input)}
        />
      )}
    </main>
  )
}
