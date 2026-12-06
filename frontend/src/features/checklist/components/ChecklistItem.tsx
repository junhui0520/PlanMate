// SUP-02-01~04 체크리스트 항목 한 줄 · 완료 체크.
// - 공동: 내용 · 체크 인원 "2/4" · 내 체크박스 · x (조회 참여자는 체크박스·x 없음)
// - 개인: 체크박스 · 내용 · x (내 항목만 체크박스를 누를 수 있고 x가 보임)
// - 내용을 누르면 입력칸으로 바뀜 → Enter 저장, Esc 취소 (바꿀 수 있는 항목만)
// - 완료 항목은 줄긋기 없이 회색 글자 + '완료' 표시 (공동 SUP-02-01, 개인도 같게 SUP-02-04, 12/04·12/06 결정)
// - 공동: 체크 인원 "2/4"에 마우스를 올리거나 누르거나 키보드로 가면(Tab) 말풍선 "미체크: 지은, 민수" (모두 이름),
//   모두 체크했으면 "모두 체크했어요". Esc·다른 곳으로 가면 닫힘
import { useId, useState, type FocusEvent, type KeyboardEvent } from 'react'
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
    return (
      <li className={completed ? 'checklist-item checklist-item--shared is-done' : 'checklist-item checklist-item--shared'}>
        <div className="checklist-item__main">
          {text}
          {done}
        </div>
        <span className="checklist-item__count">
          <CheckCountTip countText={countText ?? ''} unchecked={unchecked} />
        </span>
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

// SUP-02-01 체크 인원 숫자 + 말풍선 "미체크: 이름들" / "모두 체크했어요" (12/06 결정)
// 보이는 때: 마우스를 올림 · 눌러서 고정(다시 누르면 닫힘) · 키보드로 이동(Tab). Esc·다른 곳으로 가면 닫힘
function CheckCountTip({ countText, unchecked }: { countText: string; unchecked: string[] }) {
  const tipId = useId()
  const [hovered, setHovered] = useState(false)
  const [pinned, setPinned] = useState(false)
  const [keyboard, setKeyboard] = useState(false)
  const open = hovered || pinned || keyboard
  const tip = unchecked.length === 0 ? '모두 체크했어요' : `미체크: ${unchecked.join(', ')}`

  const close = () => {
    setPinned(false)
    setKeyboard(false)
  }

  return (
    <span className="checklist-count" onMouseEnter={() => setHovered(true)} onMouseLeave={() => setHovered(false)}>
      <button
        type="button"
        className="checklist-count__button"
        aria-label={`체크 인원 ${countText}`}
        aria-describedby={tipId}
        aria-expanded={open}
        onClick={() => {
          setKeyboard(false)
          setPinned((v) => !v)
        }}
        onFocus={(e: FocusEvent<HTMLButtonElement>) => setKeyboard(e.currentTarget.matches(':focus-visible'))}
        onBlur={close}
        onKeyDown={(e: KeyboardEvent<HTMLButtonElement>) => {
          if (e.key === 'Escape') {
            e.preventDefault()
            setHovered(false)
            close()
          }
        }}
      >
        {countText}
      </button>
      <span id={tipId} role="tooltip" className="checklist-count__tip" hidden={!open}>
        {tip}
      </span>
    </span>
  )
}
