// PUB-03-01 공개 여행 카드 한 개 (와이어프레임 D-01)
// 위: 대표 사진(없으면 기본 배경) / 제목(최대 2줄) / "도쿄 · 3일" / "여행자 · 좋아요 12 · 수정 10.28"
// variant: 'default' = 커뮤니티 목록(디자인2 D-01: 왼쪽 동그란 사진 + 오른쪽 글, 흰 알약 카드),
//          'plain' = 메인 "커뮤니티 인기 여행"(피그마 MAIN-02, 회색 카드·테두리 없음)
import { Link } from 'react-router'
import { toImageSrc } from '../../../shared/api/client'
import { formatRecordedAt } from '../../../shared/utils/date'
import type { PostListItem } from '../api/communityApi.ts'

export default function PostCard({ post, variant = 'default' }: { post: PostListItem; variant?: 'default' | 'plain' }) {
  const meta = [
    post.authorNickname, // 작성자 정보가 없으면 빼고 표시
    `좋아요 ${post.likeCount}`,
    // 제목·소개·사진을 고쳤으면 끝에 "수정 10.28" (기록 시각 규칙: 오늘이면 "수정 오후 02:05")
    post.updatedAt ? `수정 ${formatRecordedAt(post.updatedAt)}` : null,
  ]
    .filter(Boolean)
    .join(' · ')
  const sub = [post.cityName, post.days !== null ? `${post.days}일` : null].filter(Boolean).join(' · ')

  return (
    // 카드를 누르면 공개 상세(PUB-04-01). 내 게시물이면 상세에서 작성자 버튼으로 보임(PUB-04-03)
    <Link
      to={`/community/${post.postId}`}
      className={variant === 'plain' ? 'post-card post-card--plain' : 'post-card post-card--row'}
    >
      {post.imageUrl ? (
        <img className="post-card__image" src={toImageSrc(post.imageUrl) ?? undefined} alt="" />
      ) : (
        // 사진이 없으면 기본 배경. 목록 카드는 디자인2 D-01처럼 동그라미 안에 도시 이름
        <div className="post-card__image post-card__image--default" aria-hidden="true">
          {variant === 'default' && post.cityName}
        </div>
      )}
      <div className="post-card__body">
        <h3 className="post-card__title">{post.title}</h3>
        {/* "도쿄 · 3일" (도시·일수를 못 읽으면 그 값만 빼고 표시) */}
        {sub && <p className="post-card__sub">{sub}</p>}
        <p className="post-card__meta">{meta}</p>
      </div>
    </Link>
  )
}
