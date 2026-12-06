/*
 * 장소 검색창·자동완성·결과 목록 (PLC-01-01)과 장소 상세(PLC-02-01). B의 후보 탭(PLC-05-02)·일정 추가 화면 안에 들어간다.
 *
 * 기능정의서 v34 그대로
 * - 검색창: "장소 이름이나 주소를 검색하세요", 50자에서 더 입력되지 않음, 오른쪽 X(지우기). 공백만이면 요청하지 않음
 * - 자동완성: 입력을 멈추고 0.3초 뒤(팀 공통 useDebounce) 최대 5개. 위·아래 방향키 이동, Enter 선택, Esc 닫기, 불러오는 중 "검색 중..."
 * - 검색: Enter·검색 버튼·자동완성 후보 클릭. 처음 10개, 목록 끝까지 내리면 다음 10개(더 없으면 멈춤)
 * - 입력이 빨리 바뀌어도 마지막 검색어 결과만 보여 준다(이전 요청은 취소)
 * - 결과 없음 / 조회 실패 [다시 시도] / 호출 한도 초과 / 미지원 도시를 따로 보여 준다(실패를 빈 결과로 보여 주지 않음)
 * - 카드: 카테고리, 장소명, 주소, 도시 중심에서의 거리. 대표 사진이 없으면 카테고리 표시. 먼 장소는 경고 문구
 * - 카드 클릭 -> 장소 상세(PLC-02-01): 검색창 바로 아래 목록 자리에 PlaceDetail, [이전]으로 목록 복귀(11/13 결정).
 *   상세를 여는 동안 지도에는 그 장소 핀 하나만 넘긴다(onResultsChange). 목록은 숨겨 두기만 해서 돌아오면 그대로다
 *   / X -> 다시 후보 목록(onResultsChange(null))
 * - 구글 자동완성 세션 토큰: 검색 세션마다 새로 만들고, 검색창을 비우거나 상세를 열면 새로 시작(상세 요청에 그 토큰을 보냄)
 *
 * 아직 없는 것: [이 지역에서 다시 검색](MapView가 지도 움직임을 알려 줘야 함), 대표 사진
 * 카드·상세 버튼(하트·[후보에 추가], PLC-01-03)은 부르는 화면이 renderActions로 넣는다.
 * 카드 모양은 와이어프레임(C-02)처럼: 버튼(renderActions)은 장소명·주소 아래 줄 오른쪽, 하트(renderFavorite)는 카드 오른쪽 위
 * (B 요청 12/02: 버튼이 옆에 있으면 글자 칸이 좁아져 해외 주소가 여러 줄로 꺾임)
 * 검색창 바로 커서(autoFocus)는 B 요청(11/30): 빈 일정의 [후보에서 장소 추가하기]로 왔을 때만.
 */
import { useCallback, useEffect, useId, useRef, useState } from 'react';
import type { KeyboardEvent, ReactNode } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Input } from '../../../shared/components/Input';
import { Loading } from '../../../shared/components/Loading';
import { useDebounce } from '../../../shared/hooks/useDebounce';
import { useToast } from '../../../shared/hooks/useToast';
import {
  PLACE_CATEGORY_LABEL,
  autocompletePlaces,
  formatDistance,
  placeKey,
  searchPlaces,
} from '../api/placeApi';
import type { PlaceResponse, PlaceSearchItem, PlaceSuggestion } from '../api/placeApi';
import { PlaceDetail } from './PlaceDetail';
import './PlaceSearch.css';

