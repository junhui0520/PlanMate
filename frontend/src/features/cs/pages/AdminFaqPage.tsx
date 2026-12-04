// ADM-04-01 FAQ 관리 (/admin/faqs). 관리자만(서버가 확인, 아니면 "관리자만 사용할 수 있어요.")
// 한 페이지 안에서 두 화면을 바꿔 보여 준다(주소는 하나, 12/04 결정):
//   - 목록(와이어프레임 E-08): 질문 · 공개 여부 고르는 칸, FAQ ID 순. 고르면 바로 저장 → "저장 완료"
//   - 등록·수정(E-09): [+] 또는 질문을 눌러 들어감. 질문·답변·공개 여부 → [저장] → "저장 완료" 뒤 목록으로
// 새로고침하면 목록으로 돌아온다. 삭제 버튼 없음(비공개로만 내림). 처리 중에는 누른 버튼 비활성 + '저장 중...'.
import { useEffect, useState, type ChangeEvent } from 'react'
import { ApiError } from '../../../shared/api/client'
import { Button } from '../../../shared/components/Button'
import { EmptyState } from '../../../shared/components/EmptyState'
import { Input } from '../../../shared/components/Input'
import { Loading } from '../../../shared/components/Loading'
import { useToast } from '../../../shared/hooks/useToast'
import { countChars } from '../../../shared/utils/validation'
import {
  changeFaqPublic,
  createFaq,
  FAQ_ANSWER_LENGTH,
  FAQ_ANSWER_MAX,
  FAQ_ANSWER_MIN,
  FAQ_QUESTION_LENGTH,
  FAQ_QUESTION_MAX,
  FAQ_QUESTION_MIN,
  getAdminFaq,
  getAdminFaqs,
  updateFaq,
  type FaqItemData,
} from '../api/csApi'
import './AdminFaqPage.css'

const LOAD_FAILED = 'FAQ를 불러오지 못했어요.'
const SAVED = '저장 완료' // ADM-04-01 성공
const SAVE_FAILED = '저장하지 못했어요. 다시 시도해 주세요.' // 정의서에 저장 실패 문구가 없어 다른 화면과 같은 문구
const EMPTY = '등록된 FAQ가 없어요.' // 관리자 목록 빈 상태 (정의서에 없음, 사용자 화면 문구 앞부분)

type View = { mode: 'list' } | { mode: 'new' } | { mode: 'edit'; faqId: number }

// 관리자가 아니면(403) 서버 문구 "관리자만 사용할 수 있어요."를 그대로, 그 밖에는 기본 문구
function errorText(e: unknown, fallback: string): string {
  return e instanceof ApiError && e.status === 403 && e.message ? e.message : fallback
}

export default function AdminFaqPage() {
  const [view, setView] = useState<View>({ mode: 'list' })
  return view.mode === 'list' ? (
    <FaqList onNew={() => setView({ mode: 'new' })} onEdit={(faqId) => setView({ mode: 'edit', faqId })} />
  ) : (
    <FaqForm
      key={view.mode === 'edit' ? view.faqId : 'new'}
      faqId={view.mode === 'edit' ? view.faqId : null}
      onBack={() => setView({ mode: 'list' })}
    />
  )
}

// ===== E-08 목록 =====

type ListState = { status: 'loading' } | { status: 'error'; message: string } | { status: 'done'; items: FaqItemData[] }

