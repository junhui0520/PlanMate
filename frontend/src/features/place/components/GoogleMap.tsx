/*
 * 구글 지도 (해외 여행, PLC-03-01·02). MapView가 provider = GOOGLE일 때 쓴다. 다른 화면은 MapView만 쓴다.
 * Maps JavaScript API 문서 기준: Map(mapDiv, { center, zoom, mapId }) / fitBounds(bounds, padding) /
 * AdvancedMarkerElement(HTML content, Map ID 필요) / event.addListener. 확대 수준(zoom)은 클수록 확대된다.
 *
 * 범위 맞춤·핀 모양·정보창은 카카오 지도와 같다(AGENTS_C.md 3번, MapPins.tsx).
 * 구글 서비스 약관: 구글 지도의 로고·출처 표시를 가리지 않는다(3.2.2(b)), 구글 장소는 구글 지도에만 표시한다(3.2.3(e)).
 */
import { useEffect, useRef, useState } from 'react';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import {
  useGoogleMapScript,
  type GoogleAdvancedMarker,
  type GoogleMap as GoogleMapInstance,
  type GoogleMapsApi,
  type GoogleMapsEventListener,
  type GooglePolyline,
} from '../hooks/useMapScript';
import {
  MAP_LOAD_FAIL_MESSAGE,
  createInfoElement,
  createSegmentLabelElement,
  createPlacePinElement,
  createVisitPinElement,
  dayColor,
  groupVisitPins,
  pinInfoText,
  segmentLines,
  SEGMENT_PENDING_COLOR,
  COMPARE_AFTER_COLOR,
  placePinLabel,
  straightLinesByDay,
  visiblePins,
  visitGroupLabel,
} from './MapPins';
import type { MapPin, MapViewProps, PlacePin, VisitPin } from './MapView';

/*
 * 구글 확대 수준. AGENTS_C.md "1개면 확대 수준 15"를 그대로 쓴다(구글은 숫자가 클수록 확대).
 * 도시 전체 보기는 제안값이라 팀 확인 후 바꾼다.
 */
const GOOGLE_CITY_ZOOM = 12; // 핀이 없을 때 도시 중심 (zoom 속성이 없을 때)
const GOOGLE_SINGLE_PIN_ZOOM = 15; // 핀이 1개일 때
const GOOGLE_FOCUS_ZOOM = 18; // 강조 핀으로 이동할 때(focusHighlighted). 건물이 보이는 정도
const FIT_PADDING = 40; // 핀 2개 이상일 때 여백(px)
const FIT_PADDING_TOP = 64; // 위쪽은 물방울 핀 높이(강조 48)만큼 더 둬서 맨 위 핀 머리가 잘리지 않게
const FIT_RELEASE_MS = 1000; // 범위 맞춤 뒤 'idle'이 오지 않을 때를 대비해 사용자 조작 감지를 다시 켜는 시간
const PIN_ANCHOR_TOP = '-100%'; // 물방울 핀 꼬리 끝(아래 가운데)을 좌표에 맞춘다(카카오 yAnchor 1과 같게, 디자인2)
// 경로선 기호(SVG 경로 글자): 끝 화살표(위쪽 꼭짓점 = 진행 방향), 점선 막대
const ARROW_PATH = 'M -2,2 0,-2 2,2';
const DASH_PATH = 'M 0,-1 0,1';

/*
 * Map ID (Advanced Marker에 필요). 준희님 구글 Cloud 프로젝트의 "PlanMate 지도"(자바스크립트·벡터, 기울기·회전 끔).
 * 키가 아니라 숨길 값이 아니다(구글 문서 예시도 코드에 적음). 팀이 같은 프로젝트를 써서 각자 설정할 것이 없다.
 * 비어 있으면 구글 문서의 시험용 'DEMO_MAP_ID'(운영용 아님)
 */
const PLANMATE_MAP_ID = 'c8713a13aad35e2d5e7cecb6';

type GoogleMapProps = Omit<MapViewProps, 'provider'>;

