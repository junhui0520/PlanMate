// ADM-05-02 내 문의 상세·답변 보기 (/cs/inquiries/:inquiryId, 와이어프레임 E-07)
// - "← 내 문의", 유형 배지 · 제목 · 상태 배지(접수 회색 / 답변 완료 초록), "등록 오후 02:05", 본문, 관리자 답변(있으면)
// - 답변 전(접수)에만 [수정] [삭제]. [삭제] → 확인 창 "문의를 삭제할까요?" → 삭제 → 내 문의 목록으로 (ADM-05-01)
// - 남의 문의면 서버 403 "볼 수 없는 문의예요."를 그대로 보인다. 본문·답변은 줄바꿈 그대로, HTML은 글자로.
// - 답변 알림(ADM-06-02, A)을 누르면 이 주소로 바로 온다.
import { useEffect, useState } from 'react'
import { useNavigate, useParams } from 'react-router'
import { ApiError } from '../../../shared/api/client'
import { Button } from '../../../shared/components/Button'
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog'
import { EmptyState } from '../../../shared/components/EmptyState'
import { Loading } from '../../../shared/components/Loading'
import { useToast } from '../../../shared/hooks/useToast'
import { formatRecordedAt } from '../../../shared/utils/date'
import {
  deleteInquiry,
  getMyInquiry,
  INQUIRY_STATUS_LABEL,
  inquiryCategoryLabel,
  type InquiryDetail,
} from '../api/csApi'
import './InquiryPages.css'

const LOAD_FAILED = '문의를 불러오지 못했어요.' // 정의서에 없어 FAQ 화면과 같은 모양
const DELETE_FAILED = '삭제하지 못했어요. 다시 시도해 주세요.' // 정의서에 없어 다른 화면과 같은 문구
const DELETE_CONFIRM = '문의를 삭제할까요?' // ADM-05-01

function errorText(e: unknown, fallback: string): string {
  return e instanceof ApiError && e.code && e.message ? e.message : fallback
}

type State = { status: 'loading' } | { status: 'error'; message: string; canRetry: boolean } | { status: 'done'; inquiry: InquiryDetail }

export default function InquiryDetailPage() {
  const { inquiryId } = useParams()
  const id = Number(inquiryId)
  return <InquiryDetailView key={id} inquiryId={id} />
}

function InquiryDetailView({ inquiryId }: { inquiryId: number }) {
  const navigate = useNavigate()
  const toast = useToast()
  const [state, setState] = useState<State>({ status: 'loading' })
  const [reloadKey, setReloadKey] = useState(0)
  const [confirmOpen, setConfirmOpen] = useState(false)
  const [deleting, setDeleting] = useState(false)

  useEffect(() => {
    let ignore = false
    getMyInquiry(inquiryId)
      .then((inquiry) => {
        if (!ignore) setState({ status: 'done', inquiry })
      })
      .catch((e: unknown) => {
        if (ignore) return
        const known = e instanceof ApiError && Boolean(e.code)
        setState({ status: 'error', message: errorText(e, LOAD_FAILED), canRetry: !known })
      })
    return () => {
      ignore = true
    }
  }, [inquiryId, reloadKey])

  const goDelete = async () => {
    if (deleting) return
    setDeleting(true)
    try {
      await deleteInquiry(inquiryId)
      navigate('/cs/inquiries', { replace: true })
    } catch (e) {
      setConfirmOpen(false)
      setDeleting(false)
      toast.show({ message: errorText(e, DELETE_FAILED), type: 'error' })
      // 그사이 답변이 달렸으면 화면을 지금 상태로 다시 읽음
      if (e instanceof ApiError && e.status === 409) setReloadKey((k) => k + 1)
    }
  }

  return (
    <main className="inquiry-page">
      <Button variant="text" className="inquiry-page__back" onClick={() => navigate('/cs/inquiries')}>
        ← 내 문의
      </Button>

      {state.status === 'loading' && <Loading count={3} />}

      {state.status === 'error' && (
        <EmptyState
          message={state.message}
          action={
            state.canRetry ? (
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

      {state.status === 'done' && (
        <article className="inquiry-detail">
          <div className="inquiry-detail__head">
            <div className="inquiry-detail__heading">
              <span className="inquiry-badge">{inquiryCategoryLabel(state.inquiry.category)}</span>
              <h1 className="inquiry-detail__title">{state.inquiry.title}</h1>
              <span className={`inquiry-badge inquiry-badge--${state.inquiry.status.toLowerCase()}`}>
                {INQUIRY_STATUS_LABEL[state.inquiry.status]}
              </span>
            </div>
            {state.inquiry.status === 'RECEIVED' && (
              <div className="inquiry-detail__actions">
                <Button variant="secondary" onClick={() => navigate(`/cs/inquiries/${inquiryId}/edit`)}>
                  수정
                </Button>
                <Button variant="secondary" className="inquiry-detail__delete" onClick={() => setConfirmOpen(true)}>
                  삭제
                </Button>
              </div>
            )}
          </div>
          <p className="inquiry-detail__time">등록 {formatRecordedAt(state.inquiry.createdAt)}</p>

          {/* 본문: 줄바꿈 그대로, 글자로만 */}
          <div className="inquiry-detail__body">{state.inquiry.body}</div>

          {state.inquiry.answer !== null && (
            <section className="inquiry-detail__answer" aria-label="관리자 답변">
              <h2 className="inquiry-detail__answer-title">관리자 답변</h2>
              <div className="inquiry-detail__answer-text">{state.inquiry.answer}</div>
            </section>
          )}
        </article>
      )}

      <ConfirmDialog
        open={confirmOpen}
        message={DELETE_CONFIRM}
        confirmLabel="삭제"
        confirmLoading={deleting}
        confirmLoadingText="삭제 중..."
        onConfirm={() => void goDelete()}
        onCancel={() => setConfirmOpen(false)}
      />
    </main>
  )
}
