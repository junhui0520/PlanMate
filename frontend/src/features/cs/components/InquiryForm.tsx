// ADM-05-01 1:1 문의 입력 창 (와이어프레임 E-05). 새로 쓰기와 수정에 같이 쓴다.
// - 유형 [계정] [이용 제한 이의] [오류] [기타] 중 하나, 제목 한 줄 "0/100", 본문 여러 줄(처음 8줄) "0/3,000"
// - [등록]·[저장]은 세 칸을 모두 채웠을 때만 활성. 처리 중에는 비활성 + '등록 중...'/'저장 중...'
// - 제어문자(탭 등)는 공백 1칸으로 바꾸고, 줄바꿈은 본문에서만 남긴다(TRP-01-01 규칙과 같음)
// - 길이 오류는 그 칸 아래에. 서버 칸별 문구가 와도 같은 자리에 보인다.
import { useState, type ChangeEvent } from 'react'
import { Button } from '../../../shared/components/Button'
import { Input } from '../../../shared/components/Input'
import { countChars, isBlank, replaceControlChars, sliceChars } from '../../../shared/utils/validation'
import {
  INQUIRY_BODY_LENGTH,
  INQUIRY_BODY_MAX,
  INQUIRY_BODY_MIN,
  INQUIRY_CATEGORIES,
  INQUIRY_TITLE_LENGTH,
  INQUIRY_TITLE_MAX,
  INQUIRY_TITLE_MIN,
  type InquiryCategory,
  type InquiryInput,
} from '../api/csApi'

export interface InquiryFieldErrors {
  title?: string
  body?: string
}

interface InquiryFormProps {
  initialCategory: InquiryCategory | null // 이용 제한 안내 띠에서 오면 'RESTRICTION'
  initialTitle?: string
  initialBody?: string
  submitLabel: string // '등록' / '저장'
  submittingLabel: string // '등록 중...' / '저장 중...'
  submitting: boolean
  serverErrors?: InquiryFieldErrors
  onSubmit: (input: InquiryInput) => void
}

function validate(title: string, body: string): InquiryFieldErrors {
  const t = countChars(title.trim())
  const b = countChars(body.trim())
  return {
    title: t < INQUIRY_TITLE_MIN || t > INQUIRY_TITLE_MAX ? INQUIRY_TITLE_LENGTH : undefined,
    body: b < INQUIRY_BODY_MIN || b > INQUIRY_BODY_MAX ? INQUIRY_BODY_LENGTH : undefined,
  }
}

export function InquiryForm({
  initialCategory,
  initialTitle = '',
  initialBody = '',
  submitLabel,
  submittingLabel,
  submitting,
  serverErrors,
  onSubmit,
}: InquiryFormProps) {
  const [category, setCategory] = useState<InquiryCategory | null>(initialCategory)
  const [title, setTitle] = useState(initialTitle)
  const [body, setBody] = useState(initialBody)
  const [errors, setErrors] = useState<InquiryFieldErrors>({})
  const [seenServerErrors, setSeenServerErrors] = useState(serverErrors)

  // 서버 칸별 문구가 새로 오면 그 칸 아래에 (렌더 중 비교, effect 안 setState 피함)
  if (serverErrors !== seenServerErrors) {
    setSeenServerErrors(serverErrors)
    if (serverErrors) setErrors(serverErrors)
  }

  const filled = category !== null && !isBlank(title) && !isBlank(body)

  const changeBody = (e: ChangeEvent<HTMLTextAreaElement>) => {
    const next = e.target.value.replace(/\r\n?/g, '\n').split('\n').map(replaceControlChars).join('\n')
    setBody(sliceChars(next, INQUIRY_BODY_MAX))
    if (errors.body) setErrors((prev) => ({ ...prev, body: undefined }))
  }

  const submit = () => {
    if (!filled || submitting || category === null) return // 같은 요청 다시 보내지 않음
    const found = validate(title, body)
    setErrors(found)
    if (found.title || found.body) return
    onSubmit({ category, title: title.trim(), body: body.trim() })
  }

  return (
    <div className="inquiry-form">
      <div className="pm-field">
        <span className="pm-field__label" id="inquiry-category">
          유형
        </span>
        <div className="inquiry-form__chips" role="radiogroup" aria-labelledby="inquiry-category">
          {INQUIRY_CATEGORIES.map((c) => (
            <button
              key={c.value}
              type="button"
              role="radio"
              aria-checked={category === c.value}
              className={category === c.value ? 'inquiry-form__chip is-on' : 'inquiry-form__chip'}
              onClick={() => setCategory(c.value)}
            >
              {c.label}
            </button>
          ))}
        </div>
      </div>

      <Input
        label="제목"
        value={title}
        onValueChange={(v) => {
          setTitle(replaceControlChars(v))
          if (errors.title) setErrors((prev) => ({ ...prev, title: undefined }))
        }}
        maxChars={INQUIRY_TITLE_MAX}
        showCount
        error={errors.title}
      />

      <div className="pm-field">
        <label className="pm-field__label" htmlFor="inquiry-body">
          본문
        </label>
        <textarea
          id="inquiry-body"
          className="pm-field__input inquiry-form__body"
          rows={8}
          placeholder="문의 내용을 자세히 적어 주세요"
          value={body}
          aria-invalid={errors.body ? true : undefined}
          onChange={changeBody}
        />
        {errors.body && <p className="pm-field__error">{errors.body}</p>}
        <span className="pm-field__count">
          {countChars(body).toLocaleString('ko-KR')}/{INQUIRY_BODY_MAX.toLocaleString('ko-KR')}
        </span>
      </div>

      <div className="inquiry-form__actions">
        <Button onClick={submit} disabled={!filled} loading={submitting} loadingText={submittingLabel}>
          {submitLabel}
        </Button>
      </div>
    </div>
  )
}
