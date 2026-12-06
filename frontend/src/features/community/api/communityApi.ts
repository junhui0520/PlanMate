// 커뮤니티 서버 호출 (PUB-01 공유·게시, PUB-02 내 게시물, PUB-03 공개 목록·검색·정렬, PUB-04 공개 상세, PUB-05 좋아요, PUB-06 북마크, PUB-07 복제, PUB-08 댓글, PUB-09 신고). 약속: contracts/community.yaml
// 화면 파일은 이 파일의 함수만 부른다. 실패하면 ApiError(shared/api/client)가 나가고 message에 서버 안내 문구가 들어 있다.
// 목록·상세·댓글 목록은 비회원도 부른다(A SecurityConfig에서 허용).
// 공유·게시·내 게시물·좋아요·북마크·복제·댓글 쓰기·신고는 로그인 필요(401이면 client.ts가 로그인 화면으로 보냄).
import { api, ApiError, type PageResponse } from '../../../shared/api/client'
import type { PlaceCategory } from '../../place/api/placeApi.ts'
import type { RouteSegmentInfo } from '../../route/api/routeApi'

// 정렬: 최신순 / 좋아요순 (PUB-03-03)
export type PostSort = 'LATEST' | 'LIKES'

// ---- PUB-03-01 공개 목록 카드 한 개 (contracts PostListResponse) ----

export interface PostListItem {
  postId: number
  title: string // 공개용 제목 1~40자
  imageUrl: string | null // 대표 사진, null이면 기본 배경
  cityName: string | null // 원래 여행 도시 이름 (못 읽으면 null)
  days: number | null // 여행 일수 1~7 (못 읽으면 null)
  authorNickname: string | null // 작성자 닉네임(A). 정상 회원이 아니면 서버가 "탈퇴한 회원"으로 보냄
  likeCount: number
  publishedAt: string // 처음 게시 시각
  updatedAt: string | null // 제목·소개·사진을 고친 시각, 고친 적 없으면 null
}

// 목록 조건 (PUB-03-02·03). 없는 값은 보내지 않음
export interface PostListQuery {
  sort: PostSort
  q?: string // 제목 검색어 0~50자
  cityId?: number
  days?: number // 1~7
  after?: number // 지금까지 받은 마지막 카드의 postId (다음 10개)
  page?: number // 몇 번째 요청인지(0부터)
}

export const POST_PAGE_SIZE = 10 // PUB-03-01 한 번에 10개

/** PUB-03-01·02·03 공개 여행 목록: GET /api/community/posts */
export function getPublicPosts(query: PostListQuery): Promise<PageResponse<PostListItem>> {
  return api.get<PageResponse<PostListItem>>('/api/community/posts', {
    sort: query.sort,
    q: query.q,
    cityId: query.cityId,
    days: query.days,
    after: query.after,
    page: query.page,
  })
}

// ---- PUB-03-02 검색 조건 ----

export const SEARCH_KEYWORD_MAX = 50 // 제목 검색어 0~50자
export const SEARCH_DAYS_MAX = 7 // 일수 1~7일

export interface CityOption {
  cityId: number
  name: string
}

/**
 * PUB-03-02 [도시 ▼] 목록: GET /api/community/cities
 * 지금 공개 중인 게시물의 여행에 쓰인 도시만, 가나다순(서버가 정렬, 도시 이름은 B 여행 정보).
 * 비회원도 부를 수 있다(A가 SecurityConfig에서 허용, #137).
 */
export function getCityOptions(): Promise<CityOption[]> {
  return api.get<CityOption[]>('/api/community/cities')
}

// ---- PUB-04-01 공개 여행 상세 (contracts PostDetailResponse). 공개 허용 값만 들어 있다 ----

// 보는 사람 기준 표시 값 (PUB-04-03 버튼). 비회원이면 모두 false
export interface PostViewer {
  loggedIn: boolean
  mine: boolean // 내 게시물 → [좋아요]·[제목·소개 수정]·[비공개 전환]만
  liked: boolean // 채워진 [좋아요]
  bookmarked: boolean // 채워진 책갈피
  communityWritable: boolean // false(이용 제한 회원) → 버튼 모두 비활성
}

export interface PublicPlace {
  order: number // 그날 방문 순서 (지도 핀 번호)
  name: string | null // 구글 장소 이름을 다시 받지 못하면 null
  category: PlaceCategory | null // C 공통 장소 형식 카테고리 코드 (한글 이름은 PLACE_CATEGORY_LABEL)
  startTime: string | null // "HH:mm" 여행 도시 현지 시각
  endTime: string | null
  stayMinutes: number | null
  lodging: boolean
  lat: number | null // null이면 지도 핀만 뺌
  lng: number | null
  // 같은 날 다음 장소까지 구간 (C 공통 구간 형식, RTE-02-02). 요금 칸은 서버가 비워서 보냄. 그날 마지막 장소면 null
  segmentToNext: RouteSegmentInfo | null
  placeKey: string | null // 지도 핀 묶기용 "provider:placeId" (예: "GOOGLE:장소ID")
}

