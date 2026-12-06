// SUP-02-01~04 체크리스트 항목 한 줄 · 완료 체크.
// - 공동: 내용 · 체크 인원 "2/4" · 내 체크박스 · x (조회 참여자는 체크박스·x 없음)
// - 개인: 체크박스 · 내용 · x (내 항목만 체크박스를 누를 수 있고 x가 보임)
// - 내용을 누르면 입력칸으로 바뀜 → Enter 저장, Esc 취소 (바꿀 수 있는 항목만)
// - 완료 항목은 줄긋기 없이 회색 글자 + '완료' 표시 (공동 SUP-02-01, 개인도 같게 SUP-02-04, 12/04·12/06 결정)
// - 공동: 아직 체크 안 한 사람 "아직: 지은, 민수, 하늘 외 2명" (3명까지 이름, 넘으면 "외 n명", 마우스를 올리면 전체, 완료면 숨김)
import { useState, type KeyboardEvent } from 'react'
import { Input } from '../../../shared/components/Input'
import { isBlank, replaceControlChars } from '../../../shared/utils/validation'
import { CONTENT_MAX } from '../api/checklistApi'

interface ChecklistItemProps {
  variant: 'shared' | 'personal'
  content: string
  completed: boolean // 공동: 모두 체크 / 개인: 체크함
  checked: boolean // 내 체크박스 상태 (공동: 내 체크, 개인: 완료)
  countText?: string // 공동만 "2/4"
  unchecked?: string[] // 공동만: 아직 체크 안 한 사람 닉네임 (참여자 순서)
  editable: boolean // 체크·수정·삭제 가능
  onToggle: (checked: boolean) => void
  onSaveContent: (content: string) => Promise<boolean>
  onDelete: () => void
}

export function ChecklistItem({
  variant,
  content,
  completed,
  checked,
  countText,
  unchecked = [],
  editable,
  onToggle,
  onSaveContent,
  onDelete,
}: ChecklistItemProps) {
  const [editing, setEditing] = useState(false)
  const [draft, setDraft] = useState(content)
  const [saving, setSaving] = useState(false)

  const startEdit = () => {
    if (!editable) return
    setDraft(content)
    setEditing(true)
  }

  const save = async () => {
    const next = draft.trim()
    // 비었거나 그대로면 저장하지 않고 닫음 (내용 없음: 안내 없음)
    if (isBlank(next) || next === content) {
      setEditing(false)
      return
    }
    setSaving(true)
    const ok = await onSaveContent(next)
    setSaving(false)
    if (ok) setEditing(false)
  }

  const onKeyDown = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.nativeEvent.isComposing) return
    if (e.key === 'Enter') {
      e.preventDefault()
      void save()
    } else if (e.key === 'Escape') {
      e.preventDefault()
      setEditing(false)
    }
  }

  const text = editing ? (
    <div className="checklist-item__edit">
      <Input
        aria-label="항목 내용 수정"
        value={draft}
        onValueChange={(v) => setDraft(replaceControlChars(v))}
        maxChars={CONTENT_MAX}
        disabled={saving}
        autoFocus
        onKeyDown={onKeyDown}
        onBlur={() => {
          if (!saving) setEditing(false)
        }}
      />
    </div>
  ) : editable ? (
    <button type="button" className="checklist-item__text" title="눌러서 수정" onClick={startEdit}>
      {content}
    </button>
  ) : (
    <span className="checklist-item__text checklist-item__text--readonly">{content}</span>
  )

  const box = editable ? (
    <input
      type="checkbox"
      className="checklist-item__check"
      aria-label={`${content} ${variant === 'shared' ? '내 체크' : '완료'}`}
      checked={checked}
      onChange={(e) => onToggle(e.target.checked)}
    />
  ) : variant === 'personal' ? (
    // 다른 사람 항목: 보기만 (체크 상태만 보임)
    <input type="checkbox" className="checklist-item__check" aria-label={`${content} 완료`} checked={checked} disabled />
  ) : null

  const remove = editable ? (
    <button type="button" className="checklist-icon-btn checklist-item__delete" aria-label={`${content} 삭제`} onClick={onDelete}>
      ×
    </button>
  ) : null

  const done = completed && !editing ? <span className="checklist-item__done">완료</span> : null

  if (variant === 'shared') {
    const waiting = completed ? '' : uncheckedText(unchecked)
    return (
      <li className={completed ? 'checklist-item checklist-item--shared is-done' : 'checklist-item checklist-item--shared'}>
        <div className="checklist-item__body">
          <div className="checklist-item__main">
            {text}
            {done}
          </div>
          {waiting && (
            <p
              className="checklist-item__waiting"
              title={`아직 체크 안 한 사람: ${unchecked.join(', ')}`}
              aria-label={`아직 체크 안 한 사람: ${unchecked.join(', ')}`}
            >
              {waiting}
            </p>
          )}
        </div>
        <span className="checklist-item__count">{countText}</span>
        <span className="checklist-item__box">{box}</span>
        <span className="checklist-item__remove">{remove}</span>
      </li>
    )
  }

  return (
    <li className={completed ? 'checklist-item checklist-item--personal is-done' : 'checklist-item checklist-item--personal'}>
      {box}
      <div className="checklist-item__main">
        {text}
        {done}
      </div>
      {remove}
    </li>
  )
}

// SUP-02-01 "아직: 지은, 민수, 하늘 외 2명" (3명까지 이름, 아무도 없으면 빈 글자)
const WAITING_SHOWN = 3
function uncheckedText(names: string[]): string {
  if (names.length === 0) return ''
  const shown = names.slice(0, WAITING_SHOWN).join(', ')
  const rest = names.length - WAITING_SHOWN
  return rest > 0 ? `아직: ${shown} 외 ${rest}명` : `아직: ${shown}`
}
