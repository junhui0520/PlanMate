// 사진 올리기 (공통, 12/04 팀 결정: jpg·png·webp, 1장 5MB). 약속: contracts/image.yaml
// 쓰는 곳: 게시글 대표 사진(D, PUB-01-01·02-05), 프로필 사진(A, ACC-05-01)
// 흐름: 사진을 고르면 checkImageFile로 먼저 막고 → uploadImage로 올려 주소를 받고 → 그 주소를 각 기능 저장 요청에 넣는다.
// <img src>에는 client.ts의 toImageSrc(주소)를 쓴다.
import { api } from './client'

export type ImageCategory = 'post' | 'profile'

export const IMAGE_MAX_BYTES = 5 * 1024 * 1024 // 서버 ImageStorage.MAX_BYTES와 같은 값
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

/** POST /api/images: 사진 1장을 올리고 주소("/api/images/{category}/...")를 받는다 (로그인 필요) */
export async function uploadImage(file: File, category: ImageCategory): Promise<string> {
  const form = new FormData()
  form.append('file', file)
  form.append('category', category)
  const res = await api.post<{ imageUrl: string }>('/api/images', form)
  return res.imageUrl
}