export function GoogleMap({ mode, center, zoom, pins, segments, selectedDay, highlightedId, focusHighlighted = false, onPinClick, compareLines, loadFailMessage = MAP_LOAD_FAIL_MESSAGE }: GoogleMapProps) {
  const centerLat = center.lat;
  const centerLng = center.lng;
  const [retryKey, setRetryKey] = useState(0);
  const [mapFailed, setMapFailed] = useState(false);
  const script = useGoogleMapScript(retryKey);

  const containerRef = useRef<HTMLDivElement>(null);
  const mapRef = useRef<GoogleMapInstance | null>(null);
  const markersRef = useRef<GoogleAdvancedMarker[]>([]);
  const linesRef = useRef<GooglePolyline[]>([]);
  const infoRef = useRef<GoogleAdvancedMarker | null>(null);
  const userMovedRef = useRef(false);
  const fittingRef = useRef(false);
  const lastDayRef = useRef<number | 'ALL' | null>(null);
  const lastHighlightRef = useRef<number | string | null>(null); // 마지막으로 맞춘 강조 핀
  const onPinClickRef = useRef(onPinClick);
  const lastPickRef = useRef(new Map<string, number>()); // 묶인 핀마다 마지막으로 고른 방문 순서
  const firstViewRef = useRef({ center, zoom });

  useEffect(() => {
    onPinClickRef.current = onPinClick;
  }, [onPinClick]);

  // 1) 지도 만들기 (스크립트가 준비되면 한 번)
  useEffect(() => {
    const container = containerRef.current;
    if (script.status !== 'ready' || !container) return undefined;
    const api = script.maps;
    const first = firstViewRef.current;

    let map: GoogleMapInstance;
    try {
      map = new api.Map(container, {
        center: { lat: first.center.lat, lng: first.center.lng },
        zoom: first.zoom ?? GOOGLE_CITY_ZOOM,
        mapId: PLANMATE_MAP_ID || 'DEMO_MAP_ID',
        disableDefaultUI: true, // 기본 버튼은 끄고
        zoomControl: true, // 확대·축소 버튼(+ / -)만 켠다
        clickableIcons: false, // 구글 지도 자체 장소 아이콘을 눌러도 정보창이 뜨지 않게
      });
    } catch {
      // 지도 객체 만들기 실패는 드물게 한 번뿐이라 여기서 바로 실패 안내로 바꾼다(다시 그리기가 이어지지 않음)
      // oxlint-disable-next-line react/set-state-in-effect
      setMapFailed(true);
      return undefined;
    }

    const markMoved = () => {
      if (!fittingRef.current) userMovedRef.current = true;
    };
    const closeInfo = () => {
      if (infoRef.current) infoRef.current.map = null;
      infoRef.current = null;
    };
    // 지도 'click'은 핀·정보창을 눌렀을 때는 오지 않는다(Map 레퍼런스)
    const listeners: GoogleMapsEventListener[] = [
      api.event.addListener(map, 'dragstart', markMoved),
      api.event.addListener(map, 'zoom_changed', markMoved),
      api.event.addListener(map, 'click', closeInfo),
    ];
    mapRef.current = map;
    lastDayRef.current = null;

    return () => {
      for (const listener of listeners) listener.remove();
      clearDrawings(markersRef, linesRef, infoRef);
      mapRef.current = null;
      container.replaceChildren();
    };
  }, [script]);

  // 2) 핀·직선 그리기, 범위 맞춤
  useEffect(() => {
    const map = mapRef.current;
    if (script.status !== 'ready' || !map) return;
    const api = script.maps;

    clearDrawings(markersRef, linesRef, infoRef);
    const shown = visiblePins(pins, selectedDay);
    const visitPins = shown.filter((pin): pin is VisitPin => pin.kind === 'VISIT');
    const placePins = shown.filter((pin): pin is PlacePin => pin.kind === 'PLACE');

    const openInfo = (pin: MapPin, lat: number, lng: number) => {
      if (infoRef.current) infoRef.current.map = null;
      infoRef.current = new api.AdvancedMarkerElement({
        map,
        position: { lat, lng },
        content: createInfoElement(pinInfoText(pin)),
        zIndex: 30,
      });
    };

    // 구글 Advanced Marker는 안에 버튼을 넣는 것을 지원하지 않아(콘솔 경고), 핀 전체를 누를 수 있게 하고(gmpClickable)
    // gmp-click으로 받는다(레퍼런스: gmp-click은 addEventListener로만, 키보드로도 고를 수 있음)
    for (const group of groupVisitPins(visitPins)) {
      const highlighted = group.visits.some((visit) => visit.id === highlightedId);
      const marker = new api.AdvancedMarkerElement({
        map,
        position: { lat: group.lat, lng: group.lng },
        content: createVisitPinElement(group, highlightedId, null),
        zIndex: highlighted ? 20 : 10,
        gmpClickable: true,
        title: visitGroupLabel(group),
        anchorTop: PIN_ANCHOR_TOP,
      });
      marker.addEventListener('gmp-click', () => {
        // 같은 장소를 여러 번 방문한 핀("1·3")은 누를 때마다 다음 방문을 고른다(1 → 3 → 1 ...)
        const previous = lastPickRef.current.get(group.key);
        const index = previous === undefined ? 0 : (previous + 1) % group.visits.length;
        lastPickRef.current.set(group.key, index);
        const visit = group.visits[index];
        openInfo(visit, group.lat, group.lng);
        onPinClickRef.current?.(visit.id);
      });
      markersRef.current.push(marker);
    }

    for (const pin of placePins) {
      const highlighted = pin.id === highlightedId;
      const marker = new api.AdvancedMarkerElement({
        map,
        position: { lat: pin.lat as number, lng: pin.lng as number },
        content: createPlacePinElement(pin, highlighted, null),
        zIndex: highlighted ? 20 : 10,
        gmpClickable: true,
        title: placePinLabel(pin),
        anchorTop: PIN_ANCHOR_TOP,
      });
      marker.addEventListener('gmp-click', () => {
        openInfo(pin, pin.lat as number, pin.lng as number);
        onPinClickRef.current?.(pin.id);
      });
      markersRef.current.push(marker);
    }

    // EDIT(B 일정): 경로선 (PLC-03-03). 확인 = 일차 색 실선 + 끝 화살표, 미확인·확인 중 = 회색 점선 + 가운데 라벨
    if (mode === 'EDIT') {
      for (const line of segmentLines(segments, visitPins, selectedDay)) {
        // 핀 <-> 길 연결(connector): 일차 색 가는 점선
        const color = line.solid || line.connector ? dayColor(line.day) : SEGMENT_PENDING_COLOR;
        linesRef.current.push(
          new api.Polyline({
            map,
            path: line.path,
            strokeColor: color,
            // 점선은 선을 투명하게 두고 짧은 막대를 반복해 그린다
            strokeOpacity: line.solid ? 0.9 : 0,
            strokeWeight: line.solid ? 4 : 3,
            zIndex: 1,
            clickable: false,
            icons: line.solid
              ? [{ icon: { path: ARROW_PATH, strokeColor: color, strokeOpacity: 1, strokeWeight: 2.5, scale: 1.5 }, offset: '100%' }]
              : line.connector
                ? [{ icon: { path: DASH_PATH, strokeColor: color, strokeOpacity: 0.9, scale: 2 }, offset: '0', repeat: '8px' }]
                : [{ icon: { path: DASH_PATH, strokeColor: color, strokeOpacity: 0.9, scale: 3 }, offset: '0', repeat: '12px' }],
          }),
        );
        if (line.label && line.labelAt) {
          markersRef.current.push(
            new api.AdvancedMarkerElement({
              map,
              position: line.labelAt,
              content: createSegmentLabelElement(line.label),
              zIndex: 5,
              anchorTop: PIN_ANCHOR_TOP,
            }),
          );
        }
      }
    }

    // VIEW(D 공개 화면): 방문 순서대로 직선 연결. 좌표 없는 장소는 건너뜀 (AGENTS_C)
    // AI 추천안 비교 [지도]: 원래 경로 회색 점선 + 추천 경로 파란 실선 (AIT-05-01 v37)
    if (mode === 'VIEW' && compareLines && compareLines.length > 0) {
      for (const line of compareLines) {
        const after = line.kind === 'AFTER';
        const color = after ? COMPARE_AFTER_COLOR : SEGMENT_PENDING_COLOR;
        linesRef.current.push(
          new api.Polyline({
            map,
            path: line.path,
            strokeColor: color,
            // 점선은 선을 투명하게 두고 짧은 막대를 반복해 그린다 (EDIT 미확인 구간과 같은 방법)
            strokeOpacity: after ? 0.9 : 0,
            strokeWeight: after ? 4 : 3,
            zIndex: after ? 2 : 1,
            clickable: false,
            icons: after ? [] : [{ icon: { path: DASH_PATH, strokeColor: color, strokeOpacity: 0.9, scale: 3 }, offset: '0', repeat: '12px' }],
          }),
        );
      }
    } else if (mode === 'VIEW') {
      for (const line of straightLinesByDay(visitPins)) {
        linesRef.current.push(
          new api.Polyline({
            map,
            path: line.path,
            strokeColor: dayColor(line.day),
            strokeOpacity: 0.8,
            strokeWeight: 3,
            zIndex: 1,
            clickable: false, // 눌러도 반응 없는 연결선(기본값은 true)
          }),
        );
      }
    }

    if (lastDayRef.current !== selectedDay) {
      lastDayRef.current = selectedDay;
      userMovedRef.current = false;
    }
    // focusHighlighted일 때 강조 핀이 바뀌면(일정 카드·핀을 누름) 사용자 조작 기록을 지우고 그 핀으로 다시 맞춘다
    if (focusHighlighted && lastHighlightRef.current !== (highlightedId ?? null)) {
      lastHighlightRef.current = highlightedId ?? null;
      userMovedRef.current = false;
    }
    if (!userMovedRef.current) {
      // focusHighlighted이고 강조 핀이 보이는 핀 중에 있으면 그 장소로 이동·확대(건물이 보이게 가깝게 확대), 아니면 보이는 핀 전체에 맞춘다.
      // 범위만 그 핀에 맞추고, 다른 핀·경로선은 그대로 그린다
      const focused = !focusHighlighted || highlightedId == null ? undefined : shown.find((pin) => pin.id === highlightedId && pin.lat !== null && pin.lng !== null);
      if (focused) {
        fitToPins(api, map, [focused], { lat: centerLat, lng: centerLng }, zoom, fittingRef, GOOGLE_FOCUS_ZOOM);
      } else {
        fitToPins(api, map, shown, { lat: centerLat, lng: centerLng }, zoom, fittingRef);
      }
    }
  }, [script, pins, segments, compareLines, selectedDay, highlightedId, focusHighlighted, mode, centerLat, centerLng, zoom]);

  const retry = () => {
    setMapFailed(false);
    setRetryKey((key) => key + 1);
  };

  return (
    <div className="map-view__frame">
      <div ref={containerRef} className="map-view__canvas" />
      {(script.status === 'error' || mapFailed) && (
        <div className="map-view__status">
          <EmptyState
            message={loadFailMessage}
            action={
              <Button variant="secondary" onClick={retry}>
                다시 시도
              </Button>
            }
          />
        </div>
      )}
      {script.status === 'loading' && !mapFailed && (
        <div className="map-view__status">
          <EmptyState message="지도를 불러오는 중..." />
        </div>
      )}
    </div>
  );
}

