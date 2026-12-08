/*
 * 카카오 지도 (국내 여행, PLC-03-01·02). MapView가 provider = KAKAO일 때 쓴다. 다른 화면은 MapView만 쓴다.
 * 카카오맵 Web API 레퍼런스 기준: Map(center, level) / setBounds(bounds, 여백) / CustomOverlay(content, clickable) /
 * Polyline / ZoomControl / event.addListener / relayout. 확대 수준(level)은 1~14이고 작을수록 확대된다.
 *
 * 범위 맞춤 (AGENTS_C.md 3번)
 * - 핀 2개 이상: 전체가 보이게(여백 40px) / 1개: 그 핀 중심으로 확대 / 0개: 도시 중심
 * - 같은 날짜 안에서 사용자가 지도를 움직였으면(드래그·확대) 자동 맞춤을 하지 않는다. 날짜를 바꾸면 다시 맞춘다
 */
import { useEffect, useRef, useState } from 'react';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import {
  useKakaoMapScript,
  type KakaoCustomOverlay,
  type KakaoMap as KakaoMapInstance,
  type KakaoMapsNamespace,
  type KakaoPolyline,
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
  straightLinesByDay,
  visiblePins,
} from './MapPins';
import type { MapPin, MapViewProps, PlacePin, VisitPin } from './MapView';

/*
 * 카카오 확대 수준 (제안값). AGENTS_C.md의 "1개면 확대 수준 15"는 숫자가 클수록 확대되는 방식의 값이라
 * 1~14·작을수록 확대인 카카오 레벨에 그대로 쓸 수 없어 따로 정했다. 팀 확인 후 바꾼다.
 */
const KAKAO_CITY_LEVEL = 7; // 핀이 없을 때 도시 중심 (zoom 속성이 없을 때)
const KAKAO_SINGLE_PIN_LEVEL = 3; // 핀이 1개일 때 (카카오 기본값과 같음)
const KAKAO_FOCUS_LEVEL = 2; // 강조 핀으로 이동할 때(focusHighlighted). 건물이 보이는 정도
const FIT_PADDING = 40; // 핀 2개 이상일 때 여백(px)
const FIT_PADDING_TOP = 64; // 위쪽은 물방울 핀 높이(강조 48)만큼 더 둬서 맨 위 핀 머리가 잘리지 않게

type KakaoMapProps = Omit<MapViewProps, 'provider'>;