function FaqList({ onNew, onEdit }: { onNew: () => void; onEdit: (faqId: number) => void }) {
  const toast = useToast()
  const [state, setState] = useState<ListState>({ status: 'loading' })
  const [reloadKey, setReloadKey] = useState(0)
  const [changing, setChanging] = useState<ReadonlySet<number>>(new Set()) // 공개 여부 저장 중인 FAQ

  useEffect(() => {
    let ignore = false
    getAdminFaqs()
      .then((items) => {
        if (!ignore) setState({ status: 'done', items })
      })
      .catch((e: unknown) => {
        if (!ignore) setState({ status: 'error', message: errorText(e, LOAD_FAILED) })
      })
    return () => {
      ignore = true
    }
  }, [reloadKey])

  const retry = () => {
    setState({ status: 'loading' })
    setReloadKey((k) => k + 1)
  }

  const setItem = (next: FaqItemData) =>
    setState((prev) =>
      prev.status === 'done' ? { ...prev, items: prev.items.map((i) => (i.faqId === next.faqId ? next : i)) } : prev,
    )

  // 공개 여부 고르는 칸: 고르면 바로 저장. 실패하면 원래 값으로 되돌림
  const changePublic = async (item: FaqItemData, isPublic: boolean) => {
    if (changing.has(item.faqId) || item.isPublic === isPublic) return
    setChanging((prev) => new Set(prev).add(item.faqId))
    setItem({ ...item, isPublic })
    try {
      setItem(await changeFaqPublic(item.faqId, isPublic))
      toast.show({ message: SAVED })
    } catch (e) {
      setItem(item)
      toast.show({ message: errorText(e, SAVE_FAILED), type: 'error' })
    } finally {
      setChanging((prev) => {
        const next = new Set(prev)
        next.delete(item.faqId)
        return next
      })
    }
  }

  return (
    <main className="admin-faq">
      <div className="admin-faq__head">
        <h1 className="admin-faq__title">FAQ 관리</h1>
        <Button aria-label="FAQ 등록" onClick={onNew}>
          +
        </Button>
      </div>

      {state.status === 'loading' && (
        <div className="admin-faq__skeleton">
          <Loading count={3} />
        </div>
      )}

      {state.status === 'error' && (
        <EmptyState
          message={state.message}
          action={
            <Button variant="secondary" onClick={retry}>
              다시 시도
            </Button>
          }
        />
      )}

      {state.status === 'done' && state.items.length === 0 && <EmptyState message={EMPTY} />}

      {state.status === 'done' && state.items.length > 0 && (
        <table className="admin-faq__table">
          <thead>
            <tr>
              <th scope="col">질문</th>
              <th scope="col" className="admin-faq__public-col">
                공개 여부
              </th>
            </tr>
          </thead>
          <tbody>
            {state.items.map((item) => (
              <tr key={item.faqId}>
                <td>
                  {/* 질문을 누르면 수정(E-09) */}
                  <button type="button" className="admin-faq__question" onClick={() => onEdit(item.faqId)}>
                    {item.question}
                  </button>
                </td>
                <td className="admin-faq__public-col">
                  {/* 공개 / 비공개 글자로만 (배경색 없음) */}
                  <select
                    className="pm-field__input admin-faq__select"
                    aria-label={`${item.question} 공개 여부`}
                    value={item.isPublic ? 'Y' : 'N'}
                    disabled={changing.has(item.faqId)}
                    onChange={(e) => void changePublic(item, e.target.value === 'Y')}
                  >
                    <option value="Y">공개</option>
                    <option value="N">비공개</option>
                  </select>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </main>
  )
}

// ===== E-09 등록·수정 =====

interface FieldErrors {
  question?: string
  answer?: string
}

function validate(question: string, answer: string): FieldErrors {
  const q = countChars(question.trim())
  const a = countChars(answer.trim())
  return {
    question: q < FAQ_QUESTION_MIN || q > FAQ_QUESTION_MAX ? FAQ_QUESTION_LENGTH : undefined,
    answer: a < FAQ_ANSWER_MIN || a > FAQ_ANSWER_MAX ? FAQ_ANSWER_LENGTH : undefined,
  }
}

function FaqForm({ faqId, onBack }: { faqId: number | null; onBack: () => void }) {
  const toast = useToast()
  const editing = faqId !== null
  const [loadState, setLoadState] = useState<'loading' | 'error' | 'ready'>(editing ? 'loading' : 'ready')
  const [loadMessage, setLoadMessage] = useState(LOAD_FAILED)
  const [reloadKey, setReloadKey] = useState(0)
  const [question, setQuestion] = useState('')
  const [answer, setAnswer] = useState('')
  const [isPublic, setIsPublic] = useState(false) // 새 FAQ는 처음 [비공개]
  const [errors, setErrors] = useState<FieldErrors>({})
  const [saving, setSaving] = useState(false)

  // 수정: 지금 값으로 채움
  useEffect(() => {
    if (faqId === null) return
    let ignore = false
    getAdminFaq(faqId)
      .then((faq) => {
        if (ignore) return
        setQuestion(faq.question)
        setAnswer(faq.answer)
        setIsPublic(faq.isPublic)
        setLoadState('ready')
      })
      .catch((e: unknown) => {
        if (ignore) return
        setLoadMessage(errorText(e, LOAD_FAILED))
        setLoadState('error')
      })
    return () => {
      ignore = true
    }
  }, [faqId, reloadKey])

  const save = async () => {
    if (saving) return // 같은 요청 다시 보내지 않음
    const found = validate(question, answer)
    setErrors(found)
    if (found.question || found.answer) return
    setSaving(true)
    try {
      const input = { question: question.trim(), answer: answer.trim(), isPublic }
      if (faqId === null) await createFaq(input)
      else await updateFaq(faqId, input)
      toast.show({ message: SAVED })
      onBack()
    } catch (e) {
      // 서버 칸별 문구(길이 오류)가 오면 그 칸 아래에
      if (e instanceof ApiError && e.fieldErrors.length > 0) {
        const next: FieldErrors = {}
        for (const f of e.fieldErrors) {
          if (f.field === 'question') next.question = f.message
          if (f.field === 'answer') next.answer = f.message
        }
        setErrors(next)
      } else {
        toast.show({ message: errorText(e, SAVE_FAILED), type: 'error' })
      }
      setSaving(false)
    }
  }

  return (
    <main className="admin-faq admin-faq--form">
      <Button variant="text" className="admin-faq__back" onClick={onBack}>
        ← FAQ 목록
      </Button>
      <h1 className="admin-faq__title">{editing ? 'FAQ 수정' : 'FAQ 등록'}</h1>

      {loadState === 'loading' && <Loading count={3} />}
      {loadState === 'error' && (
        <EmptyState
          message={loadMessage}
          action={
            <Button
              variant="secondary"
              onClick={() => {
                setLoadState('loading')
                setReloadKey((k) => k + 1)
              }}
            >
              다시 시도
            </Button>
          }
        />
      )}

      {loadState === 'ready' && (
        <div className="admin-faq__form">
          {/* 질문: 한 줄 입력칸, "0/500" */}
          <Input
            label="질문"
            value={question}
            onValueChange={(v) => {
              setQuestion(v)
              if (errors.question) setErrors((prev) => ({ ...prev, question: undefined }))
            }}
            maxChars={FAQ_QUESTION_MAX}
            showCount
            error={errors.question}
          />

          {/* 답변: 여러 줄 입력칸(처음 8줄), "0/3,000" */}
          <div className="pm-field">
            <label className="pm-field__label" htmlFor="admin-faq-answer">
              답변
            </label>
            <textarea
              id="admin-faq-answer"
              className="pm-field__input admin-faq__answer"
              rows={8}
              value={answer}
              aria-invalid={errors.answer ? true : undefined}
              onChange={(e: ChangeEvent<HTMLTextAreaElement>) => {
                setAnswer(e.target.value)
                if (errors.answer) setErrors((prev) => ({ ...prev, answer: undefined }))
              }}
            />
            {errors.answer && <p className="pm-field__error">{errors.answer}</p>}
            <span className="pm-field__count">
              {countChars(answer).toLocaleString('ko-KR')}/{FAQ_ANSWER_MAX.toLocaleString('ko-KR')}
            </span>
          </div>

          {/* 공개 여부: [공개] [비공개] 중 하나 */}
          <div className="pm-field">
            <span className="pm-field__label" id="admin-faq-public">
              공개 여부
            </span>
            <div className="admin-faq__toggle" role="group" aria-labelledby="admin-faq-public">
              <button
                type="button"
                className={isPublic ? 'admin-faq__toggle-btn is-on' : 'admin-faq__toggle-btn'}
                aria-pressed={isPublic}
                onClick={() => setIsPublic(true)}
              >
                공개
              </button>
              <button
                type="button"
                className={!isPublic ? 'admin-faq__toggle-btn is-on' : 'admin-faq__toggle-btn'}
                aria-pressed={!isPublic}
                onClick={() => setIsPublic(false)}
              >
                비공개
              </button>
            </div>
          </div>

          <div className="admin-faq__actions">
            <Button onClick={() => void save()} loading={saving} loadingText="저장 중...">
              저장
            </Button>
          </div>
        </div>
      )}
    </main>
  )
}
