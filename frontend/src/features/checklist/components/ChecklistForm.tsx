// SUP-02-02·04 항목 추가 입력칸 (목록 맨 아래 한 줄 + [+]).
// - 100자가 되면 더 입력되지 않음, 제어문자(탭 등)는 공백 1칸으로 (TRP-01-01 규칙)
// - Enter 또는 [+] → 바로 저장. 내용이 비면 저장하지 않음(안내 없음). 처리 중에는 입력칸 잠금
import { useState, type KeyboardEvent } from 'react'
import { Input } from '../../../shared/components/Input'
import { isBlank, replaceControlChars } from '../../../shared/utils/validation'
import { CONTENT_MAX } from '../api/checklistApi'

interface ChecklistFormProps {
  placeholder: string // "준비물이나 할 일 추가" / "내 준비물 추가"
  label: string // 화면 읽기용 칸 이름
  onAdd: (content: string) => Promise<boolean> // 저장되면 true → 입력칸 비움
}

export function ChecklistForm({ placeholder, label, onAdd }: ChecklistFormProps) {
  const [value, setValue] = useState('')
  const [saving, setSaving] = useState(false)

  const submit = async () => {
    if (saving || isBlank(value)) return
    setSaving(true)
    const ok = await onAdd(value.trim())
    setSaving(false)
    if (ok) setValue('')
  }

  const onKeyDown = (e: KeyboardEvent<HTMLInputElement>) => {
    // 한글 조합 중 Enter는 글자 확정이라 저장하지 않음
    if (e.key === 'Enter' && !e.nativeEvent.isComposing) {
      e.preventDefault()
      void submit()
    }
  }

  return (
    <div className="checklist-form">
      <Input
        aria-label={label}
        placeholder={placeholder}
        value={value}
        onValueChange={(v) => setValue(replaceControlChars(v))}
        maxChars={CONTENT_MAX}
        disabled={saving}
        onKeyDown={onKeyDown}
      />
      <button
        type="button"
        className="checklist-icon-btn checklist-form__add"
        aria-label={`${label} 추가`}
        disabled={saving || isBlank(value)}
        onClick={() => void submit()}
      >
        +
      </button>
    </div>
  )
}
