// 경비 전용 금액 도우미 (BUD-01-02, BUD-03, BUD-04-02).
// 금액 한 개 표시(formatMoney)는 공통 shared/utils/money.ts를 쓰고, 여기에는 경비에서만 쓰는 것만 둔다.
import { formatMoney } from '../../../shared/utils/money'
import type { BudgetItem, BudgetTotal, CurrencyAmount } from '../api/budgetApi.ts'

// BUD-04-02 통화 표준 자릿수 (엔·원 0자리, 달러·유로 2자리)
export function currencyDigits(currency: string): number {
  try {
    return (
      new Intl.NumberFormat('ko-KR', { style: 'currency', currency }).resolvedOptions()
        .maximumFractionDigits ?? 2
    )
  } catch {
    return 2
  }
}

export function roundToCurrency(amount: number, currency: string): number {
  const factor = 10 ** currencyDigits(currency)
  return Math.round(amount * factor) / factor
}

// BUD-03 통화별 합계 문구 (서버가 준 순서 그대로). 예: ¥13,400 + 82,000원
export function formatCurrencyAmounts(amounts: CurrencyAmount[]): string {
  return amounts.map((a) => formatMoney(a.amount, a.currency)).join(' + ')
}

// BUD-04-02 원화 합산. 예: 약 203,940원
export function formatKrwTotal(krw: number): string {
  return `약 ${formatMoney(krw, 'KRW')}`
}

// ---- BUD-04-02·03-04 원화 합산에 들어간 통화 / 빠진 통화 (12/04: 환율 없는 통화가 원화 합계에 없다는 것을 보이게) ----

/**
 * 원화 합산을 통화별 합계로 나눔: 환율이 있어 원화로 계산한 것 / 환율이 없어 빠진 것(제외 사유 '환율 없음').
 * 서버는 통화마다 환율이 있으면 모두 넣고 없으면 모두 빼므로, '환율 없음' 항목의 통화를 경비 목록에서 찾아 나눈다.
 */
export function splitByRate(total: BudgetTotal, items: BudgetItem[]): { rated: CurrencyAmount[]; noRate: CurrencyAmount[] } {
  const currencyOf = new Map(items.map((i) => [i.itemId, i.currency]))
  const noRateCurrencies = new Set(
    total.excluded.filter((e) => e.reason === 'NO_RATE').map((e) => currencyOf.get(e.itemId)),
  )
  return {
    rated: total.byCurrency.filter((a) => !noRateCurrencies.has(a.currency)),
    noRate: total.byCurrency.filter((a) => noRateCurrencies.has(a.currency)),
  }
}

// 안내 줄에 쓰는 짧은 통화 이름 (은행 환율이 없는 통화 위주). 없으면 브라우저 한국어 이름(예: "몽골 투그릭"), 그것도 없으면 코드
const SHORT_CURRENCY_NAME: Record<string, string> = {
  VND: '동',
  PHP: '페소',
  TWD: '대만 달러',
  KHR: '리엘',
  LAK: '키프',
  MMK: '짯',
  NPR: '네팔 루피',
  LKR: '스리랑카 루피',
  MOP: '파타카',
  TRY: '리라',
  MXN: '멕시코 페소',
  CZK: '코루나',
  HUF: '포린트',
  PLN: '즐로티',
}

export function currencyShortName(currency: string): string {
  const short = SHORT_CURRENCY_NAME[currency] ?? UNIT_NAME[currency]
  if (short) return short
  try {
    return new Intl.DisplayNames(['ko'], { type: 'currency' }).of(currency) ?? currency
  } catch {
    return currency
  }
}

// 글자 끝 받침에 맞는 조사 "은/는" (숫자는 읽는 소리 기준: 2·4·5·9로 끝나면 "는")
export function topicParticle(text: string): string {
  const last = text.trim().slice(-1)
  if (/[0-9]/.test(last)) return '2459'.includes(last) ? '는' : '은'
  const code = last.charCodeAt(0) - 0xac00
  if (code >= 0 && code <= 11171) return code % 28 === 0 ? '는' : '은'
  return '은(는)'
}

// ---- 금액 입력 칸 (BUD-01-02) ----

const UNIT_NAME: Record<string, string> = { KRW: '원', JPY: '엔', USD: '달러', EUR: '유로', CNY: '위안' }

// 통화 단위 이름 (없는 통화는 코드). 예: JPY → 엔
export function currencyUnitName(currency: string): string {
  return UNIT_NAME[currency] ?? currency
}

// BUD-01-02 금액 최대 1억 (원화 기준)
export const MAX_AMOUNT_KRW = 100_000_000
// 1억을 넘을 때 금액 칸 아래 빨간 글씨 (서버 BUDGET_AMOUNT_TOO_LARGE와 같은 문구, 12/04)
export const AMOUNT_LIMIT_MESSAGE = '경비는 원화 기준 1억 원까지 입력할 수 있어요.'

/**
 * 금액 칸 글자를 통화 자릿수에 맞게 정리하고 천 단위 쉼표를 붙인다.
 * 숫자·소수점 말고는 지우고, 통화 자릿수를 넘는 소수는 자른다. 예: "30000" → "30,000"
 */
export function formatAmountInput(text: string, currency: string): string {
  const digits = currencyDigits(currency)
  const cleaned = text.replace(/[^0-9.]/g, '')
  const [intRaw, ...rest] = cleaned.split('.')
  const intPart = intRaw.replace(/^0+(?=\d)/, '') // 앞자리 0 정리 ("007" → "7")
  const withComma = intPart === '' ? '' : Number(intPart).toLocaleString('ko-KR')
  if (digits === 0 || rest.length === 0) return withComma
  const decimals = rest.join('').slice(0, digits)
  return `${withComma === '' ? '0' : withComma}.${decimals}`
}

// "30,000.5" → 30000.5, 빈칸이면 null
export function parseAmountInput(text: string): number | null {
  const cleaned = text.replace(/,/g, '')
  if (cleaned === '' || cleaned === '.') return null
  return Number(cleaned)
}
