// PLC-04-02 내 보관함 (/mypage/saved-places, 와이어프레임 E-01). 로그인 회원 본인
// 담은 시각 최신순 10개 → 아래 끝에서 다음 10개(무한 스크롤). 카드의 채운 하트로 삭제(확인 창 → "보관함에서 삭제 완료").
// 필터: [전체][국내][해외] + [전체 카테고리 ▼] + "보관한 장소 이름으로 검색"(입력을 멈추고 0.3초 뒤).
// 구글(해외) 장소는 장소 ID만 저장해서(V05) 이름·카테고리로 찾을 수 없다(12/04 결정):
//   [해외]를 고르면 검색칸·카테고리를 끄고 "해외 장소는 이름 검색이 안 돼요."
//   [전체]에서 검색어·카테고리를 쓰면 결과 위에 "검색은 국내 장소만 돼요."
// 비회원이 이 주소로 오면 API가 401 LOGIN_REQUIRED를 보내고, client.ts가 로그인 화면으로 보낸다.
import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Button } from '../../../shared/components/Button'
import { EmptyState } from '../../../shared/components/EmptyState'
import { Input } from '../../../shared/components/Input'
import { Loading } from '../../../shared/components/Loading'
import { useDebounce } from '../../../shared/hooks/useDebounce'
import { useToast } from '../../../shared/hooks/useToast'
import { PLACE_CATEGORY_LABEL, placeKey, type PlaceCategory } from '../../place/api/placeApi'
import {
  getSavedPlaces,
  SAVED_PLACE_KEYWORD_MAX,
  type SavedPlaceItem as Item,
  type SavedPlaceRegion,
} from '../api/savedPlaceApi'
import SavedPlaceItem from '../components/SavedPlaceItem'
import './SavedPlacePage.css'

// key: 어느 조건으로 받은 목록인지. 지금 조건과 다르면 '불러오는 중'으로 본다
type ListState =
  | { status: 'loading'; key: string }
  | { status: 'error'; key: string }
  | { status: 'done'; key: string; items: Item[]; hasNext: boolean; page: number }

const LOAD_FAILED = '보관함을 불러오지 못했어요.' // PLC-04-02 실패
const EMPTY = '아직 담은 장소가 없어요. 장소 검색에서 하트를 눌러 보세요.' // PLC-04-02 빈 상태
const NO_MATCH = '조건에 맞는 장소가 없어요.' // 검색 결과 없음 (정의서에 문구 없음, 커뮤니티 검색과 같은 모양)

const REGIONS: { value: SavedPlaceRegion; label: string }[] = [
  { value: 'ALL', label: '전체' },
  { value: 'DOMESTIC', label: '국내' },
  { value: 'ABROAD', label: '해외' },
]
const CATEGORIES = Object.keys(PLACE_CATEGORY_LABEL) as PlaceCategory[]

