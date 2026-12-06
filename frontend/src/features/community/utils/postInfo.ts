// PUB-01-01·PUB-02-05 공개 정보(공개용 제목·소개·대표 사진) 규칙. 공유하기 창·제목·소개 수정 창이 함께 쓴다.
import { isBlank } from '../../../shared/utils/validation'

export const POST_TITLE_MAX = 40
export const POST_INTRO_MAX = 100
export const INTRO_MIN_ROWS = 4
export const INTRO_MAX_ROWS = 10

// 대표 사진 (12/06 조장 결정): 고를 때는 올리지 않고 파일만 들고 있다가 [게시]·[저장] 때 글과 함께 보낸다(서버 DB 저장).
// - imageUrl: 지금 서버에 있는 사진 주소("/api/community/posts/{id}/image?v=...") 또는 새로 고른 사진의 화면 미리보기 주소(blob:)
// - imageFile: 새로 고른 사진 파일 (없으면 null)
export interface PostInfo {
  title: string
  intro: string
  imageUrl: string | null
  imageFile: File | null
}

export type PostImageAction = 'KEEP' | 'REPLACE' | 'REMOVE'

/** 서버로 보낼 값: 앞뒤 공백 제거, 소개가 비면 null. 사진은 새 파일이면 바꾸기, 기존 주소가 남아 있으면 그대로, 없으면 빼기 */
export function toPostInfoRequest(info: PostInfo): {
  title: string
  intro: string | null
  imageAction: PostImageAction
  image: File | null
} {
  const intro = info.intro.trim()
  const imageAction: PostImageAction = info.imageFile ? 'REPLACE' : info.imageUrl ? 'KEEP' : 'REMOVE'
  return { title: info.title.trim(), intro: intro === '' ? null : intro, imageAction, image: info.imageFile }
}

/** 처음 값과 달라졌는지 ([저장] 활성·버릴지 확인) */
export function isPostInfoChanged(a: PostInfo, b: PostInfo): boolean {
  return (
    a.title.trim() !== b.title.trim() ||
    a.intro.trim() !== b.intro.trim() ||
    a.imageUrl !== b.imageUrl ||
    a.imageFile !== b.imageFile
  )
}

/** [다음]·[저장] 가능: 공개용 제목이 있을 때만 */
export function hasPostTitle(info: PostInfo): boolean {
  return !isBlank(info.title)
}
