// ADM-06-01 문의 목록 관리 · ADM-06-02 답변 등록·수정 (/admin/inquiries). 관리자만(서버가 확인, 아니면 "관리자만 사용할 수 있어요.")
// 한 페이지 안에서 두 화면을 바꿔 보여 준다(주소는 하나, FAQ 관리와 같은 방식):
//   - 목록(와이어프레임 E-10): 상태(처음 '접수') · 유형 필터, 오래된 순 10개씩, 아래로 내리면 다음 10개
//     한 줄 "[유형] 제목 · 닉네임 · 10.28 · 상태" (탈퇴 회원은 "탈퇴한 회원")
//   - 상세(E-11): 유형 · 제목 · 상태 · 닉네임 · 등록일 · 본문, 답변이 없으면 입력칸 + [등록],
//     있으면 답변 + [답변 수정] → 입력칸 + [저장]. 성공하면 "등록 완료"
// 새로고침하면 목록으로 돌아온다. 답변 알림은 서버가 처음 등록할 때만 남긴다(A의 NotificationService, 아직 TODO).
import { useCallback, useEffect, useRef, useState } from 'react'
import { ApiError } from '../../../shared/api/client'
import { Button } from '../../../shared/components/Button'
import { EmptyState } from '../../../shared/components/EmptyState'
import { Loading } from '../../../shared/components/Loading'
import { useToast } from '../../../shared/hooks/useToast'
import { formatAdminListDate } from '../../../shared/utils/date'
import {
  answerInquiry,
  getAdminInquiries,
  getAdminInquiry,
  INQUIRY_CATEGORIES,
  INQUIRY_STATUS_FILTERS,
  INQUIRY_STATUS_LABEL,
  inquiryCategoryLabel,
  type InquiryAdminDetail,
  type InquiryAdminSummary,
  type InquiryCategory,
  type InquiryStatusFilter,
} from '../api/csApi'
import { AnswerForm } from '../components/AnswerForm'
import './InquiryPages.css'
import './AdminInquiryPage.css'

const LOAD_FAILED = '문의를 불러오지 못했어요.' // 정의서에 없어 내 문의 화면과 같은 문구
const SAVE_FAILED = '저장하지 못했어요. 다시 시도해 주세요.' // 정의서에 없어 다른 화면과 같은 문구
const SAVED = '등록 완료' // ADM-06-02 성공
const EMPTY = '문의가 없어요.' // 정의서에 없음

// 관리자가 아니면(403) 등 서버가 보낸 안내 문구를 그대로, 그 밖에는 기본 문구
function errorText(e: unknown, fallback: string): string {
  return e instanceof ApiError && e.code && e.message ? e.message : fallback
}

interface Filter {
  status: InquiryStatusFilter
  category: InquiryCategory | null
}

export default function AdminInquiryPage() {
  // 목록 필터는 상세에 들어갔다 와도 그대로
  const [filter, setFilter] = useState<Filter>({ status: 'RECEIVED', category: null })
  const [openId, setOpenId] = useState<number | null>(null)
  return openId === null ? (
    <InquiryList filter={filter} onFilterChange={setFilter} onOpen={setOpenId} />
  ) : (
    <InquiryDetail key={openId} inquiryId={openId} onBack={() => setOpenId(null)} />
  )
}

// ===== E-10 목록 =====

type ListState =
  | { status: 'loading' }
  | { status: 'error'; message: string }
  | { status: 'done'; items: InquiryAdminSummary[]; hasNext: boolean; page: number }

