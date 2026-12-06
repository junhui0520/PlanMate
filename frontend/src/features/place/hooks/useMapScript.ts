/*
 * 지도 스크립트 불러오기 (PLC-03-01: 제공자 지도 스크립트를 한 번만 불러옴, 이미 불러왔으면 재사용).
 *
 * 카카오 (카카오맵 Web API 문서 기준)
 * - 주소: //dapi.kakao.com/v2/maps/sdk.js?appkey=JavaScript 키
 * - 화면이 뜬 뒤에 넣는 스크립트는 autoload=false로 불러오고 kakao.maps.load(callback)에서 지도를 만든다
 * - 키는 frontend/.env.local의 VITE_KAKAO_MAP_JS_KEY. 카카오 앱의 [플랫폼 키] > [JavaScript 키] > [JavaScript SDK 도메인]에
 *   등록한 주소(예: http://localhost:5173)에서만 지도가 뜬다
 *
 * 구글은 아래 '구글' 부분 참고.
 */
import { useEffect, useMemo, useState } from 'react';

// ===== 카카오 지도 API 중 이 부품이 쓰는 부분의 타입 (카카오맵 Web API 레퍼런스) =====

export interface KakaoLatLng {
  getLat(): number;
  getLng(): number;
}

export interface KakaoLatLngBounds {
  extend(latlng: KakaoLatLng): void;
}

export interface KakaoMap {
  setCenter(latlng: KakaoLatLng): void;
  getCenter(): KakaoLatLng;
  setLevel(level: number): void;
  getLevel(): number;
  setBounds(bounds: KakaoLatLngBounds, top?: number, right?: number, bottom?: number, left?: number): void;
  relayout(): void;
  addControl(control: unknown, position: unknown): void;
}

export interface KakaoCustomOverlay {
  setMap(map: KakaoMap | null): void;
  setZIndex(zIndex: number): void;
}

export interface KakaoPolyline {
  setMap(map: KakaoMap | null): void;
}

export interface KakaoMapsNamespace {
  load(callback: () => void): void;
  Map: new (container: HTMLElement, options: { center: KakaoLatLng; level?: number }) => KakaoMap;
  LatLng: new (latitude: number, longitude: number) => KakaoLatLng;
  LatLngBounds: new () => KakaoLatLngBounds;
  CustomOverlay: new (options: {
    map?: KakaoMap;
    content: HTMLElement;
    position: KakaoLatLng;
    xAnchor?: number;
    yAnchor?: number;
    zIndex?: number;
    clickable?: boolean;
  }) => KakaoCustomOverlay;
  Polyline: new (options: {
    map?: KakaoMap;
    path: KakaoLatLng[];
    strokeWeight?: number;
    strokeColor?: string;
    strokeOpacity?: number;
    strokeStyle?: string;
    endArrow?: boolean;
    zIndex?: number;
  }) => KakaoPolyline;
  ZoomControl: new () => unknown;
  ControlPosition: { RIGHT: unknown };
  event: {
    addListener(target: unknown, type: string, handler: () => void): void;
    removeListener(target: unknown, type: string, handler: () => void): void;
  };
}

declare global {
  interface Window {
    kakao?: { maps: KakaoMapsNamespace };
  }
}

// ===== 불러오기 =====

const KAKAO_SDK_URL = 'https://dapi.kakao.com/v2/maps/sdk.js';
const KAKAO_SCRIPT_ID = 'pm-kakao-map-sdk';

let kakaoLoading: Promise<KakaoMapsNamespace> | null = null;

/** 카카오 지도 스크립트를 한 번만 불러온다. 실패하면 다음 시도 때 다시 불러온다 */
export function loadKakaoMaps(appKey: string): Promise<KakaoMapsNamespace> {
  const loaded = window.kakao?.maps;
  if (loaded && typeof loaded.Map === 'function') {
    return Promise.resolve(loaded);
  }
  if (kakaoLoading) {
    return kakaoLoading;
  }
  kakaoLoading = new Promise<KakaoMapsNamespace>((resolve, reject) => {
    const script = document.createElement('script');
    script.id = KAKAO_SCRIPT_ID;
    script.src = `${KAKAO_SDK_URL}?appkey=${encodeURIComponent(appKey)}&autoload=false`;
    script.async = true;
    script.onload = () => {
      const maps = window.kakao?.maps;
      if (!maps) {
        reject(new Error('KAKAO_SDK_EMPTY'));
        return;
      }
      maps.load(() => resolve(maps));
    };
    script.onerror = () => reject(new Error('KAKAO_SDK_LOAD_FAILED'));
    document.head.appendChild(script);
  }).catch((error: unknown) => {
    // 실패한 스크립트는 지워서 [다시 시도] 때 새로 불러오게 한다
    document.getElementById(KAKAO_SCRIPT_ID)?.remove();
    kakaoLoading = null;
    throw error;
  });
  return kakaoLoading;
}

export type MapScriptState<T> = { status: 'loading' } | { status: 'ready'; maps: T } | { status: 'error' };