export default function SavedPlacePage() {
  const toast = useToast()
  const [region, setRegion] = useState<SavedPlaceRegion>('ALL')
  const [category, setCategory] = useState<PlaceCategory | null>(null)
  const [keyword, setKeyword] = useState('')
  const q = useDebounce(keyword.trim())
  const [loaded, setLoaded] = useState<ListState>({ status: 'loading', key: '' })
  const [reloadKey, setReloadKey] = useState(0)
  const [loadingMore, setLoadingMore] = useState(false)
  const [moreFailed, setMoreFailed] = useState(false)
  const sentinelRef = useRef<HTMLDivElement>(null)
  const requestRef = useRef(0) // 조건을 빨리 바꿀 때 늦게 온 옛 응답 버리기

  const abroad = region === 'ABROAD'
  const categoryParam = abroad ? null : category
  const qParam = abroad ? '' : q
  const filtered = categoryParam !== null || qParam !== ''
  const listKey = [region, categoryParam ?? '', qParam, reloadKey].join('|')
  const state: ListState = useMemo(
    () => (loaded.key === listKey ? loaded : { status: 'loading', key: listKey }),
    [loaded, listKey],
  )

  // 첫 10개 (조건이 바뀌면 처음부터)
  useEffect(() => {
    const id = ++requestRef.current
    getSavedPlaces({ region, category: categoryParam, q: qParam }, undefined, 0)
      .then((res) => {
        if (id !== requestRef.current) return
        setMoreFailed(false)
        setLoaded({ status: 'done', key: listKey, items: res.content, hasNext: res.hasNext, page: 0 })
      })
      .catch(() => {
        if (id === requestRef.current) setLoaded({ status: 'error', key: listKey })
      })
  }, [region, categoryParam, qParam, listKey])

  // 다음 10개: 지금 목록의 마지막 카드 기준
  const loadMore = useCallback(() => {
    if (state.status !== 'done' || !state.hasNext || loadingMore || state.items.length === 0) return
    const id = requestRef.current
    const last = state.items[state.items.length - 1]
    const nextPage = state.page + 1
    setLoadingMore(true)
    setMoreFailed(false)
    getSavedPlaces({ region, category: categoryParam, q: qParam }, last.savedId, nextPage)
      .then((res) => {
        if (id !== requestRef.current) return
        setLoaded((prev) =>
          prev.status === 'done'
            ? { ...prev, items: [...prev.items, ...res.content], hasNext: res.hasNext, page: nextPage }
            : prev,
        )
      })
      .catch(() => {
        if (id !== requestRef.current) return
        setMoreFailed(true)
        toast.show({ message: LOAD_FAILED, type: 'error', action: { label: '다시 시도', onClick: () => setMoreFailed(false) } })
      })
      .finally(() => setLoadingMore(false))
  }, [state, loadingMore, toast, region, categoryParam, qParam])

  useEffect(() => {
    const target = sentinelRef.current
    if (!target || moreFailed) return
    const observer = new IntersectionObserver((entries) => {
      if (entries[0].isIntersecting) loadMore()
    })
    observer.observe(target)
    return () => observer.disconnect()
  }, [loadMore, moreFailed])

  // [다시 시도]로 받은 줄만 바꾼다
  const replaceCard = useCallback((next: Item) => {
    setLoaded((prev) =>
      prev.status === 'done' ? { ...prev, items: prev.items.map((i) => (i.savedId === next.savedId ? next : i)) } : prev,
    )
  }, [])

  // 하트로 삭제가 끝나면 카드를 뺀다
  const removeCard = useCallback((key: string) => {
    setLoaded((prev) =>
      prev.status === 'done' ? { ...prev, items: prev.items.filter((i) => placeKey(i.place) !== key) } : prev,
    )
  }, [])

  const chooseRegion = (next: SavedPlaceRegion) => {
    if (next === region) return
    if (next === 'ABROAD') {
      // 해외는 이름·카테고리로 찾을 수 없어서 비운다
      setKeyword('')
      setCategory(null)
    }
    setRegion(next)
  }

  return (
    <main className="saved-page">
      <h1 className="saved-page__title">내 보관함</h1>

      <div className="saved-filters">
        <div className="saved-regions" role="group" aria-label="지역">
          {REGIONS.map((r) => (
            <button
              key={r.value}
              type="button"
              className={region === r.value ? 'saved-regions__tab is-active' : 'saved-regions__tab'}
              aria-pressed={region === r.value}
              onClick={() => chooseRegion(r.value)}
            >
              {r.label}
            </button>
          ))}
        </div>
        <select
          className="pm-field__input saved-filters__category"
          aria-label="카테고리"
          value={category ?? ''}
          disabled={abroad}
          onChange={(e) => setCategory(e.target.value ? (e.target.value as PlaceCategory) : null)}
        >
          <option value="">전체 카테고리</option>
          {CATEGORIES.map((c) => (
            <option key={c} value={c}>
              {PLACE_CATEGORY_LABEL[c]}
            </option>
          ))}
        </select>
        <div className="saved-filters__search">
          <Input
            value={keyword}
            onValueChange={setKeyword}
            maxChars={SAVED_PLACE_KEYWORD_MAX}
            placeholder="보관한 장소 이름으로 검색"
            aria-label="보관한 장소 이름으로 검색"
            disabled={abroad}
          />
          {/* 돋보기는 모양만 (입력을 멈추면 0.3초 뒤 바로 찾는다) */}
          <span className="saved-filters__icon" aria-hidden="true">
            <SearchIcon />
          </span>
        </div>
      </div>

      {/* 구글 장소는 이름이 저장되지 않아 검색이 국내(카카오) 장소에만 걸린다 */}
      {abroad && <p className="saved-page__hint">해외 장소는 이름 검색이 안 돼요.</p>}
      {region === 'ALL' && filtered && <p className="saved-page__hint">검색은 국내 장소만 돼요.</p>}

      {/* 불러오는 중: 빈 카드 3개(스켈레톤), 스피너 없음 */}
      {state.status === 'loading' && (
        <div className="saved-skeleton">
          <Loading count={3} />
        </div>
      )}

      {state.status === 'error' && (
        <EmptyState
          message={LOAD_FAILED}
          action={
            <Button variant="secondary" onClick={() => setReloadKey((k) => k + 1)}>
              다시 시도
            </Button>
          }
        />
      )}

      {state.status === 'done' && state.items.length === 0 && <EmptyState message={filtered ? NO_MATCH : EMPTY} />}

      {state.status === 'done' && state.items.length > 0 && (
        <>
          <ul className="saved-list">
            {state.items.map((item) => (
              <li key={item.savedId}>
                <SavedPlaceItem item={item} onRemoved={removeCard} onRefreshed={replaceCard} />
              </li>
            ))}
          </ul>
          {loadingMore && (
            <div className="saved-skeleton saved-skeleton--more">
              <Loading count={3} />
            </div>
          )}
          {state.hasNext && <div ref={sentinelRef} className="saved-sentinel" aria-hidden="true" />}
        </>
      )}
    </main>
  )
}

// 검색칸 오른쪽 돋보기 (디자인2 E-01)
function SearchIcon() {
  return (
    <svg
      width="16"
      height="16"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      <circle cx="11" cy="11" r="7" />
      <path d="m20 20-3.5-3.5" />
    </svg>
  )
}