function InquiryList({
  filter,
  onFilterChange,
  onOpen,
}: {
  filter: Filter
  onFilterChange: (next: Filter) => void
  onOpen: (inquiryId: number) => void
}) {
  const toast = useToast()
  const [state, setState] = useState<ListState>({ status: 'loading' })
  const [reloadKey, setReloadKey] = useState(0)
  const [loadingMore, setLoadingMore] = useState(false)
  const [moreFailed, setMoreFailed] = useState(false)
  const sentinelRef = useRef<HTMLDivElement>(null)

  // 첫 10개 (필터가 바뀌면 처음부터)
  useEffect(() => {
    let ignore = false
    getAdminInquiries(filter.status, filter.category, 0)
      .then((res) => {
        if (!ignore) setState({ status: 'done', items: res.content, hasNext: res.hasNext, page: 0 })
      })
      .catch((e: unknown) => {
        if (!ignore) setState({ status: 'error', message: errorText(e, LOAD_FAILED) })
      })
    return () => {
      ignore = true
    }
  }, [filter, reloadKey])

  const reload = () => {
    setState({ status: 'loading' })
    setMoreFailed(false)
    setReloadKey((k) => k + 1)
  }

  const changeFilter = (next: Filter) => {
    setState({ status: 'loading' })
    setMoreFailed(false)
    onFilterChange(next)
  }

  // 다음 10개 (같은 문의가 두 번 나오지 않게 ID로 거름)
  const loadMore = useCallback(() => {
    if (state.status !== 'done' || !state.hasNext || loadingMore) return
    const nextPage = state.page + 1
    setLoadingMore(true)
    setMoreFailed(false)
    getAdminInquiries(filter.status, filter.category, nextPage)
      .then((res) => {
        setState((prev) => {
          if (prev.status !== 'done') return prev
          const seen = new Set(prev.items.map((i) => i.inquiryId))
          const added = res.content.filter((i) => !seen.has(i.inquiryId))
          return { status: 'done', items: [...prev.items, ...added], hasNext: res.hasNext, page: nextPage }
        })
      })
      .catch(() => {
        setMoreFailed(true)
        toast.show({ message: LOAD_FAILED, type: 'error', action: { label: '다시 시도', onClick: () => setMoreFailed(false) } })
      })
      .finally(() => setLoadingMore(false))
  }, [state, loadingMore, filter, toast])

  useEffect(() => {
    const target = sentinelRef.current
    if (!target || moreFailed) return
    const observer = new IntersectionObserver((entries) => {
      if (entries[0].isIntersecting) loadMore()
    })
    observer.observe(target)
    return () => observer.disconnect()
  }, [loadMore, moreFailed])

  const statusLabel = INQUIRY_STATUS_FILTERS.find((f) => f.value === filter.status)?.label ?? ''

  return (
    <main className="admin-inquiry">
      <h1 className="admin-inquiry__title">1:1 문의 관리</h1>

      <div className="admin-inquiry__filters">
        <label className="admin-inquiry__filter">
          <span>상태</span>
          <select
            className="pm-field__input admin-inquiry__select"
            value={filter.status}
            onChange={(e) => changeFilter({ ...filter, status: e.target.value as InquiryStatusFilter })}
          >
            {INQUIRY_STATUS_FILTERS.map((f) => (
              <option key={f.value} value={f.value}>
                {f.label}
              </option>
            ))}
          </select>
        </label>
        <label className="admin-inquiry__filter">
          <span>유형</span>
          <select
            className="pm-field__input admin-inquiry__select"
            value={filter.category ?? ''}
            onChange={(e) =>
              changeFilter({ ...filter, category: e.target.value === '' ? null : (e.target.value as InquiryCategory) })
            }
          >
            <option value="">전체</option>
            {INQUIRY_CATEGORIES.map((c) => (
              <option key={c.value} value={c.value}>
                {c.label}
              </option>
            ))}
          </select>
        </label>
        <span className="admin-inquiry__hint">{statusLabel} · 오래된 순</span>
      </div>

      {state.status === 'loading' && <Loading count={3} />}

      {state.status === 'error' && (
        <EmptyState
          message={state.message}
          action={
            <Button variant="secondary" onClick={reload}>
              다시 시도
            </Button>
          }
        />
      )}

      {state.status === 'done' && state.items.length === 0 && <EmptyState message={EMPTY} />}

      {state.status === 'done' && state.items.length > 0 && (
        <>
          <ul className="admin-inquiry__list">
            {state.items.map((item) => (
              <li key={item.inquiryId}>
                <button type="button" className="admin-inquiry__row" onClick={() => onOpen(item.inquiryId)}>
                  <span className="admin-inquiry__row-text">
                    <span className="admin-inquiry__row-category">[{inquiryCategoryLabel(item.category)}]</span>{' '}
                    <span className="admin-inquiry__row-title">{item.title}</span>
                    <span className="admin-inquiry__row-meta">
                      {' · '}
                      {item.requesterName} · {formatAdminListDate(item.createdAt)}
                    </span>
                  </span>
                  <span className={`inquiry-badge inquiry-badge--${item.status.toLowerCase()}`}>
                    {INQUIRY_STATUS_LABEL[item.status]}
                  </span>
                </button>
              </li>
            ))}
          </ul>
          {loadingMore && <Loading count={1} />}
          {state.hasNext && <div ref={sentinelRef} className="inquiry-sentinel" aria-hidden="true" />}
        </>
      )}
    </main>
  )
}

