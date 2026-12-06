// ADM-05-02 내 문의 목록 (/cs/inquiries, 와이어프레임 E-06)
// - 표: 유형 | 제목 | 상태(접수 회색 / 답변 완료 초록) | 등록 시각 / 관리. 등록 최신순 10개씩, 아래로 내리면 다음 10개
// - 접수(답변 전) 줄에는 등록 시각 옆에 [수정] 연필·[삭제] 빨간 휴지통 아이콘(Figma 디자이너 수정안).
//   피그마의 접수 줄에는 시각이 없지만 정의서 칸에 '등록 시각'이 있어 둘 다 보인다(12/04 결정)
// - 줄을 누르면 상세. [삭제] → 확인 창 "문의를 삭제할까요?" → 삭제 → 목록을 처음부터 다시 읽음 (ADM-05-01)
// - 문의 없음: "아직 남긴 문의가 없어요."
import { useCallback, useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router'
import { ApiError } from '../../../shared/api/client'
import { Button } from '../../../shared/components/Button'
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog'
import { EmptyState } from '../../../shared/components/EmptyState'
import { Loading } from '../../../shared/components/Loading'
import { useToast } from '../../../shared/hooks/useToast'
import { formatRecordedAt } from '../../../shared/utils/date'
import {
  deleteInquiry,
  getMyInquiries,
  INQUIRY_STATUS_LABEL,
  inquiryCategoryLabel,
  type InquirySummary,
} from '../api/csApi'
import { PencilIcon, TrashIcon } from '../components/InquiryIcons'
import './InquiryPages.css'

const EMPTY = '아직 남긴 문의가 없어요.' // ADM-05-02
const LOAD_FAILED = '문의를 불러오지 못했어요.' // 정의서에 없어 FAQ 화면과 같은 모양
const DELETE_FAILED = '삭제하지 못했어요. 다시 시도해 주세요.' // 정의서에 없어 다른 화면과 같은 문구
const DELETE_CONFIRM = '문의를 삭제할까요?' // ADM-05-01

function errorText(e: unknown, fallback: string): string {
  return e instanceof ApiError && e.code && e.message ? e.message : fallback
}

type ListState =
  | { status: 'loading' }
  | { status: 'error' }
  | { status: 'done'; items: InquirySummary[]; hasNext: boolean; page: number }

export default function InquiryListPage() {
  const navigate = useNavigate()
  const toast = useToast()
  const [state, setState] = useState<ListState>({ status: 'loading' })
  const [reloadKey, setReloadKey] = useState(0)
  const [loadingMore, setLoadingMore] = useState(false)
  const [moreFailed, setMoreFailed] = useState(false)
  const [deleteTarget, setDeleteTarget] = useState<InquirySummary | null>(null)
  const [deleting, setDeleting] = useState(false)
  const sentinelRef = useRef<HTMLDivElement>(null)

  // 첫 10개
  useEffect(() => {
    let ignore = false
    getMyInquiries(0)
      .then((res) => {
        if (!ignore) setState({ status: 'done', items: res.content, hasNext: res.hasNext, page: 0 })
      })
      .catch(() => {
        if (!ignore) setState({ status: 'error' })
      })
    return () => {
      ignore = true
    }
  }, [reloadKey])

  const reload = () => {
    setState({ status: 'loading' })
    setMoreFailed(false)
    setReloadKey((k) => k + 1)
  }

  // 다음 10개 (같은 문의가 두 번 나오지 않게 ID로 거름)
  const loadMore = useCallback(() => {
    if (state.status !== 'done' || !state.hasNext || loadingMore) return
    const nextPage = state.page + 1
    setLoadingMore(true)
    setMoreFailed(false)
    getMyInquiries(nextPage)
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
  }, [state, loadingMore, toast])

  useEffect(() => {
    const target = sentinelRef.current
    if (!target || moreFailed) return
    const observer = new IntersectionObserver((entries) => {
      if (entries[0].isIntersecting) loadMore()
    })
    observer.observe(target)
    return () => observer.disconnect()
  }, [loadMore, moreFailed])

  const goDelete = async () => {
    const target = deleteTarget
    if (!target || deleting) return
    setDeleting(true)
    try {
      await deleteInquiry(target.inquiryId)
      setDeleteTarget(null)
      reload() // 뒤 페이지가 한 칸씩 당겨지므로 처음부터 다시 읽음
    } catch (e) {
      setDeleteTarget(null)
      toast.show({ message: errorText(e, DELETE_FAILED), type: 'error' })
      if (e instanceof ApiError && e.status === 409) reload() // 그사이 답변이 달림
    } finally {
      setDeleting(false)
    }
  }

  return (
    <main className="inquiry-page inquiry-page--wide">
      <h1 className="inquiry-page__title">내 문의</h1>

      {state.status === 'loading' && <Loading count={3} />}

      {state.status === 'error' && (
        <EmptyState
          message={LOAD_FAILED}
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
          <table className="inquiry-table">
            <thead>
              <tr>
                <th scope="col" className="inquiry-table__category">
                  유형
                </th>
                <th scope="col">제목</th>
                <th scope="col" className="inquiry-table__status">
                  상태
                </th>
                <th scope="col" className="inquiry-table__time">
                  등록 시각 / 관리
                </th>
              </tr>
            </thead>
            <tbody>
              {state.items.map((item) => (
                <tr key={item.inquiryId}>
                  <td className="inquiry-table__category">
                    <span className="inquiry-badge">{inquiryCategoryLabel(item.category)}</span>
                  </td>
                  <td>
                    <button
                      type="button"
                      className="inquiry-table__title"
                      onClick={() => navigate(`/cs/inquiries/${item.inquiryId}`)}
                    >
                      {item.title}
                    </button>
                  </td>
                  <td className="inquiry-table__status">
                    <span className={`inquiry-badge inquiry-badge--${item.status.toLowerCase()}`}>
                      {INQUIRY_STATUS_LABEL[item.status]}
                    </span>
                  </td>
                  <td className="inquiry-table__time">
                    <div className="inquiry-table__manage">
                      <span>{formatRecordedAt(item.createdAt)}</span>
                      {item.status === 'RECEIVED' && (
                        <>
                          <button
                            type="button"
                            className="inquiry-icon-btn"
                            aria-label={`${item.title} 수정`}
                            title="수정"
                            onClick={() => navigate(`/cs/inquiries/${item.inquiryId}/edit`)}
                          >
                            <PencilIcon />
                          </button>
                          <button
                            type="button"
                            className="inquiry-icon-btn inquiry-icon-btn--danger"
                            aria-label={`${item.title} 삭제`}
                            title="삭제"
                            onClick={() => setDeleteTarget(item)}
                          >
                            <TrashIcon />
                          </button>
                        </>
                      )}
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          {loadingMore && <Loading count={1} />}
          {state.hasNext && <div ref={sentinelRef} className="inquiry-sentinel" aria-hidden="true" />}
        </>
      )}

      <ConfirmDialog
        open={deleteTarget !== null}
        message={DELETE_CONFIRM}
        confirmLabel="삭제"
        confirmLoading={deleting}
        confirmLoadingText="삭제 중..."
        onConfirm={() => void goDelete()}
        onCancel={() => setDeleteTarget(null)}
      />
    </main>
  )
}
