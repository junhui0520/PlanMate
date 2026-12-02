/*
 * 장소 하나 고르기 (AIT-01-01 첫날 도착·마지막 날 출발·숙소). 장소 검색(PLC-01-01)으로만 고른다.
 * - 검색어 입력 -> Enter 또는 [검색] -> 결과 목록(처음 10개)에서 하나 누름 -> 고른 장소 이름·주소 + [지우기]
 * - 위치가 확인된 장소만 고를 수 있다. 장소 ID·이름·좌표가 없는 결과는 누를 수 없다
 *   (검색 결과는 장소 ID·좌표가 있는 것만 오지만, 화면에서도 한 번 더 막는다)
 * - 검색 문구는 장소 검색창(PlaceSearch)과 같다(PLC-01-01). 저장하지 않는다(조건은 이번 추천에만)
 */
import { useEffect, useId, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Input } from '../../../shared/components/Input';
import { PLACE_CATEGORY_LABEL, searchPlaces } from '../../place/api/placeApi';
import type { PlaceResponse, PlaceSearchItem } from '../../place/api/placeApi';
import type { AiPlace } from '../api/aiApi';

export interface PlacePickerProps {
  tripId: number;
  /** 칸 이름 (예: "첫날 도착 장소") */
  label: string;
  value: AiPlace | null;
  onChange: (place: AiPlace | null) => void;
  disabled?: boolean;
}

// PLC-01-01 문구 그대로 (PlaceSearch와 같음)
const PLACEHOLDER = '장소 이름이나 주소를 검색하세요';
const MAX_QUERY = 50;
const MSG_FAILED = '장소를 검색하지 못했어요. 잠시 후 다시 시도해 주세요.';
const MSG_RATE_LIMITED = '검색 요청이 많아요. 잠시 후 다시 시도해 주세요.';
const MSG_UNSUPPORTED = '이 도시는 장소 검색을 지원하지 않아요.';
const msgEmpty = (q: string) => `'${q}'와 일치하는 장소가 없어요. 다른 검색어로 찾아보세요.`;
// PLC-01-03 위치 미확인 장소 문구
const MSG_NO_LOCATION = '위치를 확인할 수 없는 장소는 추가할 수 없어요.';

type SearchState =
  | { status: 'idle' }
  | { status: 'loading' }
  | { status: 'done'; query: string; items: PlaceSearchItem[] }
  | { status: 'error'; message: string };

/** 검색 결과 장소 -> 조건에 넣을 장소. 장소 ID·이름·좌표가 하나라도 없거나 (0, 0)이면 null(고를 수 없음) */
function toAiPlace(place: PlaceResponse): AiPlace | null {
  if (place.provider !== 'KAKAO' && place.provider !== 'GOOGLE') return null;
  if (!place.placeId || !place.placeName || place.lat === null || place.lng === null) return null;
  if (place.lat === 0 && place.lng === 0) return null;
  return {
    provider: place.provider,
    placeId: place.placeId,
    placeName: place.placeName,
    address: place.address,
    lat: place.lat,
    lng: place.lng,
    category: place.category,
  };
}

// 서버 오류 코드 -> 문구 (PlaceSearch와 같은 기준)
function messageOf(error: unknown): string {
  const code = error instanceof ApiError ? error.code : null;
  if (code === 'PLACE_SEARCH_RATE_LIMITED') return MSG_RATE_LIMITED;
  if (code === 'PLACE_SEARCH_UNSUPPORTED_CITY') return MSG_UNSUPPORTED;
  if (error instanceof ApiError && error.status === 404 && error.message) return error.message;
  return MSG_FAILED;
}

export function PlacePicker({ tripId, label, value, onChange, disabled }: PlacePickerProps) {
  const listId = useId();
  const [query, setQuery] = useState('');
  const [search, setSearch] = useState<SearchState>({ status: 'idle' });
  const controllerRef = useRef<AbortController | null>(null);

  // 창을 닫으면 진행 중인 검색을 끊는다
  useEffect(() => () => controllerRef.current?.abort(), []);

  const runSearch = (event?: FormEvent) => {
    event?.preventDefault();
    const q = query.trim();
    if (!q) return; // 공백만이면 요청하지 않음
    controllerRef.current?.abort();
    const controller = new AbortController();
    controllerRef.current = controller;
    setSearch({ status: 'loading' });
    searchPlaces({ tripId, q }, controller.signal)
      .then((response) => {
        if (!controller.signal.aborted) setSearch({ status: 'done', query: q, items: response.places });
      })
      .catch((error: unknown) => {
        if (controller.signal.aborted) return;
        if (error instanceof ApiError && error.status === 401) return; // 로그인 화면으로 (공통 처리)
        setSearch({ status: 'error', message: messageOf(error) });
      });
  };

  const choose = (place: AiPlace) => {
    controllerRef.current?.abort();
    onChange(place);
    setQuery('');
    setSearch({ status: 'idle' });
  };

  // 고른 장소가 있으면 이름·주소 + [지우기]
  if (value) {
    return (
      <div className="ai-place ai-place--chosen">
        <span className="ai-place__name">{value.placeName}</span>
        {value.address && <span className="ai-place__address">{value.address}</span>}
        {!disabled && (
          <Button variant="text" onClick={() => onChange(null)} aria-label={`${label} 지우기`}>
            지우기
          </Button>
        )}
      </div>
    );
  }

  if (disabled) {
    return <p className="ai-place ai-place--empty">-</p>;
  }

  return (
    <div className="ai-place">
      <form className="ai-place__search" role="search" onSubmit={runSearch}>
        <Input
          value={query}
          onValueChange={setQuery}
          maxChars={MAX_QUERY}
          placeholder={PLACEHOLDER}
          aria-label={label}
          aria-controls={listId}
        />
        <Button type="submit" variant="secondary" disabled={!query.trim()} loading={search.status === 'loading'}>
          검색
        </Button>
      </form>

      {search.status === 'loading' && <p className="ai-place__status">검색 중...</p>}
      {search.status === 'error' && (
        <p className="ai-place__status" role="alert">
          {search.message}
        </p>
      )}
      {search.status === 'done' && search.items.length === 0 && (
        <p className="ai-place__status">{msgEmpty(search.query)}</p>
      )}
      {search.status === 'done' && search.items.length > 0 && (
        <ul id={listId} className="ai-place__results" aria-label={`'${search.query}' 검색 결과`}>
          {search.items.map((item, index) => {
            const place = toAiPlace(item.place);
            return (
              <li key={`${item.place.provider}:${item.place.placeId ?? index}`}>
                <button
                  type="button"
                  className="ai-place__result"
                  disabled={place === null}
                  onClick={() => place && choose(place)}
                >
                  <span className="ai-place__name">{item.place.placeName ?? '-'}</span>
                  <span className="ai-place__address">
                    {item.place.category && `${PLACE_CATEGORY_LABEL[item.place.category]} · `}
                    {item.place.address ?? ''}
                  </span>
                  {place === null && <span className="ai-place__warning">{MSG_NO_LOCATION}</span>}
                </button>
              </li>
            );
          })}
        </ul>
      )}
    </div>
  );
}
