/*
 * TRP-01-02 도시 검색·선택 칸.
 * - 입력을 멈추고 0.3초 뒤 검색, 결과 최대 3개 ("도쿄 · 일본")
 * - 키보드 위·아래로 이동, Enter로 선택
 * - 검색 결과에서 고른 도시만 선택된다(직접 타이핑한 글자는 도시가 아님)
 * - 선택하면 칸에 "도쿄 · 일본", 칸 아래에 "현지 시간 UTC+9 · 지도: 구글"
 * - 다시 입력하면 선택이 풀리고 다른 도시를 검색한다(생성 전까지 바꿀 수 있음)
 * - 검색 실패·도시 정보(시간대) 실패는 안내 메시지로 보여 준다 (Figma B-02 상태 창)
 */
import { useEffect, useId, useState } from 'react';
import type { KeyboardEvent } from 'react';
import { Input } from '../../../shared/components/Input';
import { useDebounce } from '../../../shared/hooks/useDebounce';
import { useToast } from '../../../shared/hooks/useToast';
import { formatUtcOffset, searchCities, selectCity } from '../api/tripApi';
import type { CityResponse, CitySearchResponse, MapProvider } from '../api/tripApi';
import './CitySearch.css';

// 도시 목록 출처 (도시 검색 목록 맨 아래, 12/01 A·C와 정함)
const CITY_SOURCE_TEXT = '도시 정보: GeoNames';

/** 고른 도시. 서버 도시 정보 + 칸에 보여 줄 국가 이름 */
export interface SelectedCity extends CityResponse {
  countryName: string;
}

interface CitySearchProps {
  city: SelectedCity | null;
  onCityChange: (city: SelectedCity | null) => void;
}

// 검색 상태: 쉬는 중 / 검색 중 / 결과 받음 / 실패
type SearchState =
  | { status: 'idle' }
  | { status: 'searching' }
  | { status: 'done'; results: CitySearchResponse[] }
  | { status: 'error' };

const MAX_KEYWORD = 50; // 기능정의서: 50자가 되면 더 입력되지 않음
const MAP_LABEL: Record<MapProvider, string> = { KAKAO: '카카오', GOOGLE: '구글' };

function cityLabel(cityName: string, countryName: string): string {
  return `${cityName} · ${countryName}`;
}

