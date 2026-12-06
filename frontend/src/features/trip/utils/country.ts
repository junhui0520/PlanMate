/** 나라 코드 -> 한국어 나라 이름 (예: JP -> 일본). 브라우저 기본 기능, 모르면 코드 그대로 */
export function countryName(code: string): string {
  try {
    return new Intl.DisplayNames(['ko'], { type: 'region' }).of(code) ?? code;
  } catch {
    return code;
  }
}