export interface PlaceSearchProps {
  tripId: number;
  /**
   * 카드를 눌렀을 때 알림(선택). 장소 상세(PLC-02-01)는 이 부품이 목록 자리에 직접 보여 준다.
   * sessionToken은 상세 요청에 이미 같이 보냈다(구글 세션 마무리)
   */
  onSelectPlace?: (place: PlaceResponse, sessionToken: string | null) => void;
  /**
   * 검색 결과가 바뀔 때 (지도 핀용). null = 검색 결과 화면이 아님(부르는 화면이 후보 목록을 보여 줄 때).
   * 장소 상세를 여는 동안은 그 장소 하나만, [이전]으로 돌아오면 다시 목록 전체
   */
  onResultsChange?: (items: PlaceSearchItem[] | null) => void;
  /**
   * 카드 버튼 ([후보에 추가]·[일정에 추가], PLC-01-03). 카드에서는 장소명·주소 아래 줄 오른쪽에 둔다.
   * 장소 상세에서는 장소명 오른쪽에 하트(renderFavorite)와 함께 보여 준다
   */
  renderActions?: (item: PlaceSearchItem) => ReactNode;
  /** 하트(즐겨찾기, PLC-04-01). 카드 오른쪽 위에 둔다. 넘기지 않으면 자리도 없음 */
  renderFavorite?: (item: PlaceSearchItem) => ReactNode;
  /** 지도에서 누른 핀의 장소 키("provider:placeId"). 그 카드를 강조하고 보이게 스크롤한다 */
  highlightedKey?: string | null;
  /**
   * 화면이 열릴 때 검색창에 바로 커서를 둔다. 기본 false.
   * B: 일정 탭 빈 날짜의 [후보에서 장소 추가하기]로 왔을 때만 켠다([후보] 탭을 그냥 눌러 왔을 때는 끔)
   */
  autoFocus?: boolean;
}

const MAX_QUERY = 50; // 기능정의서: 50자가 되면 더 입력되지 않음

// 기능정의서 '예외·오류 안내 문구' 그대로
const MSG_FAILED = '장소를 검색하지 못했어요. 잠시 후 다시 시도해 주세요.';
const MSG_RATE_LIMITED = '검색 요청이 많아요. 잠시 후 다시 시도해 주세요.';
const MSG_UNSUPPORTED = '이 도시는 장소 검색을 지원하지 않아요.';
const MSG_FAR = '여행 도시와 멀리 떨어진 장소예요. 맞는지 확인해 주세요.';
const msgEmpty = (q: string) => `'${q}'와 일치하는 장소가 없어요. 다른 검색어로 찾아보세요.`;

type ResultState =
  | { status: 'idle' } // 검색 전 (부르는 화면이 후보 목록을 보여 줌)
  | { status: 'loading'; query: string }
  | {
      status: 'done';
      query: string;
      items: PlaceSearchItem[];
      nextCursor: string | null;
      loadingMore: boolean;
      moreFailed: boolean;
    }
  | { status: 'error'; query: string; message: string; retryable: boolean };

// 열어 둔 장소 상세: 누른 카드 + 그때의 검색 세션 토큰
interface OpenDetail {
  item: PlaceSearchItem;
  sessionToken: string | null;
}

// 서버 오류 코드 -> 화면 문구. 처음 보는 코드도 '조회 실패'로 보여 준다
function failureOf(error: unknown): { message: string; retryable: boolean } {
  const code = error instanceof ApiError ? error.code : null;
  if (code === 'PLACE_SEARCH_RATE_LIMITED') return { message: MSG_RATE_LIMITED, retryable: false };
  if (code === 'PLACE_SEARCH_UNSUPPORTED_CITY') return { message: MSG_UNSUPPORTED, retryable: false };
  // 여행에 들어갈 수 없게 됨(404: 참여 끝남 RESOURCE_NOT_ACCESSIBLE, 휴지통 TRIP_IN_TRASH·TRIP_DELETED_BY_OWNER).
  // B가 정한 문구를 그대로 보여 주고, 다시 해도 같으니 [다시 시도]는 없다
  if (error instanceof ApiError && error.status === 404 && error.message) {
    return { message: error.message, retryable: false };
  }
  return { message: MSG_FAILED, retryable: true };
}