export function CitySearch({ city, onCityChange }: CitySearchProps) {
  const listId = useId();
  const toast = useToast();
  const [keyword, setKeyword] = useState(city ? cityLabel(city.nameKo, city.countryName) : '');
  // 마지막으로 받은 검색 결과와 그 검색어. results가 null이면 검색 실패
  const [found, setFound] = useState<{ keyword: string; results: CitySearchResponse[] | null }>();
  const [open, setOpen] = useState(false); // 결과 목록을 펼쳤는지
  const [activeIndex, setActiveIndex] = useState(-1); // 키보드로 고른 줄 (-1 = 없음)
  const [selecting, setSelecting] = useState(false); // 도시 정보 받아 오는 중

  // 입력을 멈추고 0.3초 뒤의 검색어
  const debouncedKeyword = useDebounce(keyword.trim());

  // 검색어가 바뀌면 서버에 검색. 도시를 이미 골랐으면 검색하지 않는다
  useEffect(() => {
    if (city || debouncedKeyword === '') return;
    // 새 검색이 시작되면 이전 검색은 취소한다(늦게 도착한 옛 결과가 덮어쓰지 않게)
    const controller = new AbortController();
    searchCities(debouncedKeyword, controller.signal)
      .then((results) => {
        if (!controller.signal.aborted) setFound({ keyword: debouncedKeyword, results });
      })
      .catch(() => {
        if (controller.signal.aborted) return;
        setFound({ keyword: debouncedKeyword, results: null });
        toast.show({ type: 'error', message: '도시를 검색하지 못했어요. 다시 시도해 주세요.' });
      });
    return () => controller.abort();
  }, [debouncedKeyword, city, toast]);

  // 지금 검색 상태는 따로 저장하지 않고 값으로 계산한다
  // - 아직 0.3초가 안 지났거나 지금 검색어의 결과가 아직 안 왔으면 '검색 중'
  const search: SearchState =
    city || keyword.trim() === ''
      ? { status: 'idle' }
      : keyword.trim() !== debouncedKeyword || found?.keyword !== debouncedKeyword
        ? { status: 'searching' }
        : found.results === null
          ? { status: 'error' }
          : { status: 'done', results: found.results };

  const results = search.status === 'done' ? search.results : [];

  // 글자를 바꾸면 고른 도시는 풀린다
  const handleKeywordChange = (value: string) => {
    setKeyword(value);
    setOpen(true);
    setActiveIndex(-1);
    if (city) onCityChange(null);
  };

  // 검색 결과 한 줄 선택 -> 서버에서 도시 정보(시간대·지도) 받기
  const choose = async (result: CitySearchResponse) => {
    setOpen(false);
    setKeyword(cityLabel(result.cityName, result.countryName));
    setSelecting(true);
    try {
      const info = await selectCity(result.cityId);
      onCityChange({ ...info, countryName: result.countryName });
    } catch {
      // 시간대를 못 받으면 그 도시로는 만들 수 없다 (생성 버튼 비활성)
      onCityChange(null);
      toast.show({ type: 'error', message: '도시 정보를 불러오지 못했어요. 다시 시도해 주세요.' });
    } finally {
      setSelecting(false);
    }
  };

  // 키보드: 위·아래로 이동, Enter로 선택, Esc로 닫기
  const handleKeyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (!open || results.length === 0) return;
    if (event.key === 'ArrowDown') {
      event.preventDefault();
      setActiveIndex((i) => (i + 1) % results.length);
    } else if (event.key === 'ArrowUp') {
      event.preventDefault();
      setActiveIndex((i) => (i <= 0 ? results.length - 1 : i - 1));
    } else if (event.key === 'Enter' && activeIndex >= 0) {
      event.preventDefault();
      void choose(results[activeIndex]);
    } else if (event.key === 'Escape') {
      setOpen(false);
    }
  };

  // 검색 실패는 목록 대신 안내 메시지로 보여 주므로 목록을 펼치지 않는다
  const showList = open && !city && (search.status === 'searching' || search.status === 'done');
  const hint = city
    ? `현지 시간 ${formatUtcOffset(city.utcOffset)} · 지도: ${MAP_LABEL[city.mapProvider]}`
    : selecting
      ? '도시 정보를 불러오는 중...'
      : undefined;

  return (
    <div className="trip-city-search">
      <Input
        label="도시"
        requiredMark
        placeholder="도시 이름을 입력하세요"
        value={keyword}
        onValueChange={handleKeywordChange}
        maxChars={MAX_KEYWORD}
        readOnly={selecting}
        hint={hint}
        onKeyDown={handleKeyDown}
        // 다시 누르면 글자 전체가 선택돼서 바로 다른 도시를 입력할 수 있다
        onFocus={(event) => {
          event.currentTarget.select();
          setOpen(true);
        }}
        onBlur={() => setOpen(false)}
        role="combobox"
        aria-expanded={showList}
        aria-controls={listId}
        aria-autocomplete="list"
        aria-activedescendant={activeIndex >= 0 ? `${listId}-${activeIndex}` : undefined}
        autoComplete="off"
      />

      {showList && (
        <ul id={listId} className="trip-city-search__list" role="listbox">
          {search.status === 'searching' && <li className="trip-city-search__status">검색 중...</li>}
          {search.status === 'done' && results.length === 0 && (
            <li className="trip-city-search__status">일치하는 도시가 없어요.</li>
          )}
          {results.map((result, index) => (
            <li
              key={result.cityId}
              id={`${listId}-${index}`}
              role="option"
              aria-selected={index === activeIndex}
              className={`trip-city-search__option${index === activeIndex ? ' is-active' : ''}`}
              // 마우스를 누르는 순간 입력칸 포커스가 빠지면(onBlur) 목록이 닫혀 클릭이 안 되므로 막는다
              onMouseDown={(event) => event.preventDefault()}
              onClick={() => void choose(result)}
            >
              {cityLabel(result.cityName, result.countryName)}
            </li>
          ))}
          {/* 도시 목록 출처 (GeoNames CC BY 4.0, 12/01 결정, v35 반영 요청) */}
          {search.status === 'done' && results.length > 0 && (
            <li className="trip-city-search__source" aria-hidden="true">
              {CITY_SOURCE_TEXT}
            </li>
          )}
        </ul>
      )}
    </div>
  );
}