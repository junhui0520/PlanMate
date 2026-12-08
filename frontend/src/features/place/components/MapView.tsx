/*
 * 공통 지도 (PLC-03-01 공통 지도 컴포넌트, PLC-03-02 방문 순서 핀). 국내 카카오맵·해외 구글맵을 하나로 감싼다.
 * B 일정 탭(EDIT), D 공개 상세(VIEW), 장소 검색·후보 탭이 같은 부품을 쓴다(AGENTS_C.md 3번, 팀 공통 C06).
 *
 * 규칙
 * - 받은 데이터만 그린다. 이 부품은 여행 데이터를 직접 조회하지 않는다(공개 화면에 비공개 정보가 섞이지 않게).
 * - 핀 번호는 넘겨받은 order 그대로(C가 다시 계산하지 않음). 핀 표시·클릭만으로는 아무것도 저장하지 않는다.
 * - lat·lng가 null인 핀은 오류 없이 핀만 뺀다(위치 미확인).
 *
 * 국내(KAKAO)는 KakaoMap.tsx, 해외(GOOGLE)는 GoogleMap.tsx가 그린다(핀·정보창·범위 맞춤·VIEW 직선 연결).
 * TODO(C): EDIT 모드 경로선(RouteLine.tsx, PLC-03-03)
 */
import { useMemo } from 'react';
import { GoogleMap } from './GoogleMap';
import { KakaoMap } from './KakaoMap';
import './MapView.css';

// ===== 속성 (이름을 바꾸려면 B·D와 먼저 맞춘다) =====

/** EDIT = B 일정 편집 화면, VIEW = D 공개·읽기 전용(핀을 누르면 정보창만, 편집 이벤트 없음) */
export type MapMode = 'EDIT' | 'VIEW';

/** 일정 핀 (B 시간표·D 공개 일정). 원 안에 순서 번호, 일차 색 */
export interface VisitPin {
  kind: 'VISIT';
  id: number | string; // 강조·클릭 기준. B = 방문 항목 ID, D = 화면 안에서 겹치지 않는 값(예: "2-3")
  order: number; // 시간표 순서 번호 그대로
  day: number; // 일차(1부터). 일차별 색: 빨강·주황·노랑·초록·파랑·남색·보라 차례
  placeName: string;
  lat: number | null; // null이면 핀만 뺀다
  lng: number | null;
  startTime?: string | null; // "HH:mm" 방문시간. 정보창 "카페 A · 오전 10:00~오전 11:30"은 이 부품이 만든다
  endTime?: string | null; // "HH:mm" 방문시간 + 체류시간
  isRequired: boolean; // 필수 방문이면 핀 안에 별
  placeKey?: string | null; // 같은 장소 여러 번 방문이면 핀 하나에 "2·5"로 묶는 기준(B = provider:placeId). 없으면 묶지 않음
}

/** 검색 결과·후보 핀의 표시: 하트(내 보관함) / 체크(후보) / 별(필수 후보) / 빈 원. 보관함과 후보에 모두 있으면 후보 표시 */
export type PlacePinMark = 'SAVED' | 'CANDIDATE' | 'REQUIRED' | 'NONE';

/** 검색 결과·후보 탭 핀 (번호 없음, 일정 핀과 다른 모양) */
export interface PlacePin {
  kind: 'PLACE';
  id: number | string; // 강조·클릭 기준
  placeName: string;
  lat: number | null;
  lng: number | null;
  mark: PlacePinMark;
}

export type MapPin = VisitPin | PlacePin;

/** 구간 상태: 확인 = 실선, 미확인·경로 확인 중 = 두 핀을 잇는 회색 점선 + 라벨 */
export type SegmentStatus = 'CONFIRMED' | 'UNCONFIRMED' | 'LOADING';

/** 구간 이동수단 (DB설계서 v8 ROUTE_SEGMENT.TRAVEL_MODE 허용값) */
export type SegmentTravelMode = 'TRANSIT_WALK' | 'CAR' | 'WALK';

