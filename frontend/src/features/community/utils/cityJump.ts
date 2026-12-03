// PUB-03-02 [도시 ▼] 목록을 연 상태에서 키 하나로 도시 찾아가기
// - 한글 도시: 초성으로 (ㄱ → 강릉, 한 번 더 → 경주 → 광주 순서로 돌기)
// - 영어 도시: 첫 글자로 (대소문자 구분 없음)
// - 한글 입력 상태면 브라우저가 key를 'Process'로 주므로 event.code(KeyR = ㄱ 같은 두벌식 자리)로 읽는다

// 한글 음절 초성 19개 (유니코드 순서)
const CHOSUNG = ['ㄱ', 'ㄲ', 'ㄴ', 'ㄷ', 'ㄸ', 'ㄹ', 'ㅁ', 'ㅂ', 'ㅃ', 'ㅅ', 'ㅆ', 'ㅇ', 'ㅈ', 'ㅉ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ']
const HANGUL_FIRST = 0xac00 // 가
const HANGUL_LAST = 0xd7a3 // 힣
const SYLLABLES_PER_CHOSUNG = 21 * 28

// 두벌식 자판 자리 → 자음 [보통, Shift(된소리)]
const CODE_TO_CHOSUNG: Record<string, [string, string?]> = {
  KeyR: ['ㄱ', 'ㄲ'],
  KeyS: ['ㄴ'],
  KeyE: ['ㄷ', 'ㄸ'],
  KeyF: ['ㄹ'],
  KeyA: ['ㅁ'],
  KeyQ: ['ㅂ', 'ㅃ'],
  KeyT: ['ㅅ', 'ㅆ'],
  KeyD: ['ㅇ'],
  KeyW: ['ㅈ', 'ㅉ'],
  KeyC: ['ㅊ'],
  KeyZ: ['ㅋ'],
  KeyX: ['ㅌ'],
  KeyV: ['ㅍ'],
  KeyG: ['ㅎ'],
}

/** 도시 이름의 찾아가기 글자: 한글이면 첫 글자 초성, 영어면 첫 글자(소문자), 그 밖이면 null */
export function jumpLetterOf(name: string): string | null {
  const first = name.trim().charAt(0)
  if (!first) return null
  const code = first.charCodeAt(0)
  if (code >= HANGUL_FIRST && code <= HANGUL_LAST) {
    return CHOSUNG[Math.floor((code - HANGUL_FIRST) / SYLLABLES_PER_CHOSUNG)]
  }
  if (CHOSUNG.includes(first)) return first // 자음만 있는 이름
  return /[a-z]/i.test(first) ? first.toLowerCase() : null
}

/** 누른 키에서 읽은 찾아가기 후보: 영어 글자와 두벌식 자리의 자음 (없으면 null) */
export interface JumpKey {
  letter: string | null // 영어 입력 상태에서 누른 글자 (소문자)
  chosung: string | null // 한글 자음 (직접 들어온 자음, 또는 두벌식 자리로 읽은 자음)
}

export function readJumpKey(e: { key: string; code: string; shiftKey: boolean; ctrlKey?: boolean; metaKey?: boolean; altKey?: boolean }): JumpKey | null {
  if (e.ctrlKey || e.metaKey || e.altKey) return null // 단축키는 건드리지 않음
  const fromCode = CODE_TO_CHOSUNG[e.code]
  const chosungByCode = fromCode ? ((e.shiftKey && fromCode[1]) || fromCode[0]) : null
  if (e.key === 'Process') {
    return chosungByCode ? { letter: null, chosung: chosungByCode } : null // 한글 입력 상태
  }
  if (e.key.length !== 1) return null // 화살표·Enter 등
  if (CHOSUNG.includes(e.key)) return { letter: null, chosung: e.key } // 자음이 그대로 들어온 경우
  if (/[a-z]/i.test(e.key)) return { letter: e.key.toLowerCase(), chosung: chosungByCode }
  return null
}

/**
 * 다음으로 갈 줄 번호. 지금 줄(current) 다음부터 찾아 끝에 닿으면 처음부터 다시 돈다(같은 키를 다시 누르면 다음 도시).
 * 영어 글자로 시작하는 도시가 있으면 그쪽, 없으면 같은 자리의 한글 자음으로 찾는다(영어 입력 상태에서 R → ㄱ).
 * 찾는 도시가 없으면 -1.
 */
export function nextJumpIndex(names: string[], key: JumpKey, current: number): number {
  const letters = names.map(jumpLetterOf)
  const pick = (target: string | null) => {
    if (!target) return -1
    for (let step = 1; step <= names.length; step++) {
      const i = (current + step + names.length) % names.length
      if (letters[i] === target) return i
    }
    return -1
  }
  const byLetter = pick(key.letter)
  return byLetter >= 0 ? byLetter : pick(key.chosung)
}