// 키를 읽어 스크립트를 불러오고 상태를 돌려주는 공통 부분 (카카오·구글)
function useMapLoader<T>(
  rawKey: string | undefined,
  keyName: string,
  load: (key: string) => Promise<T>,
  retryKey: number,
): MapScriptState<T> {
  const appKey = (rawKey ?? '').trim();
  // 시도(retryKey)마다 받은 결과. maps가 null이면 실패
  const [loaded, setLoaded] = useState<{ attempt: number; maps: T | null } | null>(null);

  useEffect(() => {
    if (appKey === '') {
      console.warn(`지도 키가 없어요. frontend/.env.local에 ${keyName} 확인`);
      return;
    }
    let active = true;
    load(appKey)
      .then((maps) => {
        if (active) setLoaded({ attempt: retryKey, maps });
      })
      .catch(() => {
        if (active) setLoaded({ attempt: retryKey, maps: null });
      });
    return () => {
      active = false;
    };
  }, [appKey, keyName, load, retryKey]);

  // 상태는 따로 저장하지 않고 계산한다. 결과가 같으면 같은 객체를 돌려줘야 지도를 다시 만들지 않는다
  return useMemo<MapScriptState<T>>(() => {
    if (appKey === '') return { status: 'error' };
    if (!loaded || loaded.attempt !== retryKey) return { status: 'loading' }; // [다시 시도] 직후 포함
    return loaded.maps === null ? { status: 'error' } : { status: 'ready', maps: loaded.maps };
  }, [appKey, loaded, retryKey]);
}

/**
 * 카카오 지도 스크립트 상태. retryKey를 바꾸면 다시 시도한다.
 * 키가 없으면 바로 실패.
 */
export function useKakaoMapScript(retryKey: number): MapScriptState<KakaoMapsNamespace> {
  return useMapLoader(import.meta.env.VITE_KAKAO_MAP_JS_KEY, 'VITE_KAKAO_MAP_JS_KEY', loadKakaoMaps, retryKey);
}

// ===== 구글 (Maps JavaScript API 문서 기준) =====
/*
 * - 불러오기: "Load the Maps JavaScript API"의 직접 스크립트 방식
 *   https://maps.googleapis.com/maps/api/js?key=...&loading=async&callback=함수&v=weekly&language=ko&libraries=marker
 *   스크립트가 다 불러와지면 google.maps.importLibrary를 쓸 수 있다. 여러 라이브러리는 Promise.all로 함께 요청
 * - 지도: Map(mapDiv, opts) / fitBounds(bounds, padding) / setCenter / setZoom / getCenter (Map 레퍼런스)
 * - 핀: AdvancedMarkerElement({ map, position, content, zIndex, gmpClickable, title, anchorTop }) (Advanced Markers 레퍼런스)
 *   클릭은 gmp-click(addEventListener로만). 안에 포커스 받는 요소(버튼)는 지원하지 않는다(실제 콘솔 경고)
 *   Map ID가 필요하다(DEMO_MAP_ID 사용 가능). 기준점 기본값은 아래 가운데(anchorLeft -50%, anchorTop -100%)
 * - 선: Polyline({ map, path, strokeColor, strokeOpacity, strokeWeight, zIndex, clickable }), setMap(null)로 지움 (Polygons 레퍼런스)
 * - 범위: LatLngBounds().extend(점) (Coordinates 레퍼런스, "core" 라이브러리)
 * - 이벤트: event.addListener → MapsEventListener.remove() (Event system 레퍼런스, "core" 라이브러리)
 * 확인 필요: 핀 지우기(marker.map = null). 레퍼런스에는 map이 "표시할 지도"라고만 되어 있다
 */

export interface GoogleLatLngLiteral {
  lat: number;
  lng: number;
}

export interface GoogleMapsEventListener {
  remove(): void;
}

export interface GoogleMap {
  setCenter(latlng: GoogleLatLngLiteral): void;
  getCenter(): { lat(): number; lng(): number } | undefined;
  setZoom(zoom: number): void;
  fitBounds(bounds: GoogleLatLngBounds, padding?: number | { top: number; right: number; bottom: number; left: number }): void; // 여백: 숫자 하나 또는 쪽별(Padding)
}

export interface GoogleLatLngBounds {
  extend(point: GoogleLatLngLiteral): GoogleLatLngBounds;
}

export interface GoogleAdvancedMarker {
  map: GoogleMap | null;
  zIndex: number | null;
  addEventListener(type: 'gmp-click', listener: () => void): void;
}

/**
 * 선 위에 반복해서 그리는 기호 (Polyline icons). 점선(선은 투명 + 짧은 막대 반복)과 진행 방향 화살표에 쓴다.
 * path는 SVG 경로 글자. 기호의 위쪽(-y)이 선의 진행 방향을 향한다
 */
export interface GoogleIconSequence {
  icon: {
    path: string;
    strokeColor?: string;
    strokeOpacity?: number;
    strokeWeight?: number;
    scale?: number;
  };
  offset?: string;
  repeat?: string;
}