// 그려 둔 핀·선·정보창을 모두 지운다
function clearDrawings(
  markersRef: { current: GoogleAdvancedMarker[] },
  linesRef: { current: GooglePolyline[] },
  infoRef: { current: GoogleAdvancedMarker | null },
) {
  for (const marker of markersRef.current) marker.map = null;
  for (const line of linesRef.current) line.setMap(null);
  if (infoRef.current) infoRef.current.map = null;
  markersRef.current = [];
  linesRef.current = [];
  infoRef.current = null;
}

// 보이는 핀에 맞춰 범위를 맞춘다. 좌표가 모두 같으면 1개로 본다
function fitToPins(
  api: GoogleMapsApi,
  map: GoogleMapInstance,
  shown: MapPin[],
  center: { lat: number; lng: number },
  zoom: number | undefined,
  fittingRef: { current: boolean },
  singleZoom: number = GOOGLE_SINGLE_PIN_ZOOM, // 핀이 1개일 때 확대
) {
  const unique = new Map<string, { lat: number; lng: number }>();
  for (const pin of shown) {
    const lat = pin.lat as number;
    const lng = pin.lng as number;
    unique.set(`${lat},${lng}`, { lat, lng });
  }
  const points = [...unique.values()];

  // fitBounds는 부드럽게 움직일 수 있어서(문서), 움직임이 끝나는 'idle'까지 사용자 조작으로 세지 않는다
  fittingRef.current = true;
  const release = () => {
    fittingRef.current = false;
  };
  api.event.addListenerOnce(map, 'idle', release);
  window.setTimeout(release, FIT_RELEASE_MS);

  if (points.length >= 2) {
    const bounds = new api.LatLngBounds();
    for (const point of points) bounds.extend(point);
    map.fitBounds(bounds, { top: FIT_PADDING_TOP, right: FIT_PADDING, bottom: FIT_PADDING, left: FIT_PADDING });
  } else if (points.length === 1) {
    map.setZoom(singleZoom);
    map.setCenter(points[0]);
  } else {
    map.setZoom(zoom ?? GOOGLE_CITY_ZOOM);
    map.setCenter(center);
  }
}
