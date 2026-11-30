/*
 * 내 여행 목록 가져오기 (TRP-02-01).
 * - 탭·검색어가 바뀌면 첫 10개부터 다시 받는다.
 * - loadMore: 지금까지 받은 마지막 카드의 tripId 다음부터 10개 (그사이 여행이 생겨도 같은 카드가 두 번 나오지 않음)
 * - 늦게 도착한 이전 조건의 응답은 버린다.
 */
import { useCallback, useEffect, useState } from 'react';
import { getMyTrips } from '../api/tripApi';
import type { TripListResponse, TripTab } from '../api/tripApi';

type ListState =
  | { status: 'error'; key: string }
  | { status: 'done'; key: string; items: TripListResponse[]; hasNext: boolean; page: number; total: number };

export interface TripListResult {
  loading: boolean; // 첫 10개 불러오는 중 (빈 카드 3개)
  failed: boolean; // 첫 10개 실패
  items: TripListResponse[];
  total: number; // 지금 탭·검색 조건에 맞는 전체 수
  hasNext: boolean;
  loadingMore: boolean; // 다음 10개 불러오는 중 (목록 아래 빈 카드 3개)
  loadMore: () => Promise<void>; // 실패하면 Promise가 실패로 끝난다
  retry: () => void; // 첫 10개 다시 불러오기
}

export function useTripList(tab: TripTab, q: string): TripListResult {
  const [state, setState] = useState<ListState | null>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const [loadingMore, setLoadingMore] = useState(false);

  // 조건(탭·검색어·다시 시도 횟수)이 같으면 같은 값. 받은 결과의 key와 다르면 아직 불러오는 중
  const key = `${tab}|${q}|${reloadKey}`;
  const loading = state === null || state.key !== key;

  useEffect(() => {
    let ignore = false; // 조건이 또 바뀌었거나 화면을 떠나면 이전 응답은 버림
    getMyTrips({ tab, ...(q ? { q } : {}), page: 0 })
      .then((res) => {
        if (!ignore) {
          setState({ status: 'done', key, items: res.content, hasNext: res.hasNext, page: 0, total: res.totalElements });
        }
      })
      .catch(() => {
        if (!ignore) setState({ status: 'error', key });
      });
    return () => {
      ignore = true;
    };
  }, [tab, q, key]);

  const loadMore = useCallback(async () => {
    if (loading || state?.status !== 'done' || !state.hasNext || loadingMore) return;
    const last = state.items[state.items.length - 1];
    const nextPage = state.page + 1;
    setLoadingMore(true);
    try {
      const res = await getMyTrips({ tab, ...(q ? { q } : {}), after: last.tripId, page: nextPage });
      setState((prev) =>
        prev?.status === 'done' && prev.key === key // 그사이 조건이 바뀌었으면 버림
          ? { ...prev, items: [...prev.items, ...res.content], hasNext: res.hasNext, page: nextPage }
          : prev,
      );
    } finally {
      setLoadingMore(false);
    }
  }, [loading, state, loadingMore, tab, q, key]);

  const retry = useCallback(() => setReloadKey((k) => k + 1), []);

  const done = !loading && state?.status === 'done' ? state : null;
  return {
    loading,
    failed: !loading && state?.status === 'error',
    items: done?.items ?? [],
    total: done?.total ?? 0,
    hasNext: done?.hasNext ?? false,
    loadingMore,
    loadMore,
    retry,
  };
}