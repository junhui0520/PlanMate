// ADM-06-02 관리자 답변 입력칸 (와이어프레임 E-11). 처음 등록과 수정에 같이 쓴다.
// - 여러 줄 입력칸(처음 8줄) "0/3,000". 줄바꿈은 남기고 다른 제어문자(탭 등)는 공백 1칸으로
// - 5~3,000자가 아니면 칸 아래 "답변은 5~3,000자로 입력해 주세요." (서버 칸별 문구도 같은 자리)
// - [등록]·[저장]: 처리 중에는 비활성 + '등록 중...'/'저장 중...'
import { useState, type ChangeEvent } from 'react'
import { Button } from '../../../shared/components/Button'
import { countChars, isBlank, replaceControlChars, sliceChars } from '../../../shared/utils/validation'
import { ANSWER_LENGTH, ANSWER_MAX, ANSWER_MIN } from '../api/csApi'

interface AnswerFormProps {
  initialAnswer?: string
  submitLabel: string // '등록' / '저장'
  submittingLabel: string // '등록 중...' / '저장 중...'
  submitting: boolean
  serverError?: string
  onSubmit: (answer: string) => void
  onCancel?: () => void // 수정 중일 때만 [취소]
}

export function AnswerForm({
  initialAnswer = '',
  submitLabel,
  submittingLabel,
  submitting,
  serverError,
  onSubmit,
  onCancel,
}: AnswerFormProps) {
  const [answer, setAnswer] = useState(initialAnswer)
  const [error, setError] = useState<string | undefined>(undefined)
  const [seenServerError, setSeenServerError] = useState(serverError)

  // 서버 칸별 문구가 새로 오면 칸 아래에 (렌더 중 비교, effect 안 setState 피함)
  if (serverError !== seenServerError) {
    setSeenServerError(serverError)
    if (serverError) setError(serverError)
  }

  const change = (e: ChangeEvent<HTMLTextAreaElement>) => {
    const next = e.target.value.replace(/\r\n?/g, '\n').split('\n').map(replaceControlChars).join('\n')
    setAnswer(sliceChars(next, ANSWER_MAX))
    if (error) setError(undefined)
  }

  const submit = () => {
    if (submitting || isBlank(answer)) return // 같은 요청 다시 보내지 않음
    const length = countChars(answer.trim())
    if (length < ANSWER_MIN || length > ANSWER_MAX) {
      setError(ANSWER_LENGTH)
      return
    }
    onSubmit(answer.trim())
  }

  return (
    <div className="admin-inquiry__answer-form">
      <div className="pm-field">
        <label className="pm-field__label" htmlFor="admin-inquiry-answer">
          답변
        </label>
        <textarea
          id="admin-inquiry-answer"
          className="pm-field__input admin-inquiry__textarea"
          rows={8}
          value={answer}
          aria-invalid={error ? true : undefined}
          onChange={change}
        />
        {error && <p className="pm-field__error">{error}</p>}
        <span className="pm-field__count">
          {countChars(answer).toLocaleString('ko-KR')}/{ANSWER_MAX.toLocaleString('ko-KR')}
        </span>
      </div>
      <div className="admin-inquiry__actions">
        {onCancel && (
          <Button variant="secondary" onClick={onCancel} disabled={submitting}>
            취소
          </Button>
        )}
        <Button onClick={submit} disabled={isBlank(answer)} loading={submitting} loadingText={submittingLabel}>
          {submitLabel}
        </Button>
      </div>
    </div>
  )
}
