// 사진 형식·크기 (공통, 12/04 팀 결정: jpg·png·webp, 1장 5MB)
// 쓰는 곳: 게시글 대표 사진(D, PUB-01-01·02-05), 프로필 사진(A, ACC-05-01)
// 사진은 각 기능 요청에 multipart로 함께 보낸다(DB 저장). 여기는 화면에서 먼저 막기만.
// <img src>에는 client.ts의 toImageSrc(주소)를 쓴다.

export const IMAGE_MAX_BYTES = 5 * 1024 * 1024 // 서버 ImageFileChecker.MAX_BYTES와 같은 값
export const IMAGE_ACCEPT = 'image/jpeg,image/png,image/webp' // <input type="file" accept>
export const IMAGE_TYPE_ERROR = 'jpg·png·webp 사진만 올릴 수 있어요.' // 서버 IMAGE_INVALID_TYPE과 같은 문구
export const IMAGE_SIZE_ERROR = '사진은 5MB까지 올릴 수 있어요.' // 서버 IMAGE_TOO_LARGE와 같은 문구

const ALLOWED_TYPES = new Set(['image/jpeg', 'image/png', 'image/webp'])
const ALLOWED_EXT = /\.(jpe?g|png|webp)$/i

/** 화면에서 먼저 막기: 맞으면 null, 아니면 안내 문구 (서버도 파일 내용으로 다시 검사한다) */
export function checkImageFile(file: File): string | null {
  // 브라우저가 형식을 모르면(type 빈 값) 이름으로 판단
  const typeOk = file.type ? ALLOWED_TYPES.has(file.type) : ALLOWED_EXT.test(file.name)
  if (!typeOk) return IMAGE_TYPE_ERROR
  if (file.size > IMAGE_MAX_BYTES) return IMAGE_SIZE_ERROR
  return null
}