export interface GooglePolyline {
  setMap(map: GoogleMap | null): void;
}

export interface GoogleMapsApi {
  Map: (new (
    mapDiv: HTMLElement,
    opts: {
      center: GoogleLatLngLiteral;
      zoom: number;
      mapId: string;
      disableDefaultUI?: boolean;
      zoomControl?: boolean;
      clickableIcons?: boolean;
    },
  ) => GoogleMap) & { DEMO_MAP_ID: string };
  AdvancedMarkerElement: new (options: {
    map?: GoogleMap;
    position: GoogleLatLngLiteral;
    content?: HTMLElement;
    zIndex?: number;
    gmpClickable?: boolean;
    title?: string;
    anchorLeft?: string;
    anchorTop?: string;
  }) => GoogleAdvancedMarker;
  LatLngBounds: new () => GoogleLatLngBounds;
  Polyline: new (options: {
    map?: GoogleMap;
    path: GoogleLatLngLiteral[];
    strokeColor?: string;
    strokeOpacity?: number;
    strokeWeight?: number;
    zIndex?: number;
    clickable?: boolean;
    icons?: GoogleIconSequence[];
  }) => GooglePolyline;
  event: {
    addListener(instance: object, eventName: string, handler: () => void): GoogleMapsEventListener;
    addListenerOnce(instance: object, eventName: string, handler: () => void): GoogleMapsEventListener;
  };
}

interface GoogleMapsGlobal {
  importLibrary(name: string): Promise<Record<string, unknown>>;
}

declare global {
  interface Window {
    google?: { maps: GoogleMapsGlobal };
    __pmGoogleMapsReady?: () => void;
  }
}

const GOOGLE_SDK_URL = 'https://maps.googleapis.com/maps/api/js';
const GOOGLE_SCRIPT_ID = 'pm-google-map-sdk';
const GOOGLE_CALLBACK = '__pmGoogleMapsReady';

let googleLoading: Promise<GoogleMapsApi> | null = null;

// 필요한 라이브러리(maps·marker·core)를 함께 요청해서 이 부품이 쓰는 것만 모은다
async function collectGoogleApi(maps: GoogleMapsGlobal): Promise<GoogleMapsApi> {
  const [mapsLib, markerLib, coreLib] = await Promise.all([
    maps.importLibrary('maps'),
    maps.importLibrary('marker'),
    maps.importLibrary('core'),
  ]);
  return {
    Map: mapsLib.Map as GoogleMapsApi['Map'],
    Polyline: mapsLib.Polyline as GoogleMapsApi['Polyline'],
    AdvancedMarkerElement: markerLib.AdvancedMarkerElement as GoogleMapsApi['AdvancedMarkerElement'],
    LatLngBounds: coreLib.LatLngBounds as GoogleMapsApi['LatLngBounds'],
    event: coreLib.event as GoogleMapsApi['event'],
  };
}

/** 구글 지도 스크립트를 한 번만 불러온다. 실패하면 다음 시도 때 다시 불러온다 */
export function loadGoogleMaps(apiKey: string): Promise<GoogleMapsApi> {
  const loaded = window.google?.maps;
  if (loaded && typeof loaded.importLibrary === 'function') {
    return collectGoogleApi(loaded);
  }
  if (googleLoading) {
    return googleLoading;
  }
  googleLoading = new Promise<GoogleMapsGlobal>((resolve, reject) => {
    window[GOOGLE_CALLBACK] = () => {
      const maps = window.google?.maps;
      if (maps && typeof maps.importLibrary === 'function') {
        resolve(maps);
      } else {
        reject(new Error('GOOGLE_SDK_EMPTY'));
      }
    };
    const params = new URLSearchParams({
      key: apiKey,
      loading: 'async',
      callback: GOOGLE_CALLBACK,
      v: 'weekly',
      language: 'ko', // 지도 글자·컨트롤을 한국어로
      libraries: 'marker',
    });
    const script = document.createElement('script');
    script.id = GOOGLE_SCRIPT_ID;
    script.src = `${GOOGLE_SDK_URL}?${params.toString()}`;
    script.async = true;
    script.onerror = () => reject(new Error('GOOGLE_SDK_LOAD_FAILED'));
    document.head.appendChild(script);
  })
    .then(collectGoogleApi)
    .catch((error: unknown) => {
      document.getElementById(GOOGLE_SCRIPT_ID)?.remove();
      googleLoading = null;
      throw error;
    });
  return googleLoading;
}

/**
 * 구글 지도 스크립트 상태. 키는 frontend/.env.local의 VITE_GOOGLE_MAPS_JS_KEY(화면용, 리퍼러 제한 키).
 * 서버 키(GOOGLE_MAPS_API_KEY)는 여기에 쓰지 않는다.
 */
export function useGoogleMapScript(retryKey: number): MapScriptState<GoogleMapsApi> {
  return useMapLoader(import.meta.env.VITE_GOOGLE_MAPS_JS_KEY, 'VITE_GOOGLE_MAPS_JS_KEY', loadGoogleMaps, retryKey);
}