export function KakaoMap({ mode, center, zoom, pins, segments, selectedDay, highlightedId, focusHighlighted = false, onPinClick, compareLines, loadFailMessage = MAP_LOAD_FAIL_MESSAGE }: KakaoMapProps) {
  // 화면이 center를 매번 새 객체로 넘겨도 값이 같으면 다시 그리지 않게 숫자로 꺼내 둔다
  const centerLat = center.lat;
  const centerLng = center.lng;
  const [retryKey, setRetryKey] = useState(0);
  const [mapFailed, setMapFailed] = useState(false);
  const script = useKakaoMapScript(retryKey);

  const containerRef = useRef<HTMLDivElement>(null);
  const mapRef = useRef<KakaoMapInstance | null>(null);
  const overlaysRef = useRef<KakaoCustomOverlay[]>([]);
  const linesRef = useRef<KakaoPolyline[]>([]);
  const infoRef = useRef<KakaoCustomOverlay | null>(null);
  const userMovedRef = useRef(false); // 같은 날짜 안에서 사용자가 지도를 움직였는지
  const fittingRef = useRef(false); // 코드가 범위를 맞추는 중(사용자 조작으로 세지 않음)
  const lastDayRef = useRef<number | 'ALL' | null>(null);
  const lastHighlightRef = useRef<number | string | null>(null); // 마지막으로 맞춘 강조 핀
  const onPinClickRef = useRef(onPinClick);
  const firstViewRef = useRef({ center, zoom }); // 지도를 처음 만들 때만 쓰는 값

  useEffect(() => {
    onPinClickRef.current = onPinClick;
  }, [onPinClick]);

  // 1) 지도 만들기 (스크립트가 준비되면 한 번)
  useEffect(() => {
    const container = containerRef.current;
    if (script.status !== 'ready' || !container) return undefined;
    const maps = script.maps;
    const first = firstViewRef.current;

    let map: KakaoMapInstance;
    try {
      map = new maps.Map(container, {
        center: new maps.LatLng(first.center.lat, first.center.lng),
        level: first.zoom ?? KAKAO_CITY_LEVEL,
      });
    } catch {
      // 지도 객체 만들기 실패는 드물게 한 번뿐이라 여기서 바로 실패 안내로 바꾼다(다시 그리기가 이어지지 않음)
      // oxlint-disable-next-line react/set-state-in-effect
      setMapFailed(true);
      return undefined;
    }
    map.addControl(new maps.ZoomControl(), maps.ControlPosition.RIGHT); // 확대·축소 버튼(+ / -)

    const markMoved = () => {
      if (!fittingRef.current) userMovedRef.current = true;
    };
    const closeInfo = () => {
      infoRef.current?.setMap(null);
      infoRef.current = null;
    };
    maps.event.addListener(map, 'dragstart', markMoved);
    maps.event.addListener(map, 'zoom_start', markMoved);
    maps.event.addListener(map, 'click', closeInfo);
    mapRef.current = map;
    lastDayRef.current = null; // 새 지도는 처음 한 번 범위를 맞춘다

    // 지도 자리 크기가 바뀌면 다시 맞추고, 중심은 유지한다 (창 크기 변경은 카카오가 자동 처리)
    const observer =
      typeof ResizeObserver === 'undefined'
        ? null
        : new ResizeObserver(() => {
            const keep = map.getCenter();
            map.relayout();
            map.setCenter(keep);
          });
    observer?.observe(container);

    return () => {
      observer?.disconnect();
      maps.event.removeListener(map, 'dragstart', markMoved);
      maps.event.removeListener(map, 'zoom_start', markMoved);
      maps.event.removeListener(map, 'click', closeInfo);
      clearDrawings(overlaysRef, linesRef, infoRef);
      mapRef.current = null;
      container.replaceChildren(); // 다시 만들 때 지도가 두 겹으로 생기지 않게
    };
  }, [script]);

  // 2) 핀·직선 그리기, 범위 맞춤
  useEffect(() => {
    const map = mapRef.current;
    if (script.status !== 'ready' || !map) return;
    const maps = script.maps;

    clearDrawings(overlaysRef, linesRef, infoRef);
    const shown = visiblePins(pins, selectedDay);
    const visitPins = shown.filter((pin): pin is VisitPin => pin.kind === 'VISIT');
    const placePins = shown.filter((pin): pin is PlacePin => pin.kind === 'PLACE');

    const openInfo = (pin: MapPin, lat: number, lng: number) => {
      infoRef.current?.setMap(null);
      infoRef.current = new maps.CustomOverlay({
        map,
        content: createInfoElement(pinInfoText(pin)),
        position: new maps.LatLng(lat, lng),
        yAnchor: 1,
        zIndex: 30,
        clickable: true,
      });
    };

    for (const group of groupVisitPins(visitPins)) {
      const highlighted = group.visits.some((visit) => visit.id === highlightedId);
      const content = createVisitPinElement(group, highlightedId, (visit) => {
        openInfo(visit, group.lat, group.lng);
        onPinClickRef.current?.(visit.id);
      });
      overlaysRef.current.push(
        new maps.CustomOverlay({
          map,
          content,
          position: new maps.LatLng(group.lat, group.lng),
          zIndex: highlighted ? 20 : 10,
          clickable: true,
          yAnchor: 1, // 물방울 핀 꼬리 끝이 좌표 자리 (디자인2)
        }),
      );
    }

    for (const pin of placePins) {
      const highlighted = pin.id === highlightedId;
      const content = createPlacePinElement(pin, highlighted, (selected) => {
        openInfo(selected, selected.lat as number, selected.lng as number);
        onPinClickRef.current?.(selected.id);
      });
      overlaysRef.current.push(
        new maps.CustomOverlay({
          map,
          content,
          position: new maps.LatLng(pin.lat as number, pin.lng as number),
          zIndex: highlighted ? 20 : 10,
          clickable: true,
          yAnchor: 1, // 물방울 핀 꼬리 끝이 좌표 자리 (디자인2)
        }),
      );
    }

    // EDIT(B 일정): 경로선 (PLC-03-03). 확인 = 일차 색 실선 + 끝 화살표, 미확인·확인 중 = 회색 점선 + 가운데 라벨
    if (mode === 'EDIT') {
      for (const line of segmentLines(segments, visitPins, selectedDay)) {
        linesRef.current.push(
          new maps.Polyline({
            map,
            path: line.path.map((point) => new maps.LatLng(point.lat, point.lng)),
            // 핀 <-> 길 연결(connector): 일차 색 가는 점선
            strokeWeight: line.solid ? 4 : line.connector ? 2 : 3,
            strokeColor: line.solid || line.connector ? dayColor(line.day) : SEGMENT_PENDING_COLOR,
            strokeOpacity: 0.9,
            strokeStyle: line.solid ? 'solid' : line.connector ? 'shortdot' : 'shortdash',
            endArrow: line.solid, // 진행 방향 화살표
            zIndex: 1,
          }),
        );
        if (line.label && line.labelAt) {
          overlaysRef.current.push(
            new maps.CustomOverlay({
              map,
              content: createSegmentLabelElement(line.label),
              position: new maps.LatLng(line.labelAt.lat, line.labelAt.lng),
              yAnchor: 0.5,
              zIndex: 5,
              clickable: false,
            }),
          );
        }
      }
    }

    // VIEW(D 공개 화면): 경로 조회 없이 방문 순서대로 직선 연결. 좌표 없는 장소는 건너뜀 (AGENTS_C)
    // AI 추천안 비교 [지도]: 원래 경로 회색 점선 + 추천 경로 파란 실선 (AIT-05-01 v37)
    if (mode === 'VIEW' && compareLines && compareLines.length > 0) {
      for (const line of compareLines) {
        const after = line.kind === 'AFTER';
        linesRef.current.push(
          new maps.Polyline({
            map,
            path: line.path.map((point) => new maps.LatLng(point.lat, point.lng)),
            strokeWeight: after ? 4 : 3,
            strokeColor: after ? COMPARE_AFTER_COLOR : SEGMENT_PENDING_COLOR,
            strokeOpacity: 0.9,
            strokeStyle: after ? 'solid' : 'shortdash',
            zIndex: after ? 2 : 1,
          }),
        );
      }
    } else if (mode === 'VIEW') {
      for (const line of straightLinesByDay(visitPins)) {
        linesRef.current.push(
          new maps.Polyline({
            map,
            path: line.path.map((point) => new maps.LatLng(point.lat, point.lng)),
            strokeWeight: 3,
            strokeColor: dayColor(line.day),
            strokeOpacity: 0.8,
            strokeStyle: 'solid',
            zIndex: 1,
          }),
        );
      }
    }

    // 날짜가 바뀌면 사용자 조작 기록을 지우고 다시 맞춘다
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
        fitToPins(maps, map, [focused], { lat: centerLat, lng: centerLng }, zoom, fittingRef, KAKAO_FOCUS_LEVEL);
      } else {
        fitToPins(maps, map, shown, { lat: centerLat, lng: centerLng }, zoom, fittingRef);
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
  overlaysRef: { current: KakaoCustomOverlay[] },
  linesRef: { current: KakaoPolyline[] },
  infoRef: { current: KakaoCustomOverlay | null },
) {
  for (const overlay of overlaysRef.current) overlay.setMap(null);
  for (const line of linesRef.current) line.setMap(null);
  infoRef.current?.setMap(null);
  overlaysRef.current = [];
  linesRef.current = [];
  infoRef.current = null;
}

// 보이는 핀에 맞춰 범위를 맞춘다. 좌표가 모두 같으면 1개로 본다
function fitToPins(
  maps: KakaoMapsNamespace,
  map: KakaoMapInstance,
  shown: MapPin[],
  center: { lat: number; lng: number },
  zoom: number | undefined,
  fittingRef: { current: boolean },
  singleLevel: number = KAKAO_SINGLE_PIN_LEVEL, // 핀이 1개일 때 확대 단계
) {
  const unique = new Map<string, { lat: number; lng: number }>();
  for (const pin of shown) {
    const lat = pin.lat as number;
    const lng = pin.lng as number;
    unique.set(`${lat},${lng}`, { lat, lng });
  }
  const points = [...unique.values()];

  fittingRef.current = true;
  try {
    if (points.length >= 2) {
      const bounds = new maps.LatLngBounds();
      for (const point of points) bounds.extend(new maps.LatLng(point.lat, point.lng));
      map.setBounds(bounds, FIT_PADDING_TOP, FIT_PADDING, FIT_PADDING, FIT_PADDING); // 위·오른쪽·아래·왼쪽
    } else if (points.length === 1) {
      map.setLevel(singleLevel);
      map.setCenter(new maps.LatLng(points[0].lat, points[0].lng));
    } else {
      map.setLevel(zoom ?? KAKAO_CITY_LEVEL);
      map.setCenter(new maps.LatLng(center.lat, center.lng));
    }
  } finally {
    // 범위 맞춤으로 생긴 확대 이벤트를 사용자 조작으로 세지 않도록, 이번 차례가 끝난 뒤 푼다
    window.setTimeout(() => {
      fittingRef.current = false;
    }, 0);
  }
}
