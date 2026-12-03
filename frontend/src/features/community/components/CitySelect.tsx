// PUB-03-02 [도시 ▼] 선택 (와이어프레임 D-01 검색 영역)
// 목록: 지금 공개 중인 게시물의 도시만, 가나다순(서버가 정렬). 맨 위는 "전체 도시".
// 목록을 연 상태에서 키 하나로 찾아가기(utils/cityJump): 한글 도시는 초성(ㄱ → 강릉 → 경주 → 광주 순서로 돌기),
// 영어 도시는 첫 글자. 한글 입력 상태(key = 'Process')면 event.code(두벌식 자리)로 읽는다.
// 브라우저 기본 <select>는 목록이 열리면 키 입력을 화면 코드가 받을 수 없어서 직접 만든 목록 상자를 쓴다.
import { useEffect, useId, useRef, useState, type KeyboardEvent } from 'react'
import type { CityOption } from '../api/communityApi.ts'
import { nextJumpIndex, readJumpKey } from '../utils/cityJump.ts'
import './CitySelect.css'

const ALL_CITIES = '전체 도시'

export default function CitySelect({
  value,
  options,
  onChange,
}: {
  value: number | null // 고른 도시 ID (null = 전체 도시)
  options: CityOption[] // 가나다순
  onChange: (cityId: number | null) => void
}) {
  const listId = useId()
  const [open, setOpen] = useState(false)
  const [active, setActive] = useState(0) // 목록에서 강조한 줄 (0 = 전체 도시)
  const rootRef = useRef<HTMLDivElement>(null)
  const listRef = useRef<HTMLUListElement>(null)
  const buttonRef = useRef<HTMLButtonElement>(null)

  // 주소에 있던 도시가 아직 목록에 없으면(불러오는 중·로그인 전) 선택이 풀리지 않게 자리만 둠
  const rows: { cityId: number | null; name: string }[] = [
    { cityId: null, name: ALL_CITIES },
    ...(value !== null && !options.some((c) => c.cityId === value) ? [{ cityId: value, name: '선택한 도시' }] : []),
    ...options.map((c) => ({ cityId: c.cityId, name: c.name })),
  ]
  const selectedIndex = Math.max(0, rows.findIndex((r) => r.cityId === value))
  const label = rows[selectedIndex]?.name ?? ALL_CITIES

  const openList = () => {
    setActive(selectedIndex)
    setOpen(true)
  }
  const close = (focusButton: boolean) => {
    setOpen(false)
    if (focusButton) buttonRef.current?.focus()
  }
  const choose = (index: number) => {
    onChange(rows[index].cityId)
    close(true)
  }

  // 열리면 목록에 초점(키 입력을 받게), 강조한 줄이 보이게 스크롤
  useEffect(() => {
    if (open) listRef.current?.focus()
  }, [open])
  useEffect(() => {
    if (!open) return
    listRef.current?.querySelector(`[data-index="${active}"]`)?.scrollIntoView({ block: 'nearest' })
  }, [open, active])

  // 바깥을 누르면 닫음
  useEffect(() => {
    if (!open) return
    const onDown = (e: MouseEvent) => {
      if (!rootRef.current?.contains(e.target as Node)) setOpen(false)
    }
    document.addEventListener('mousedown', onDown)
    return () => document.removeEventListener('mousedown', onDown)
  }, [open])

  const onListKeyDown = (e: KeyboardEvent<HTMLUListElement>) => {
    switch (e.key) {
      case 'ArrowDown':
        e.preventDefault()
        setActive((i) => Math.min(rows.length - 1, i + 1))
        return
      case 'ArrowUp':
        e.preventDefault()
        setActive((i) => Math.max(0, i - 1))
        return
      case 'Home':
        e.preventDefault()
        setActive(0)
        return
      case 'End':
        e.preventDefault()
        setActive(rows.length - 1)
        return
      case 'Enter':
      case ' ':
        e.preventDefault()
        choose(active)
        return
      case 'Escape':
        e.preventDefault()
        close(true)
        return
      case 'Tab':
        setOpen(false)
        return
    }
    // 키 하나로 찾아가기 ("전체 도시"·"선택한 도시" 줄은 찾지 않음)
    const key = readJumpKey(e)
    if (!key) return
    e.preventDefault()
    const names = rows.map((r) => (r.cityId === null || r.name === '선택한 도시' ? '' : r.name))
    const next = nextJumpIndex(names, key, active)
    if (next >= 0) setActive(next)
  }

  return (
    <div className="city-select" ref={rootRef}>
      <button
        ref={buttonRef}
        type="button"
        className="pm-field__input city-select__button"
        aria-label="도시"
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-controls={open ? listId : undefined}
        onClick={() => (open ? close(false) : openList())}
        onKeyDown={(e) => {
          if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
            e.preventDefault()
            openList()
          }
        }}
      >
        <span className="city-select__label">{label}</span>
        <span aria-hidden="true">▾</span>
      </button>
      {open && (
        <ul
          ref={listRef}
          id={listId}
          role="listbox"
          aria-label="도시"
          tabIndex={-1}
          className="city-select__list"
          aria-activedescendant={`${listId}-${active}`}
          onKeyDown={onListKeyDown}
        >
          {rows.map((r, i) => (
            <li
              key={`${r.cityId ?? 'all'}-${i}`}
              id={`${listId}-${i}`}
              data-index={i}
              role="option"
              aria-selected={i === selectedIndex}
              className={i === active ? 'city-select__option city-select__option--active' : 'city-select__option'}
              onMouseEnter={() => setActive(i)}
              onMouseDown={(e) => e.preventDefault()} // 누르는 동안 목록 초점 유지
              onClick={() => choose(i)}
            >
              {r.name}
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}