export interface PublicDay {
  dayNo: number // N일차 (실제 날짜 없음)
  places: PublicPlace[]
}

export interface PostDetail {
  postId: number
  title: string
  intro: string | null // 0~100자, 줄바꿈 포함 가능
  imageUrl: string | null
  cityName: string | null // 원래 여행 도시 이름 (못 읽으면 null)
  mapProvider: 'KAKAO' | 'GOOGLE' | null
  days: number | null
  authorNickname: string | null // 작성자 닉네임(A). 정상 회원이 아니면 "탈퇴한 회원"
  likeCount: number
  publishedAt: string
  updatedAt: string | null
  viewer: PostViewer
  schedule: PublicDay[] // 원래 여행의 현재 일정 중 공개 값만 (B 시간표, 구간은 요금 없이)
}

// 볼 수 없는 게시물 (비공개·관리자 숨김·원래 여행 휴지통·없는 게시물) 서버 에러 코드
export const POST_NOT_VISIBLE = 'PUBLIC_POST_NOT_VISIBLE'

/**
 * PUB-04-01 공개 여행 상세: GET /api/community/posts/{postId}
 * 볼 수 없으면 ApiError(code = PUBLIC_POST_NOT_VISIBLE, 404)
 */
export function getPublicPostDetail(postId: number): Promise<PostDetail> {
  return api.get<PostDetail>(`/api/community/posts/${postId}`)
}

// ---- PUB-01 공유하기·미리보기·게시 (여행 소유자) ----

// 이 여행의 게시 상태: NONE 처음 / PUBLIC 공개 중(공유하기 비활성) / PRIVATE 비공개로 바꿈 / ADMIN_HIDDEN 관리자 비공개
export type ShareState = 'NONE' | 'PUBLIC' | 'PRIVATE' | 'ADMIN_HIDDEN'
export interface ShareStatus {
  status: ShareState
  postId: number | null
  title: string | null // PRIVATE이면 예전 공개용 제목 (입력 칸에 넣음)
  intro: string | null
  imageUrl: string | null // PRIVATE이면 예전 대표 사진 주소 (사진 칸에 넣음)
}

/** PUB-01-01 공유하기 상태: GET /api/trips/{tripId}/post */
export function getShareStatus(tripId: number): Promise<ShareStatus> {
  return api.get<ShareStatus>(`/api/trips/${tripId}/post`)
}

// 공개 미리보기 (공개 허용 값만, 제목·소개는 화면이 들고 있음)
export interface PostPreview {
  cityName: string | null // 원래 여행 도시 이름
  mapProvider: 'KAKAO' | 'GOOGLE' | null
  days: number
  authorNickname: string | null // 작성자 닉네임(A). 정상 회원이 아니면 "탈퇴한 회원"
  schedule: PublicDay[] // 원래 여행의 현재 일정 중 공개 값만 (방문이 없으면 POST_SCHEDULE_EMPTY로 거절)
}

/** PUB-01-02 공개 미리보기: GET /api/trips/{tripId}/post-preview */
export function getPostPreview(tripId: number): Promise<PostPreview> {
  return api.get<PostPreview>(`/api/trips/${tripId}/post-preview`)
}

export interface PostInfoRequest {
  title: string // 1~40자
  intro: string | null // 0~100자
  imageAction: 'KEEP' | 'REPLACE' | 'REMOVE' // 사진 그대로·바꾸기·빼기 (12/06)
  image: File | null // REPLACE일 때 새 사진 파일 (jpg·png·webp, 5MB)
}

export interface PublishRequest extends PostInfoRequest {
  requestKey: string // 같은 요청 두 번 처리 방지 (게시 동작 1번마다 새로, 다시 시도할 때는 같은 값)
}

// 게시·수정은 글과 사진을 한 번에 multipart/form-data로 보낸다 (12/06 조장 결정, 사진은 서버 DB에 저장)
function toPostForm(req: PostInfoRequest & { requestKey?: string }): FormData {
  const form = new FormData()
  if (req.requestKey) form.append('requestKey', req.requestKey)
  form.append('title', req.title)
  if (req.intro !== null) form.append('intro', req.intro)
  form.append('imageAction', req.imageAction)
  if (req.image) form.append('image', req.image)
  return form
}

