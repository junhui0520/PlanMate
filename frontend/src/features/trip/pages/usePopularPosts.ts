// 메인 "커뮤니티 인기 여행" 3개 불러오기 (회원·비회원 같음). 좋아요순 첫 10개 중 위 3개 (PUB-03-03 인기순)
import { useEffect, useState } from 'react';
import { getPublicPosts } from '../../community/api/communityApi';
import type { PostListItem } from '../../community/api/communityApi';

const POPULAR_COUNT = 3;

export type PopularState = { status: 'loading' } | { status: 'error' } | { status: 'done'; posts: PostListItem[] };

export function usePopularPosts(): { state: PopularState; retry: () => void } {
  const [state, setState] = useState<PopularState>({ status: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    let ignore = false;
    getPublicPosts({ sort: 'LIKES', page: 0 })
      .then((res) => {
        if (!ignore) setState({ status: 'done', posts: res.content.slice(0, POPULAR_COUNT) });
      })
      .catch(() => {
        if (!ignore) setState({ status: 'error' });
      });
    return () => {
      ignore = true;
    };
  }, [reloadKey]);

  const retry = () => {
    setState({ status: 'loading' });
    setReloadKey((k) => k + 1);
  };
  return { state, retry };
}
