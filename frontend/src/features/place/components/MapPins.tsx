/*
 * 방문 순서 핀·목록 선택 연동 (PLC-03-02). 지도 제공자와 상관없는 부분만 모았다.
 * - 어떤 핀을 보일지, 같은 장소 묶기, 정보창 문구, 핀 모양(HTML 요소) 만들기
 * - 핀 번호는 넘겨받은 order 그대로(다시 계산하지 않음). 핀 표시·클릭만으로는 아무것도 저장하지 않는다
 * - 장소명은 textContent로만 넣는다(HTML로 해석하지 않음)
 */
import { formatTime } from '../../../shared/utils/date';
import type { MapPin, PlacePin, PlacePinMark, VisitPin } from './MapView';

/**
 * 지도 불러오기 실패 기본 문구 (PLC-03-01·SCH-01-01). 공개 상세(PUB-04-02)는 시간표 대신 "일정"이라
 * 부르는 화면이 MapView의 loadFailMessage로 바꿔 넘긴다
 */
export const MAP_LOAD_FAIL_MESSAGE = '지도를 불러오지 못했어요. 시간표는 계속 볼 수 있어요.';

/** 일차별 색: 빨강·주황·노랑·초록·파랑·남색·보라 차례 (AGENTS_C.md 3번). 색값은 디자인 확정 전 제안값 */
export const DAY_COLORS = ['#e53935', '#fb8c00', '#fdd835', '#43a047', '#1e88e5', '#3949ab', '#8e24aa'] as const;

/** 일차(1부터) → 색. 8일차부터는 다시 빨강부터 */
export function dayColor(day: number): string {
  const index = (((Math.trunc(day) - 1) % DAY_COLORS.length) + DAY_COLORS.length) % DAY_COLORS.length;
  return DAY_COLORS[index];
}

/** 좌표가 있는 핀인지 (위치 미확인이면 핀만 뺀다) */
export function hasLocation(pin: MapPin): pin is MapPin & { lat: number; lng: number } {
  return (
    typeof pin.lat === 'number' && typeof pin.lng === 'number' &&
    Number.isFinite(pin.lat) && Number.isFinite(pin.lng)
  );
}

/** 지금 보일 핀: 좌표가 있고, 일정 핀은 고른 일차만('ALL'이면 모든 일차). 검색·후보 핀은 일차가 없어 항상 보임 */
export function visiblePins(pins: MapPin[], selectedDay: number | 'ALL'): MapPin[] {
  return pins.filter((pin) => {
    if (!hasLocation(pin)) return false;
    if (pin.kind === 'VISIT' && selectedDay !== 'ALL') return pin.day === selectedDay;
    return true;
  });
}

/** 지도에 그릴 일정 핀 한 개. 같은 일차에 같은 장소(placeKey)를 여러 번 방문하면 visits가 여러 개("2·5") */
export interface VisitPinGroup {
  key: string;
  day: number;
  lat: number;
  lng: number;
  visits: VisitPin[]; // order 오름차순
}

/** 일정 핀을 같은 일차·같은 장소끼리 묶는다. placeKey가 없으면 묶지 않는다 */
export function groupVisitPins(pins: VisitPin[]): VisitPinGroup[] {
  const groups = new Map<string, VisitPinGroup>();
  for (const pin of pins) {
    if (!hasLocation(pin)) continue;
    const key = pin.placeKey ? `${pin.day}|${pin.placeKey}` : `${pin.day}|id:${String(pin.id)}`;
    const found = groups.get(key);
    if (found) {
      found.visits.push(pin);
    } else {
      groups.set(key, { key, day: pin.day, lat: pin.lat, lng: pin.lng, visits: [pin] });
    }
  }
  const result = [...groups.values()];
  for (const group of result) group.visits.sort((a, b) => a.order - b.order);
  return result;
}

/** 일차별로 방문 순서대로 이을 좌표 (VIEW 모드 직선 연결). 좌표 없는 장소는 건너뛴다 */
export function straightLinesByDay(pins: VisitPin[]): { day: number; path: { lat: number; lng: number }[] }[] {
  const byDay = new Map<number, VisitPin[]>();
  for (const pin of pins) {
    if (!hasLocation(pin)) continue;
    const list = byDay.get(pin.day) ?? [];
    list.push(pin);
    byDay.set(pin.day, list);
  }
  return [...byDay.entries()]
    .sort(([a], [b]) => a - b)
    .map(([day, list]) => ({
      day,
      path: [...list].sort((a, b) => a.order - b.order).map((pin) => ({ lat: pin.lat as number, lng: pin.lng as number })),
    }))
    .filter((line) => line.path.length >= 2);
}

/** 정보창 문구: "카페 A · 오전 10:00~오전 11:30" (시간이 없으면 장소명만) */
export function pinInfoText(pin: MapPin): string {
  if (pin.kind === 'VISIT' && pin.startTime) {
    const time = pin.endTime ? `${formatTime(pin.startTime)}~${formatTime(pin.endTime)}` : formatTime(pin.startTime);
    return `${pin.placeName} · ${time}`;
  }
  return pin.placeName;
}