/** PUB-01-03 게시: POST /api/trips/{tripId}/post (multipart) */
export function publishPost(tripId: number, req: PublishRequest): Promise<{ postId: number }> {
  return api.post<{ postId: number }>(`/api/trips/${tripId}/post`, toPostForm(req))
}

// ---- PUB-02 내 게시물 (여행 소유자) ----

/** PUB-02-05 공개용 제목·소개·사진 수정: PUT /api/community/posts/{postId}/info (multipart, 고친 뒤의 상세) */
export function updatePostInfo(postId: number, req: PostInfoRequest): Promise<PostDetail> {
  return api.put<PostDetail>(`/api/community/posts/${postId}/info`, toPostForm(req))
}

/** PUB-02-02 비공개 전환: PATCH /api/community/posts/{postId}/private */
export async function makePostPrivate(postId: number): Promise<void> {
  await api.patch<null>(`/api/community/posts/${postId}/private`)
}

/** PUB-02-06 내 게시글 삭제: DELETE /api/community/posts/{postId}. 작성자 본인만, 되돌릴 수 없음 */
export async function deletePost(postId: number): Promise<void> {
  await api.delete<null>(`/api/community/posts/${postId}`)
}

// PUB-02-04 내 게시글 카드 한 개. 상태: PUBLIC "공개" / PRIVATE "비공개" / ADMIN_HIDDEN "관리자 비공개"
export interface MyPostItem {
  postId: number
  tripId: number // [공개 전환] → 그 여행의 공유하기 흐름
  title: string
  status: Exclude<ShareState, 'NONE'>
  publishedAt: string
  updatedAt: string | null
  likeCount: number
  commentCount: number
  communityWritable: boolean // false(이용 제한 회원) → 버튼 비활성
}

export const MY_POST_PAGE_SIZE = 10 // PUB-02-04 10개씩

/** PUB-02-04 내 게시글: GET /api/community/my-posts (게시·수정 시각 최신순) */
export function getMyPosts(after?: number, page = 0): Promise<PageResponse<MyPostItem>> {
  return api.get<PageResponse<MyPostItem>>('/api/community/my-posts', { after, page })
}

// ---- PUB-05 좋아요·취소 (로그인 필요) ----

export interface LikeResult {
  liked: boolean
  likeCount: number
}

/** PUB-05-01 좋아요: PUT /api/community/posts/{postId}/like (이미 눌렀으면 그대로 성공) */
export function likePost(postId: number): Promise<LikeResult> {
  return api.put<LikeResult>(`/api/community/posts/${postId}/like`)
}

/** PUB-05-02 좋아요 취소: DELETE /api/community/posts/{postId}/like (없으면 그대로 성공) */
export function unlikePost(postId: number): Promise<LikeResult> {
  return api.delete<LikeResult>(`/api/community/posts/${postId}/like`)
}

// ---- PUB-06 북마크 (로그인 필요) ----

export interface BookmarkResult {
  bookmarked: boolean
}

/** PUB-06-01 북마크 저장: PUT /api/community/posts/{postId}/bookmark (회원당 200개) */
export function bookmarkPost(postId: number): Promise<BookmarkResult> {
  return api.put<BookmarkResult>(`/api/community/posts/${postId}/bookmark`)
}

/** PUB-06-01 북마크 해제: DELETE /api/community/posts/{postId}/bookmark */
export function unbookmarkPost(postId: number): Promise<BookmarkResult> {
  return api.delete<BookmarkResult>(`/api/community/posts/${postId}/bookmark`)
}

// PUB-06-02 내 북마크 카드 한 개. 볼 수 없게 된 게시물은 visible = false, post = null
export interface MyBookmarkItem {
  bookmarkId: number // 이어 받기 기준
  postId: number // 해제할 때 씀
  visible: boolean
  post: PostListItem | null
  bookmarkedAt: string
}

export const BOOKMARK_PAGE_SIZE = 20 // PUB-06-02 20개씩

/** PUB-06-02 내 북마크 목록: GET /api/community/bookmarks (담은 시각 최신순) */
export function getMyBookmarks(after?: number, page = 0): Promise<PageResponse<MyBookmarkItem>> {
  return api.get<PageResponse<MyBookmarkItem>>('/api/community/bookmarks', { after, page })
}

// ---- PUB-08 공개 댓글 ----

// 댓글 한 개: 닉네임 · 내용 · 작성 시각, 고쳤으면 "수정됨". 내용은 글자로만 표시(HTML 실행 안 함)
export interface CommentItem {
  commentId: number
  content: string
  authorNickname: string | null // 작성자 닉네임(A). 정상 회원이 아니면 "탈퇴한 회원"
  createdAt: string
  edited: boolean
  mine: boolean // 내 댓글이면 [···] [수정] [삭제]
}

