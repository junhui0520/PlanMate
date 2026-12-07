/*
 * 방문 순서 핀·목록 선택 연동 (PLC-03-02). 지도 제공자와 상관없는 부분만 모았다.
 * - 어떤 핀을 보일지, 같은 장소 묶기, 정보창 문구, 핀 모양(HTML 요소) 만들기
 * - 핀 번호는 넘겨받은 order 그대로(다시 계산하지 않음). 핀 표시·클릭만으로는 아무것도 저장하지 않는다
 * - 장소명은 textContent로만 넣는다(HTML로 해석하지 않음)
 */
import { formatTime } from '../../../shared/utils/date';
import type { MapPin, MapSegment, PlacePin, PlacePinMark, VisitPin } from './MapView';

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
  return wrapDrop(pinEl, dayColor(group.day), highlighted);
}

/**
 * 물방울 모양 핀 (디자인2 B-03·B-06): 동그라미 아래에 뾰족한 꼬리를 붙인다. 꼬리 끝이 좌표 자리
 * (구글은 기본 앵커 = 아래 가운데, 카카오는 yAnchor 1). 색은 지금 그대로(일차 색·흰 원, 12/07 하영 결정)
 */
function wrapDrop(bubble: HTMLElement, tailColor: string, highlighted: boolean): HTMLElement {
  const drop = document.createElement('div');
  drop.className = highlighted ? 'map-pin-drop map-pin-drop--highlighted' : 'map-pin-drop';
  drop.style.setProperty('--map-pin-tail', tailColor);
  const tail = document.createElement('span');
  tail.className = 'map-pin-drop__tail';
  tail.setAttribute('aria-hidden', 'true');
  drop.append(bubble, tail);
  return drop;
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
  return wrapDrop(pinEl, 'var(--color-bg)', highlighted);
}

/** 정보창 요소 (핀 위에 뜨는 말풍선) */
export function createInfoElement(text: string): HTMLElement {
  const info = document.createElement('div');
  info.className = 'map-info';
  info.textContent = text;
  return info;
}

// ===== 경로선 (PLC-03-03, EDIT 모드) =====

/** 미확인·경로 확인 중 구간의 점선 색 (회색). 실제 경로처럼 보이지 않게 일차 색을 쓰지 않는다 */
export const SEGMENT_PENDING_COLOR = '#9e9e9e';
/** AI 추천안 비교 [지도]의 추천 경로 파란 실선 (variables.css --color-accent와 같은 값. 지도 그림이라 글자 색 값으로 넘긴다) */
export const COMPARE_AFTER_COLOR = '#45aeff';
/** 기능정의서 PLC-03-03 라벨 문구 */
export const SEGMENT_LABEL_UNCONFIRMED = '경로 미확인';
export const SEGMENT_LABEL_LOADING = '경로 확인 중...';
/** 경로선 한 구간에 그릴 좌표 최대 개수. 넘으면 모양이 크게 안 바뀌게 고르게 줄인다(처음·끝 점은 남김) */
export const MAX_SEGMENT_POINTS = 300;

/** 지도에 그릴 선 하나 */
export interface SegmentLine {
  day: number;
  solid: boolean; // true = 실제로 조회한 경로(일차 색 실선 + 끝 화살표), false = 회색 점선
  connector?: boolean; // true = 핀과 경로 시작·끝(길 위)을 잇는 짧은 선. 실제 경로가 아니라 일차 색 가는 점선, 화살표 없음
  path: { lat: number; lng: number }[];
  label: string | null; // 점선 가운데 라벨 ("경로 미확인" / "경로 확인 중...")
  labelAt: { lat: number; lng: number } | null;
}

/**
 * 구간 목록 -> 그릴 선 (PLC-03-03).
 * - 고른 일차의 구간만, 출발·도착 핀이 지도에 있을 때만 그린다(좌표 없는 장소의 구간은 뺀다)
 * - 확인 + 경로 좌표 2개 이상: 실제 경로 실선. 경로 좌표는 길 위에서 시작·끝나므로
 *   출발 핀 -> 경로 시작, 경로 끝 -> 도착 핀은 가는 점선(connector)으로 따로 잇는다(실제 경로처럼 보이지 않게)
 * - 미확인·경로 확인 중: 두 핀을 잇는 점선 + 가운데 라벨 (조회하지 않은 구간을 실제 경로처럼 그리지 않음)
 * - 확인인데 경로 좌표가 없으면: 라벨 없는 점선 (실선은 실제 경로 좌표가 있을 때만)
 * - 출발·도착이 같은 자리면 그리지 않는다
 */
export function segmentLines(
  segments: MapSegment[] | undefined,
  visitPins: VisitPin[],
  selectedDay: number | 'ALL',
): SegmentLine[] {
  if (!segments || segments.length === 0) return [];
  const byId = new Map<string, { lat: number; lng: number }>();
  for (const pin of visitPins) {
    if (pin.lat !== null && pin.lng !== null) byId.set(String(pin.id), { lat: pin.lat, lng: pin.lng });
  }
  const lines: SegmentLine[] = [];
  for (const segment of segments) {
    if (selectedDay !== 'ALL' && segment.day !== selectedDay) continue;
    const from = byId.get(String(segment.fromId));
    const to = byId.get(String(segment.toId));
    if (!from || !to) continue;
    if (from.lat === to.lat && from.lng === to.lng) continue;

    const routePath = (segment.path ?? []).filter(
      (point) => Array.isArray(point) && Number.isFinite(point[0]) && Number.isFinite(point[1]),
    );
    if (segment.status === 'CONFIRMED' && routePath.length >= 2) {
      const route = thinPath(routePath).map(([lat, lng]) => ({ lat, lng }));
      lines.push({ day: segment.day, solid: true, path: route, label: null, labelAt: null });
      const start = route[0];
      const end = route[route.length - 1];
      for (const [a, b] of [[from, start], [end, to]] as const) {
        if (a.lat !== b.lat || a.lng !== b.lng) {
          lines.push({ day: segment.day, solid: false, connector: true, path: [a, b], label: null, labelAt: null });
        }
      }
      continue;
    }
    const label =
      segment.status === 'LOADING'
        ? SEGMENT_LABEL_LOADING
        : segment.status === 'UNCONFIRMED'
          ? SEGMENT_LABEL_UNCONFIRMED
          : null;
    lines.push({
      day: segment.day,
      solid: false,
      path: [from, to],
      label,
      labelAt: label ? { lat: (from.lat + to.lat) / 2, lng: (from.lng + to.lng) / 2 } : null,
    });
  }
  return lines;
}

/** 좌표가 너무 많으면 고르게 골라 줄인다(처음·끝 점은 꼭 남김) */
export function thinPath(points: [number, number][], max = MAX_SEGMENT_POINTS): [number, number][] {
  if (points.length <= max) return points;
  const step = (points.length - 1) / (max - 1);
  const thinned: [number, number][] = [];
  for (let i = 0; i < max - 1; i += 1) thinned.push(points[Math.round(i * step)]);
  thinned.push(points[points.length - 1]);
  return thinned;
}

/** 점선 가운데 라벨 (글자만, 누를 수 없음) */
export function createSegmentLabelElement(text: string): HTMLElement {
  const label = document.createElement('div');
  label.className = 'map-segment-label';
  label.textContent = text;
  return label;
}

