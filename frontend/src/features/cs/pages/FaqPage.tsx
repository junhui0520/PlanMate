// ADM-03-01 자주 묻는 질문 (/cs/faq, 와이어프레임 E-04). 로그인 없이 가능(비회원 포함)
// 공개 FAQ를 FAQ ID 순서로 질문만 한 번에 보여 주고, 질문을 누르면 아래로 답변을 펼친다(검색창 없음).
// 여러 개를 동시에 펼칠 수 있다(정의서에 하나만 펼치라는 규칙 없음).
import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router'
import { Button } from '../../../shared/components/Button'
import { EmptyState } from '../../../shared/components/EmptyState'
import { Loading } from '../../../shared/components/Loading'
import { useAuth } from '../../auth/hooks/useAuth'
import { getFaqs, type FaqItemData } from '../api/csApi'
import FaqItem from '../components/FaqItem'
import './FaqPage.css'

type ListState = { status: 'loading' } | { status: 'error' } | { status: 'done'; items: FaqItemData[] }

const LOAD_FAILED = 'FAQ를 불러오지 못했어요.' // ADM-03-01 실패
const EMPTY = '등록된 FAQ가 없어요. 1:1 문의를 이용해 주세요.' // ADM-03-01 FAQ 없음
const INQUIRY_PATH = '/cs/inquiries/new' // ADM-05-01 1:1 문의하기

export default function FaqPage() {
  const navigate = useNavigate()
  const { member } = useAuth()
  const [state, setState] = useState<ListState>({ status: 'loading' })
  const [reloadKey, setReloadKey] = useState(0)
  const [openIds, setOpenIds] = useState<ReadonlySet<number>>(new Set())

  useEffect(() => {
    let ignore = false
    getFaqs()
      .then((items) => {
        if (!ignore) setState({ status: 'done', items })
      })
      .catch(() => {
        if (!ignore) setState({ status: 'error' })
      })
    return () => {
      ignore = true
    }
  }, [reloadKey])

  const retry = () => {
    setState({ status: 'loading' })
    setReloadKey((k) => k + 1)
  }

  const toggle = (faqId: number) =>
    setOpenIds((prev) => {
      const next = new Set(prev)
      if (next.has(faqId)) next.delete(faqId)
      else next.add(faqId)
      return next
    })

  // [1:1 문의하기]: 회원은 문의 작성으로, 비회원은 로그인 뒤 문의 작성으로
  const goInquiry = () =>
    navigate(member ? INQUIRY_PATH : `/login?returnTo=${encodeURIComponent(INQUIRY_PATH)}`)

  return (
    <main className="faq-page">
      <h1 className="faq-page__title">자주 묻는 질문</h1>

      {/* 불러오는 중: 목록 자리에 빈 줄 3개(스켈레톤) */}
      {state.status === 'loading' && (
        <div className="faq-skeleton">
          <Loading count={3} />
        </div>
      )}

      {state.status === 'error' && (
        <EmptyState
          message={LOAD_FAILED}
          action={
            <Button variant="secondary" onClick={retry}>
              다시 시도
            </Button>
          }
        />
      )}

      {state.status === 'done' && state.items.length === 0 && (
        <EmptyState
          message={EMPTY}
          action={
            <Button variant="secondary" onClick={goInquiry}>
              1:1 문의하기
            </Button>
          }
        />
      )}

      {state.status === 'done' && state.items.length > 0 && (
        <ul className="faq-list">
          {state.items.map((faq) => (
            <li key={faq.faqId}>
              <FaqItem faq={faq} open={openIds.has(faq.faqId)} onToggle={() => toggle(faq.faqId)} />
            </li>
          ))}
        </ul>
      )}
    </main>
  )
}
