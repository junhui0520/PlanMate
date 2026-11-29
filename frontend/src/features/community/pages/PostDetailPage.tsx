// PUB-04-01 공개 여행 상세 (/community/:postId, 와이어프레임 D-02)
// 위: 제목·작성자·도시·일수·좋아요·게시(수정) 시각·소개
// 가운데: N일차 탭 → 왼쪽 장소 목록(구간 한 줄, 누르면 상세 펼침) / 오른쪽 지도(PUB-04-02)
// 오른쪽 버튼(PUB-04-03: 좋아요·북마크·복제·신고·제목 수정·비공개 전환)과 아래 댓글(PUB-08)은 각 기능 PR에서 더한다.
// 일정 부분은 PublicSchedule (TODO(B 일정 화면 부품으로 교체)는 그 파일에)
import { useEffect, useState } from 'react'
import { useNavigate, useParams } from 'react-router'
import { ApiError } from '../../../shared/api/client'
import { Button } from '../../../shared/components/Button'
import { EmptyState } from '../../../shared/components/EmptyState'
import { Loading } from '../../../shared/components/Loading'
import { formatRecordedAt } from '../../../shared/utils/date'
import { getPublicPostDetail, POST_NOT_VISIBLE, type PostDetail } from '../api/communityApi.ts'
import PublicSchedule from '../components/PublicSchedule.tsx'
import './PostDetailPage.css'

type LoadState =
  | { status: 'loading' }
  | { status: 'hidden' } // 볼 수 없는 게시물
  | { status: 'error' }
  | { status: 'done'; post: PostDetail }

function PostBody({ post }: { post: PostDetail }) {
  // "여행자 · 도쿄 · 4일 · 좋아요 12 · 게시 10.20 · 수정 10.28" (고친 적 없으면 게시 시각만, 아직 못 받는 값은 뺌)
  const meta = [
    post.authorNickname,
    post.cityName,
    post.days !== null ? `${post.days}일` : null,
    `좋아요 ${post.likeCount}`,
    `게시 ${formatRecordedAt(post.publishedAt)}`,
    post.updatedAt ? `수정 ${formatRecordedAt(post.updatedAt)}` : null,
  ]
    .filter(Boolean)
    .join(' · ')

  return (
    <>
      <header className="post-detail__head">
        <div className="post-detail__heading">
          <h1 className="post-detail__title">{post.title}</h1>
          <p className="post-detail__meta">{meta}</p>
        </div>
      </header>
      {post.intro && <p className="post-detail__intro">{post.intro}</p>}

      <PublicSchedule schedule={post.schedule} />
    </>
  )
}

export default function PostDetailPage() {
  const { postId } = useParams()
  // 다른 게시물로 옮기면 처음부터 다시 불러옴(불러오는 중 → 1일차)
  return <PostDetailLoader key={postId} postIdParam={postId} />
}

function PostDetailLoader({ postIdParam }: { postIdParam: string | undefined }) {
  const navigate = useNavigate()
  const postId = Number(postIdParam)
  const validId = Number.isInteger(postId) && postId > 0
  const [state, setState] = useState<LoadState>({ status: 'loading' })
  const [reloadKey, setReloadKey] = useState(0)

  useEffect(() => {
    let ignore = false // 화면을 떠났거나 다시 불러오면 이전 응답은 버림
    if (!validId) return
    getPublicPostDetail(postId)
      .then((post) => {
        if (!ignore) setState({ status: 'done', post })
      })
      .catch((e: unknown) => {
        if (ignore) return
        setState(e instanceof ApiError && e.code === POST_NOT_VISIBLE ? { status: 'hidden' } : { status: 'error' })
      })
    return () => {
      ignore = true
    }
  }, [postId, validId, reloadKey])

  const retry = () => {
    setState({ status: 'loading' })
    setReloadKey((k) => k + 1)
  }

  // 비공개·관리자 숨김·원래 여행 휴지통·없는 게시물(주소가 이상한 경우 포함): 내용 없이 안내 화면
  if (!validId || state.status === 'hidden') {
    return (
      <main className="post-detail">
        <EmptyState
          message="볼 수 없는 게시물이에요."
          action={
            <Button variant="secondary" onClick={() => navigate('/community')}>
              커뮤니티 목록으로
            </Button>
          }
        />
      </main>
    )
  }

  return (
    <main className="post-detail">
      {/* 불러오는 중: 장소 목록 자리에 빈 카드 3개(스켈레톤), 지도 자리는 빈 영역 */}
      {state.status === 'loading' && (
        <div className="post-detail__body">
          <Loading count={3} />
          <div className="post-map" aria-label="지도" />
        </div>
      )}
      {state.status === 'error' && (
        <EmptyState
          message="게시물을 불러오지 못했어요. 다시 시도해 주세요."
          action={
            <Button variant="secondary" onClick={retry}>
              다시 시도
            </Button>
          }
        />
      )}
      {state.status === 'done' && <PostBody post={state.post} />}
    </main>
  )
}