// ===== E-11 상세·답변 =====

type DetailState =
  | { status: 'loading' }
  | { status: 'error'; message: string }
  | { status: 'done'; inquiry: InquiryAdminDetail }

function InquiryDetail({ inquiryId, onBack }: { inquiryId: number; onBack: () => void }) {
  const toast = useToast()
  const [state, setState] = useState<DetailState>({ status: 'loading' })
  const [reloadKey, setReloadKey] = useState(0)
  const [editing, setEditing] = useState(false) // 답변 수정 중
  const [saving, setSaving] = useState(false)
  const [serverError, setServerError] = useState<string | undefined>(undefined)

  useEffect(() => {
    let ignore = false
    getAdminInquiry(inquiryId)
      .then((inquiry) => {
        if (!ignore) setState({ status: 'done', inquiry })
      })
      .catch((e: unknown) => {
        if (!ignore) setState({ status: 'error', message: errorText(e, LOAD_FAILED) })
      })
    return () => {
      ignore = true
    }
  }, [inquiryId, reloadKey])

  const save = async (answer: string) => {
    if (saving) return
    setSaving(true)
    setServerError(undefined)
    try {
      const inquiry = await answerInquiry(inquiryId, answer)
      setState({ status: 'done', inquiry })
      setEditing(false)
      toast.show({ message: SAVED })
    } catch (e) {
      // 서버 칸별 문구(길이 오류)가 오면 입력칸 아래에
      const field = e instanceof ApiError ? e.fieldErrors.find((f) => f.field === 'answer') : undefined
      if (field) setServerError(field.message)
      else toast.show({ message: errorText(e, SAVE_FAILED), type: 'error' })
    } finally {
      setSaving(false)
    }
  }

  return (
    <main className="admin-inquiry admin-inquiry--detail">
      <Button variant="text" className="admin-inquiry__back" onClick={onBack}>
        ← 문의 목록
      </Button>

      {state.status === 'loading' && <Loading count={3} />}

      {state.status === 'error' && (
        <EmptyState
          message={state.message}
          action={
            <Button
              variant="secondary"
              onClick={() => {
                setState({ status: 'loading' })
                setReloadKey((k) => k + 1)
              }}
            >
              다시 시도
            </Button>
          }
        />
      )}

      {state.status === 'done' && (
        <article className="inquiry-detail">
          <div className="inquiry-detail__heading">
            <span className="inquiry-badge">{inquiryCategoryLabel(state.inquiry.category)}</span>
            <h1 className="inquiry-detail__title">{state.inquiry.title}</h1>
            <span className={`inquiry-badge inquiry-badge--${state.inquiry.status.toLowerCase()}`}>
              {INQUIRY_STATUS_LABEL[state.inquiry.status]}
            </span>
          </div>
          <p className="inquiry-detail__time">
            {state.inquiry.requesterName} · {formatAdminListDate(state.inquiry.createdAt)}
          </p>

          {/* 본문: 줄바꿈 그대로, 글자로만 */}
          <div className="inquiry-detail__body">{state.inquiry.body}</div>

          <section className="admin-inquiry__answer" aria-label="답변">
            {state.inquiry.answer === null ? (
              <AnswerForm
                submitLabel="등록"
                submittingLabel="등록 중..."
                submitting={saving}
                serverError={serverError}
                onSubmit={(answer) => void save(answer)}
              />
            ) : editing ? (
              <AnswerForm
                initialAnswer={state.inquiry.answer}
                submitLabel="저장"
                submittingLabel="저장 중..."
                submitting={saving}
                serverError={serverError}
                onSubmit={(answer) => void save(answer)}
                onCancel={() => {
                  setEditing(false)
                  setServerError(undefined)
                }}
              />
            ) : (
              <>
                <div className="admin-inquiry__answer-head">
                  <h2 className="inquiry-detail__answer-title">답변</h2>
                  <Button variant="secondary" onClick={() => setEditing(true)}>
                    답변 수정
                  </Button>
                </div>
                <div className="inquiry-detail__answer-text">{state.inquiry.answer}</div>
              </>
            )}
          </section>
        </article>
      )}
    </main>
  )
}
