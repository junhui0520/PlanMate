/*
 * 지도 스크립트 불러오기 (PLC-03-01: 제공자 지도 스크립트를 한 번만 불러옴, 이미 불러왔으면 재사용).
 *
 * 카카오 (카카오맵 Web API 문서 기준)
 * - 주소: //dapi.kakao.com/v2/maps/sdk.js?appkey=JavaScript 키
 * - 화면이 뜬 뒤에 넣는 스크립트는 autoload=false로 불러오고 kakao.maps.load(callback)에서 지도를 만든다
 * - 키는 frontend/.env.local의 VITE_KAKAO_MAP_JS_KEY. 카카오 앱의 [플랫폼 키] > [JavaScript 키] > [JavaScript SDK 도메인]에
 *   등록한 주소(예: http://localhost:5173)에서만 지도가 뜬다
 *
 * 구글은 Maps JavaScript API 문서를 확인한 뒤 더한다.
 */
import { useEffect, useState } from 'react';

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

export type MapScriptState =
  | { status: 'loading' }
  | { status: 'ready'; maps: KakaoMapsNamespace }
  | { status: 'error' };

/**
 * 카카오 지도 스크립트 상태. retryKey를 바꾸면 다시 시도한다.
 * 키가 없으면 바로 실패(서버 키처럼 화면에서 빠진 경우).
 */
export function useKakaoMapScript(retryKey: number): MapScriptState {
  const appKey: string = import.meta.env.VITE_KAKAO_MAP_JS_KEY ?? '';
  const [state, setState] = useState<MapScriptState>(() =>
    appKey.trim() === '' ? { status: 'error' } : { status: 'loading' },
  );

  useEffect(() => {
    if (appKey.trim() === '') {
      console.warn('카카오 지도 키가 없어요. frontend/.env.local에 VITE_KAKAO_MAP_JS_KEY 확인');
      setState({ status: 'error' });
      return;
    }
    let active = true;
    setState({ status: 'loading' });
    loadKakaoMaps(appKey.trim())
      .then((maps) => {
        if (active) setState({ status: 'ready', maps });
      })
      .catch(() => {
        if (active) setState({ status: 'error' });
      });
    return () => {
      active = false;
    };
  }, [appKey, retryKey]);

  return state;
}