export const COMMENT_PAGE_SIZE = 20 // PUB-08-02 20개씩
export const COMMENT_MAX = 500 // PUB-08-01 1~500자

/** PUB-08-02 댓글 목록: GET /api/community/posts/{postId}/comments (오래된 순) */
export function getComments(postId: number, after?: number, page = 0): Promise<PageResponse<CommentItem>> {
  return api.get<PageResponse<CommentItem>>(`/api/community/posts/${postId}/comments`, { after, page })
}

/** PUB-08-01 댓글 작성: POST /api/community/posts/{postId}/comments (같은 회원 10초에 1개, 넘으면 429 + Retry-After) */
export function writeComment(postId: number, content: string): Promise<CommentItem> {
  return api.post<CommentItem>(`/api/community/posts/${postId}/comments`, { content })
}

/** PUB-08-03 본인 댓글 수정: PUT /api/community/comments/{commentId} */
export function editComment(commentId: number, content: string): Promise<CommentItem> {
  return api.put<CommentItem>(`/api/community/comments/${commentId}`, { content })
}

/** PUB-08-04 본인 댓글 삭제: DELETE /api/community/comments/{commentId} */
export async function deleteComment(commentId: number): Promise<void> {
  await api.delete<null>(`/api/community/comments/${commentId}`)
}

// ---- PUB-07 내 여행으로 복제 (로그인 필요) ----

// 복제 창 위쪽 "내 여행 n/3" (이미 3개면 TRIP_LIMIT_EXCEEDED로 거절됨)
export interface CloneCheck {
  activeTripCount: number
  maxTripCount: number
}

export interface CloneRequest {
  requestKey: string // 같은 요청 두 번 처리 방지 (두 번 눌러도 여행 1개)
  startDate: string // "2026-12-01" (종료일·도시·제목은 서버가 공개본 기준으로 정함)
  peopleCount: number // 1~20
}

export const CLONE_PEOPLE_MIN = 1
export const CLONE_PEOPLE_MAX = 20

/** PUB-07-01 복제 창 열기: GET /api/community/posts/{postId}/clone-check */
export function checkClonable(postId: number): Promise<CloneCheck> {
  return api.get<CloneCheck>(`/api/community/posts/${postId}/clone-check`)
}

/**
 * PUB-07-02 복제 실행: POST /api/community/posts/{postId}/clone → 새 여행 ID
 * 새 여행 + 공동 후보 + 일정을 한 번에 만든다. 중간에 실패하면 아무것도 남지 않고 CLONE_FAILED(503)
 * "여행을 복제하지 못했어요. 다시 시도해 주세요."(같은 요청 식별값으로 다시 보낼 수 있음)
 */
export function cloneToMyTrip(postId: number, req: CloneRequest): Promise<{ tripId: number }> {
  return api.post<{ tripId: number }>(`/api/community/posts/${postId}/clone`, req)
}

// ---- PUB-09-01 신고 접수 (로그인 필요) ----

// 사유: 스팸·광고 / 욕설·괴롭힘 / 개인정보 노출 / 부적절한 닉네임 / 기타(직접 입력)
export type ReportReason = 'SPAM' | 'ABUSE' | 'PRIVACY' | 'NICKNAME' | 'ETC'

export interface ReportRequest {
  reason: ReportReason
  detail: string | null // 기타일 때만 1~300자
}

export const REPORT_DETAIL_MAX = 300

/** PUB-09-01 게시물 신고: POST /api/community/posts/{postId}/reports */
export function reportPost(postId: number, req: ReportRequest): Promise<{ reportId: number }> {
  return api.post<{ reportId: number }>(`/api/community/posts/${postId}/reports`, req)
}

/** PUB-09-01 댓글 신고: POST /api/community/comments/{commentId}/reports */
export function reportComment(commentId: number, req: ReportRequest): Promise<{ reportId: number }> {
  return api.post<{ reportId: number }>(`/api/community/comments/${commentId}/reports`, req)
}

/**
 * 실패 안내 문구: 서버가 보낸 규칙 위반 문구(이용 제한·소유자 아님 등)가 있으면 그 문구, 없으면 기능의 실패 문구.
 * PUB-01-01·02·03 겹침·자정 넘김으로 공유 불가(POST_SCHEDULE_WARNING, 12/07)는 일차를 넣은 문장이
 * fieldErrors[0].message에 온다("2·4일차 일정에 겹치거나 자정을 넘는 방문이 있어 공유할 수 없어요. …").
 */
export function failMessage(e: unknown, fallback: string): string {
  if (!(e instanceof ApiError) || e.code === null) return fallback
  if (e.code === 'POST_SCHEDULE_WARNING' && e.fieldErrors[0]?.message) return e.fieldErrors[0].message
  return e.message || fallback
}