function newSessionToken(): string | null {
  // 브라우저가 지원하지 않으면 토큰 없이 보낸다(구글이 요청마다 따로 청구할 뿐 검색은 된다)
  return typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function' ? crypto.randomUUID() : null;
}

export function PlaceSearch({
  tripId,
  onSelectPlace,
  onResultsChange,
  renderActions,
  renderFavorite,
  highlightedKey,
  autoFocus = false,
}: PlaceSearchProps) {
  const listId = useId();
  const toast = useToast();
  const inputRef = useRef<HTMLInputElement>(null);

  const [query, setQuery] = useState(''); // 검색창 글자
  const [typed, setTyped] = useState(''); // 자동완성할 글자 (직접 입력했을 때만 바뀜)
  const [open, setOpen] = useState(false); // 자동완성 목록을 펼쳤는지
  const [activeIndex, setActiveIndex] = useState(-1); // 키보드로 고른 후보 (-1 = 없음)
  // 마지막으로 받은 자동완성과 그 검색어. suggestions가 null이면 실패
  const [found, setFound] = useState<{ query: string; suggestions: PlaceSuggestion[] | null }>();
  const [result, setResult] = useState<ResultState>({ status: 'idle' });
  const [detail, setDetail] = useState<OpenDetail | null>(null); // 장소 상세를 열었으면 그 장소

  const sessionTokenRef = useRef<string | null>(null);
  const searchControllerRef = useRef<AbortController | null>(null);
  const sentinelRef = useRef<HTMLLIElement>(null);
  const cardRefs = useRef(new Map<string, HTMLLIElement>());
  const onResultsChangeRef = useRef(onResultsChange);

  useEffect(() => {
    onResultsChangeRef.current = onResultsChange;
  }, [onResultsChange]);

  // 화면을 떠나면 진행 중인 검색을 취소한다
  useEffect(() => () => searchControllerRef.current?.abort(), []);

  // 처음 열릴 때 한 번만 커서를 둔다(나중에 값이 바뀌어도 다시 옮기지 않음)
  const autoFocusRef = useRef(autoFocus);
  useEffect(() => {
    if (autoFocusRef.current) inputRef.current?.focus();
  }, []);

  // ===== 자동완성 =====

  const debouncedTyped = useDebounce(typed);

  useEffect(() => {
    if (debouncedTyped === '') return;
    // 새 요청이 시작되면 이전 요청은 취소한다(늦게 도착한 옛 후보가 덮어쓰지 않게)
    const controller = new AbortController();
    sessionTokenRef.current ??= newSessionToken();
    autocompletePlaces(tripId, debouncedTyped, sessionTokenRef.current, controller.signal)
      .then((suggestions) => {
        if (!controller.signal.aborted) setFound({ query: debouncedTyped, suggestions });
      })
      .catch(() => {
        if (!controller.signal.aborted) setFound({ query: debouncedTyped, suggestions: null });
      });
    return () => controller.abort();
  }, [tripId, debouncedTyped]);

  // 자동완성 상태는 저장하지 않고 값으로 계산한다(CitySearch와 같은 방식)
  const suggestStatus: 'idle' | 'searching' | 'error' | 'done' =
    typed === ''
      ? 'idle'
      : typed !== debouncedTyped || found?.query !== debouncedTyped
        ? 'searching'
        : found.suggestions === null
          ? 'error'
          : 'done';
  const suggestions = suggestStatus === 'done' && found?.suggestions ? found.suggestions : [];
  // 후보가 0개면 목록을 펼치지 않는다(Enter로 바로 검색할 수 있음)
  const showList = open && (suggestStatus === 'searching' || suggestStatus === 'error' || suggestions.length > 0);

  // ===== 검색 =====

  const runSearch = useCallback(
    (raw: string) => {
      const q = raw.trim();
      if (q === '') return; // 공백만이면 요청하지 않음
      searchControllerRef.current?.abort();
      const controller = new AbortController();
      searchControllerRef.current = controller;
      setOpen(false);
      setTyped('');
      setActiveIndex(-1);
      setDetail(null); // 새로 검색하면 상세를 닫고 새 목록
      toast.close(); // 이전 검색의 '다음 10개 실패' 안내는 닫는다
      setResult({ status: 'loading', query: q });
      searchPlaces({ tripId, q }, controller.signal)
        .then((page) => {
          if (controller.signal.aborted) return;
          setResult({
            status: 'done',
            query: q,
            items: page.places,
            nextCursor: page.nextCursor,
            loadingMore: false,
            moreFailed: false,
          });
        })
        .catch((error: unknown) => {
          if (controller.signal.aborted) return;
          setResult({ status: 'error', query: q, ...failureOf(error) });
        });
    },
    [tripId, toast],
  );

  // 목록 끝까지 내리면 다음 10개. 새 검색을 시작하면 같은 취소 신호로 함께 취소된다
  const loadMore = useCallback(() => {
    if (result.status !== 'done' || result.nextCursor === null || result.loadingMore || result.moreFailed) return;
    const controller = searchControllerRef.current;
    if (!controller || controller.signal.aborted) return;
    const { query: q, nextCursor } = result;
    setResult({ ...result, loadingMore: true });
    searchPlaces({ tripId, q, cursor: nextCursor }, controller.signal)
      .then((page) => {
        if (controller.signal.aborted) return;
        setResult((prev) => {
          if (prev.status !== 'done' || prev.query !== q) return prev;
          // 페이지가 겹쳐 같은 장소가 다시 와도 한 번만 보여 준다
          const seen = new Set(prev.items.map((item) => placeKey(item.place)));
          const added = page.places.filter((item) => !seen.has(placeKey(item.place)));
          return { ...prev, items: [...prev.items, ...added], nextCursor: page.nextCursor, loadingMore: false };
        });
      })
      .catch(() => {
        if (controller.signal.aborted) return;
        setResult((prev) => (prev.status === 'done' ? { ...prev, loadingMore: false, moreFailed: true } : prev));
        toast.show({
          type: 'error',
          message: MSG_FAILED,
          action: {
            label: '다시 시도',
            onClick: () => setResult((prev) => (prev.status === 'done' ? { ...prev, moreFailed: false } : prev)),
          },
        });
      });
  }, [result, tripId, toast]);

  // 목록 끝 표시가 화면에 들어오면 다음 10개 (TripListPage와 같은 방식). 상세를 여는 동안은 목록이 숨어 있어 부르지 않는다
  useEffect(() => {
    const target = sentinelRef.current;
    if (!target || typeof IntersectionObserver === 'undefined') return undefined;
    const observer = new IntersectionObserver((entries) => {
      if (entries[0]?.isIntersecting) loadMore();
    });
    observer.observe(target);
    return () => observer.disconnect();
  }, [loadMore]);

  // 검색 결과를 부르는 화면에 알린다 (지도 핀). 결과 화면이 아니면 null, 상세를 열었으면 그 장소 하나
  useEffect(() => {
    const notify = onResultsChangeRef.current;
    if (!notify) return;
    if (detail) notify([detail.item]);
    else if (result.status === 'idle') notify(null);
    else if (result.status === 'done') notify(result.items);
    else notify([]);
  }, [result, detail]);

  // 지도에서 누른 핀의 카드가 보이게
  useEffect(() => {
    if (!highlightedKey) return;
    const card = cardRefs.current.get(highlightedKey);
    if (card && typeof card.scrollIntoView === 'function') card.scrollIntoView({ block: 'nearest' });
  }, [highlightedKey]);

  // ===== 입력 =====

  const handleQueryChange = (value: string) => {
    setQuery(value);
    setTyped(value.trim());
    setOpen(true);
    setActiveIndex(-1);
    if (value.trim() === '') sessionTokenRef.current = null; // 검색창을 비우면 새 세션
  };

  const chooseSuggestion = (suggestion: PlaceSuggestion) => {
    // 후보를 누르면 그 장소명으로 검색한다 (기능정의서 처리 흐름, 구글 후보에는 좌표가 없음)
    setQuery(suggestion.mainText);
    runSearch(suggestion.mainText);
  };

  const handleKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    // 한글 조합 중의 Enter는 글자 확정이라 검색하지 않는다(두 번 검색되지 않게)
    if (event.nativeEvent.isComposing) return;
    if (event.key === 'ArrowDown' && showList && suggestions.length > 0) {
      event.preventDefault();
      setActiveIndex((i) => (i + 1) % suggestions.length);
    } else if (event.key === 'ArrowUp' && showList && suggestions.length > 0) {
      event.preventDefault();
      setActiveIndex((i) => (i <= 0 ? suggestions.length - 1 : i - 1));
    } else if (event.key === 'Enter') {
      event.preventDefault();
      if (showList && activeIndex >= 0 && suggestions[activeIndex]) chooseSuggestion(suggestions[activeIndex]);
      else runSearch(query);
    } else if (event.key === 'Escape') {
      setOpen(false);
    }
  };

  // X: 검색을 끝내고 후보 목록으로
  const clear = () => {
    searchControllerRef.current?.abort();
    toast.close();
    setQuery('');
    setTyped('');
    setOpen(false);
    setActiveIndex(-1);
    setDetail(null);
    setResult({ status: 'idle' });
    sessionTokenRef.current = null;
    inputRef.current?.focus();
  };

  // 카드 클릭: 목록 자리에 장소 상세를 연다. 그 검색 세션의 토큰은 상세 요청에 보내고 세션을 끝낸다
  const selectPlace = (item: PlaceSearchItem) => {
    const sessionToken = sessionTokenRef.current;
    setDetail({ item, sessionToken });
    onSelectPlace?.(item.place, sessionToken);
    sessionTokenRef.current = null; // 상세를 열면 세션이 끝난다 -> 다음 검색은 새 세션
  };

  // ===== 화면 =====

  return (
    <div className="place-search">
      <div className="place-search__bar">
        <div className="place-search__field">
          {/* 디자인2 B-06: 흰 알약 검색칸 왼쪽 돋보기 (그림이라 읽어 주지 않음) */}
          <svg
            className="place-search__icon"
            width="16"
            height="16"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            strokeWidth="2"
            strokeLinecap="round"
            aria-hidden="true"
          >
            <circle cx="11" cy="11" r="7" />
            <path d="M20 20l-4-4" />
          </svg>
          <Input
            ref={inputRef}
            className="place-search__input"
            placeholder="장소 이름이나 주소를 검색하세요"
            aria-label="장소 검색"
            value={query}
            onValueChange={handleQueryChange}
            maxChars={MAX_QUERY}
            onKeyDown={handleKeyDown}
            onFocus={() => setOpen(true)}
            onBlur={() => setOpen(false)}
            role="combobox"
            aria-expanded={showList}
            aria-controls={listId}
            aria-autocomplete="list"
            aria-activedescendant={activeIndex >= 0 ? `${listId}-${activeIndex}` : undefined}
            autoComplete="off"
          />
          {query !== '' && (
            <button type="button" className="place-search__clear" aria-label="검색어 지우기" onClick={clear}>
              ×
            </button>
          )}
          {showList && (
            <ul id={listId} className="place-search__suggestions" role="listbox">
              {suggestStatus === 'searching' && <li className="place-search__status">검색 중...</li>}
              {suggestStatus === 'error' && <li className="place-search__status">{MSG_FAILED}</li>}
              {suggestions.map((suggestion, index) => (
                <li
                  key={`${suggestion.provider}:${suggestion.placeId}`}
                  id={`${listId}-${index}`}
                  role="option"
                  aria-selected={index === activeIndex}
                  className={`place-search__option${index === activeIndex ? ' is-active' : ''}`}
                  // 마우스를 누르는 순간 입력칸 포커스가 빠지면(onBlur) 목록이 닫혀 클릭이 안 되므로 막는다
                  onMouseDown={(event) => event.preventDefault()}
                  onClick={() => chooseSuggestion(suggestion)}
                >
                  <span className="place-search__option-name">{suggestion.mainText}</span>
                  {suggestion.secondaryText && (
                    <span className="place-search__option-address">{suggestion.secondaryText}</span>
                  )}
                </li>
              ))}
            </ul>
          )}
        </div>
        <Button type="button" variant="secondary" onClick={() => runSearch(query)}>
          검색
        </Button>
      </div>

      {/* 장소 상세 (PLC-02-01): 목록 자리에 보여 준다 */}
      {detail && (
        <PlaceDetail
          key={placeKey(detail.item.place)}
          tripId={tripId}
          place={detail.item.place}
          sessionToken={detail.sessionToken}
          actions={
            renderFavorite || renderActions ? (
              <>
                {renderFavorite?.(detail.item)}
                {renderActions?.(detail.item)}
              </>
            ) : undefined
          }
          onBack={() => setDetail(null)}
        />
      )}

      {/* 검색 결과. 상세를 여는 동안은 숨겨 두기만 한다(돌아오면 목록·불러온 페이지 그대로) */}
      <div className="place-search__body" hidden={detail !== null}>
        {result.status === 'loading' && <Loading count={3} />}

        {result.status === 'error' && (
          <EmptyState
            message={result.message}
            action={
              result.retryable ? (
                <Button type="button" variant="secondary" onClick={() => runSearch(result.query)}>
                  다시 시도
                </Button>
              ) : undefined
            }
          />
        )}

        {result.status === 'done' && result.items.length === 0 && <EmptyState message={msgEmpty(result.query)} />}

        {result.status === 'done' && result.items.length > 0 && (
          <ul className="place-search__results" aria-label={`'${result.query}' 검색 결과`}>
            {result.items.map((item) => {
              const key = placeKey(item.place);
              const category = item.place.category ? PLACE_CATEGORY_LABEL[item.place.category] : '장소';
              return (
                <li
                  key={key}
                  ref={(node) => {
                    if (node) cardRefs.current.set(key, node);
                    else cardRefs.current.delete(key);
                  }}
                  className={`place-search__card${key === highlightedKey ? ' is-highlighted' : ''}`}
                >
                  <div className="place-search__card-top">
                    <button type="button" className="place-search__card-main" onClick={() => selectPlace(item)}>
                      {/* 대표 사진이 없으면 카테고리 표시 (기능정의서) */}
                      <span className="place-search__thumb" aria-hidden="true">
                        {category}
                      </span>
                      <span className="place-search__card-body">
                        <span className="place-search__name">{item.place.placeName}</span>
                        <span className="place-search__meta">
                          {category} · {formatDistance(item.distanceMeters)}
                        </span>
                        {item.place.address && <span className="place-search__address">{item.place.address}</span>}
                        {item.farFromCenter && <span className="place-search__warning">{MSG_FAR}</span>}
                      </span>
                    </button>
                    {renderFavorite && <div className="place-search__favorite">{renderFavorite(item)}</div>}
                  </div>
                  {/* 버튼은 장소명·주소 아래 줄 오른쪽 (와이어프레임 C-02) */}
                  {renderActions && <div className="place-search__actions">{renderActions(item)}</div>}
                </li>
              );
            })}
            {/* 목록 끝 표시: 화면에 들어오면 다음 10개 */}
            {result.nextCursor !== null && !result.moreFailed && (
              <li ref={sentinelRef} className="place-search__more" aria-hidden={!result.loadingMore}>
                {result.loadingMore && <Loading count={3} />}
              </li>
            )}
          </ul>
        )}
      </div>
    </div>
  );
}
