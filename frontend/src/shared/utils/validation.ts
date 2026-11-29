/*
 * 공통 입력 검사.
 * 글자 수는 코드 포인트 기준(이모지 1자)으로 센다. Oracle CHAR 길이·Java codePointCount와 맞춘다.
 * 비밀번호·닉네임·이메일 규칙은 A 기능에서 만든다.
 */

const CONTROL_CHAR = /\p{Cc}/u;
const CONTROL_CHAR_RUN = /\p{Cc}+/gu;

/** 글자 수(코드 포인트). countChars('a😀') = 2 */
export function countChars(value: string): number {
  return Array.from(value).length;
}

/** 앞에서 max 코드 포인트만 남긴다 (기준값 '붙여넣기는 앞부분만') */
export function sliceChars(value: string, max: number): string {
  return Array.from(value).slice(0, max).join('');
}

/** 앞뒤 공백을 지운 뒤 비었는지 */
export function isBlank(value: string): boolean {
  return value.trim().length === 0;
}

/** 줄바꿈·탭 같은 제어문자가 있는지 */
export function hasControlChars(value: string): boolean {
  return CONTROL_CHAR.test(value);
}

/** 연속된 제어문자 묶음을 공백 1칸으로 바꾼다 (기준값 '제어문자 붙여넣기 처리') */
export function replaceControlChars(value: string): string {
  return value.replace(CONTROL_CHAR_RUN, ' ');
}

/*
 * ===== 계정 입력 규칙 (A 파트, ACC-01-01) =====
 * 정규식은 backend SignupRequest와 같은 문자열 (플래그 없음). 서버도 같은 규칙으로 다시 검사한다.
 * 단, JS 문자 묶음([...]) 안의 쓸모없는 이스케이프 \- 와 \[ 만 뺐다(oxlint no-useless-escape, 뜻은 같음).
 * Java 쪽은 문자 묶음 안의 [ 를 반드시 이스케이프해야 해서 그대로 둔다.
 * 비밀번호 변경·재설정(ACC-04), 닉네임 변경(ACC-05-01)에서도 이 함수를 쓴다.
 */

/** 이메일 최대 길이 (A-P03). backend SignupRequest와 같은 값 */
export const EMAIL_MAX_LENGTH = 254;
/** 닉네임 최대 글자 수 (A-F02). backend SignupRequest와 같은 값 */
export const NICKNAME_MAX_CHARS = 12;
/** ASCII 이메일: 아이디@도메인(점으로 나뉜 2단 이상). backend SignupRequest와 같은 문자열 (A-P03) */
export const EMAIL_PATTERN =
  /^[A-Za-z0-9._%+-]+@[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)+$/;
/** 비밀번호 8~64자, ASCII 가시문자만, 영문·숫자·특수문자 모두. backend SignupRequest와 같은 문자열 (A-F01·A-P01) */
export const PASSWORD_PATTERN = /^(?=.*[A-Za-z])(?=.*[0-9])(?=.*[!-/:-@[-`{-~])[!-~]{8,64}$/;
/** 닉네임 2~12자, 한글 완성형·영문·숫자·밑줄. backend SignupRequest와 같은 문자열 (A-F02) */
export const NICKNAME_PATTERN = /^[가-힣A-Za-z0-9_]{2,12}$/;
/** 닉네임 예약어 (A-F02). 영문 대소문자 무시. backend SignupRequest와 같은 값 */
export const RESERVED_NICKNAMES: readonly string[] = ['관리자', '운영자', 'admin', 'administrator', '운영팀'];

// Java Character.isWhitespace와 같은 문자 (서버 String.strip 기준).
// JS trim()과 달리 줄 안 바뀌는 공백(U+00A0·U+2007·U+202F)·U+FEFF는 지우지 않고, U+001C~001F는 지운다
function isJavaWhitespace(code: number): boolean {
  return (
    (code >= 0x09 && code <= 0x0d) ||
    (code >= 0x1c && code <= 0x20) ||
    code === 0x1680 ||
    (code >= 0x2000 && code <= 0x2006) ||
    (code >= 0x2008 && code <= 0x200a) ||
    code === 0x2028 ||
    code === 0x2029 ||
    code === 0x205f ||
    code === 0x3000
  );
}

/**
 * 이메일 정규화 (A-P03): 앞뒤 공백 제거 + 소문자 (서버 SignupRequest.normalizeEmail과 같음).
 * 검사용이며, 서버에는 입력 그대로 보낸다
 */
export function normalizeEmail(value: string): string {
  let start = 0;
  let end = value.length;
  while (start < end && isJavaWhitespace(value.charCodeAt(start))) start += 1;
  while (end > start && isJavaWhitespace(value.charCodeAt(end - 1))) end -= 1;
  return value.slice(start, end).toLowerCase();
}

/** 이메일 형식 (A-P03): 정규화 뒤 1~254자 + 패턴 */
export function isValidEmail(value: string): boolean {
  const email = normalizeEmail(value);
  return email.length >= 1 && email.length <= EMAIL_MAX_LENGTH && EMAIL_PATTERN.test(email);
}

/** 비밀번호 규칙 (A-F01·A-P01). trim하지 않는다 */
export function isValidPassword(value: string): boolean {
  return PASSWORD_PATTERN.test(value);
}

/** 닉네임 형식 (A-F02). 예약어는 isReservedNickname으로 따로 본다 */
export function isValidNickname(value: string): boolean {
  return NICKNAME_PATTERN.test(value);
}

/** 닉네임 예약어인지 (A-F02): 영문 대소문자 무시, 정확히 일치 */
export function isReservedNickname(value: string): boolean {
  return RESERVED_NICKNAMES.includes(value.toLowerCase());
}