/**
 * 경로선 한 구간 (EDIT 모드만, PLC-03-03. VIEW 모드는 무시하고 방문 순서대로 직선으로 잇는다).
 * 서버 구간 응답(RouteSegmentResponse)은 features/route/api/routeApi.ts의 toMapSegment로 바꿔 넘긴다
 */
export interface MapSegment {
  fromId: number | string; // 출발 핀 id
  toId: number | string; // 도착 핀 id
  day: number;
  status: SegmentStatus;
  travelMode: SegmentTravelMode;
  path: [number, number][] | null; // [위도, 경도] 경로 좌표. 미확인·확인 중이면 null
}

/**
 * AI 추천안 비교 [지도]의 선 (AIT-05-01 v37, VIEW 모드만). 넘기면 일차 색 직선 대신 이 선을 그린다.
 * BEFORE = 원래 경로(회색 점선), AFTER = 추천 경로(파란 실선). 핀끼리 직선, 경로 조회 없음
 */
export interface MapCompareLine {
  kind: 'BEFORE' | 'AFTER';
  path: { lat: number; lng: number }[];
}

export interface MapViewProps {
  provider: 'KAKAO' | 'GOOGLE'; // 여행 도시로 결정. 한 여행 안에서 섞지 않음
  mode: MapMode;
  center: { lat: number; lng: number }; // 도시 중심 (핀이 없을 때)
  zoom?: number;
  pins: MapPin[];
  segments?: MapSegment[];
  selectedDay: number | 'ALL'; // 'ALL' = 전체 일차 보기(일차별로 구분해 모두 표시)
  highlightedId?: number | string | null; // 강조할 핀 id
  /**
   * true면 강조 핀이 바뀔 때 지도를 그 장소로 이동·확대한다(핀이 1개일 때와 같은 확대). 다른 핀·경로선은 그대로.
   * B 일정 화면만 넘긴다(일정 카드를 누르면 핀 포커스, 12/08). 안 넘기면 지금처럼 강조만 한다
   */
  focusHighlighted?: boolean;
  onPinClick?: (id: number | string) => void;
  compareLines?: MapCompareLine[]; // AI 추천안 비교 [지도]에서만 (위 설명)
  /**
   * 지도 불러오기 실패 문구. 기본 "지도를 불러오지 못했어요. 시간표는 계속 볼 수 있어요."(PLC-03-01)
   * D 공개 상세는 "지도를 불러오지 못했어요. 일정은 계속 볼 수 있어요."(PUB-04-02)를 넘긴다
   */
  loadFailMessage?: string;
}

// ===== 부품 =====

/** 여행 도시의 지도 제공자에 맞는 지도를 그린다. 부르는 화면의 지도 자리 크기를 채운다 */
export function MapView({ provider, segments, pins, compareLines, ...rest }: MapViewProps) {
  // 부르는 화면이 그릴 때마다 새 배열(pins={[]}, visits.map(...))을 넘겨도, 내용이 같으면 같은 배열을 넘겨
  // 지도가 핀·선을 지웠다 다시 그리거나 범위를 다시 맞추지 않게 한다
  const pinsKey = JSON.stringify(pins);
  const stablePins = useMemo(() => JSON.parse(pinsKey) as MapPin[], [pinsKey]);
  const segmentsKey = JSON.stringify(segments ?? []);
  const stableSegments = useMemo(() => JSON.parse(segmentsKey) as MapSegment[], [segmentsKey]);
  const compareKey = JSON.stringify(compareLines ?? []);
  const stableCompare = useMemo(() => JSON.parse(compareKey) as MapCompareLine[], [compareKey]);
  return (
    <div className="map-view" aria-label="지도">
      {provider === 'KAKAO' ? (
        <KakaoMap {...rest} pins={stablePins} segments={stableSegments} compareLines={stableCompare} />
      ) : (
        <GoogleMap {...rest} pins={stablePins} segments={stableSegments} compareLines={stableCompare} />
      )}
    </div>
  );
}