const PLACE_MARK_TEXT: Record<PlacePinMark, string> = {
  SAVED: '♥', // 내 보관함
  CANDIDATE: '✓', // 공동 후보
  REQUIRED: '★', // 필수 후보
  NONE: '', // 빈 원
};

const PLACE_MARK_LABEL: Record<PlacePinMark, string> = {
  SAVED: '내 보관함',
  CANDIDATE: '공동 후보',
  REQUIRED: '필수 방문 후보',
  NONE: '',
};

/** 일정 핀(묶음)의 읽어 주는 이름. 예: "1일차 1·3번 도쿄 타워 (필수 방문)" */
export function visitGroupLabel(group: VisitPinGroup): string {
  const numbers = group.visits.map((visit) => visit.order).join('·');
  const required = group.visits.some((visit) => visit.isRequired) ? ' (필수 방문)' : '';
  return `${group.day}일차 ${numbers}번 ${group.visits[0]?.placeName ?? ''}${required}`;
}

/**
 * 일정 핀 요소: 원 안에 순서 번호(묶이면 "2·5"), 일차 색, 필수 방문이면 별.
 * - onSelect가 있으면(카카오) 번호마다 버튼이라 눌러서 그 방문 항목을 고른다(같은 장소 두 번째 방문을 눌러도 그 항목이 강조되게)
 * - onSelect가 null이면(구글) 버튼 없이 글자만 만든다. 구글 Advanced Marker는 안에 포커스 받는 요소를 지원하지 않아서
 *   클릭은 핀 전체의 gmp-click으로 받는다(GoogleMap.tsx)
 */
export function createVisitPinElement(
  group: VisitPinGroup,
  highlightedId: number | string | null | undefined,
  onSelect: ((pin: VisitPin) => void) | null,
): HTMLElement {
  const highlighted = group.visits.some((visit) => visit.id === highlightedId);
  const pinEl = document.createElement('div');
  pinEl.className = highlighted ? 'map-pin map-pin--visit map-pin--highlighted' : 'map-pin map-pin--visit';
  pinEl.style.setProperty('--map-pin-color', dayColor(group.day));

  group.visits.forEach((visit, index) => {
    if (index > 0) {
      const dot = document.createElement('span');
      dot.className = 'map-pin__sep';
      dot.textContent = '·';
      pinEl.appendChild(dot);
    }
    const number = onSelect ? document.createElement('button') : document.createElement('span');
    number.className = visit.id === highlightedId ? 'map-pin__no map-pin__no--on' : 'map-pin__no';
    number.textContent = String(visit.order);
    if (onSelect) {
      number.setAttribute('type', 'button');
      number.setAttribute(
        'aria-label',
        `${visit.day}일차 ${visit.order}번 ${visit.placeName}${visit.isRequired ? ' (필수 방문)' : ''}`,
      );
      number.addEventListener('click', (event) => {
        event.stopPropagation();
        onSelect(visit);
      });
    }
    pinEl.appendChild(number);
  });

  if (group.visits.some((visit) => visit.isRequired)) {
    const star = document.createElement('span');
    star.className = 'map-pin__star';
    star.textContent = '★';
    star.setAttribute('aria-hidden', 'true');
    pinEl.appendChild(star);
  }
  return pinEl;
}

/** 검색 결과·후보 핀의 읽어 주는 이름. 예: "경복궁 (필수 방문 후보)" */
export function placePinLabel(pin: PlacePin): string {
  const label = PLACE_MARK_LABEL[pin.mark];
  return label ? `${pin.placeName} (${label})` : pin.placeName;
}

/**
 * 검색 결과·후보 핀 요소: 번호 없음. 하트 / 체크 / 별 / 빈 원.
 * onSelect가 있으면(카카오) 버튼, null이면(구글) 글자만 (클릭은 핀 전체의 gmp-click)
 */
export function createPlacePinElement(
  pin: PlacePin,
  highlighted: boolean,
  onSelect: ((pin: PlacePin) => void) | null,
): HTMLElement {
  const pinEl = onSelect ? document.createElement('button') : document.createElement('span');
  pinEl.className = [
    'map-pin',
    'map-pin--place',
    `map-pin--${pin.mark.toLowerCase()}`,
    highlighted ? 'map-pin--highlighted' : '',
  ].filter(Boolean).join(' ');
  pinEl.textContent = PLACE_MARK_TEXT[pin.mark];
  if (onSelect) {
    pinEl.setAttribute('type', 'button');
    pinEl.setAttribute('aria-label', placePinLabel(pin));
    pinEl.addEventListener('click', (event) => {
      event.stopPropagation();
      onSelect(pin);
    });
  }
  return pinEl;
}

/** 정보창 요소 (핀 위에 뜨는 말풍선) */
export function createInfoElement(text: string): HTMLElement {
  const info = document.createElement('div');
  info.className = 'map-info';
  info.textContent = text;
  return info;
}
