// PUB-04-01·02, PUB-01-02 공개 일정: N일차 탭 → 왼쪽 장소 목록(구간 한 줄, 누르면 상세 펼침) / 오른쪽 지도
// 공개 상세(D-02)와 공개 미리보기(D-08)가 같은 모양을 쓴다.
// TODO(B 일정 화면 부품으로 교체): 일정 부분(N일차 탭·장소 카드·구간 줄)은 B 파트 일정 화면 모양을 따르기로 팀에서 정함(11/26).
//   아래 placeLine·일차 탭·장소 목록은 임시 모양이다. B 부품이 생기면 바꾸고 더 다듬지 않는다.
// 장소 사이 구간은 C의 SegmentInfo(RTE-02-02)를 그대로 쓴다. 공개 화면은 [다시 조회]가 없어 onRefetch를 넘기지 않는다.
import { useRef, useState } from 'react'
import { formatTime } from '../../../shared/utils/date'
import { PLACE_CATEGORY_LABEL } from '../../place/api/placeApi.ts'
import { MapView, type MapPin } from '../../place/components/MapView'
import { routeSourceText } from '../../route/api/routeApi'
import { SegmentInfo } from '../../route/components/SegmentInfo'
import type { PublicDay, PublicPlace } from '../api/communityApi.ts'
import './PublicSchedule.css'

// 장소 아래 줄: "카페 · 오전 11:45~오후 12:30 · 45분" (시간은 여행 도시 현지 시각 그대로, 12시간제)
function placeLine(place: PublicPlace): string {
  const time = place.startTime
    ? place.endTime
      ? `${formatTime(place.startTime)}~${formatTime(place.endTime)}`
      : formatTime(place.startTime)
    : null
  const category = place.category ? PLACE_CATEGORY_LABEL[place.category] : null // C 공통 카테고리 한글 이름
  return [category, time, place.stayMinutes !== null ? `${place.stayMinutes}분` : null].filter(Boolean).join(' · ')
}

// 구글 장소 이름을 다시 받지 못했을 때 (PLC-05-02와 같은 문구)
const PLACE_NAME_FAIL = '장소 정보를 불러오지 못했어요.'

// PUB-04-02 지도 로딩 실패 문구 (C 기본 문구 대신 기능정의서 PUB-04-02 문구)
const MAP_LOAD_FAIL_MESSAGE = '지도를 불러오지 못했어요. 일정은 계속 볼 수 있어요.'

// PUB-04-02 지도 핀 id: 화면 안에서 겹치지 않게 "일차-순서" (예: "2-3")
function pinId(dayNo: number, order: number): string {
  return `${dayNo}-${order}`
}

// PUB-04-02 공개 일정 → C MapView 일정 핀. 값은 공개 일정 데이터 그대로(MapView가 좌표 없는 핀은 뺌)
function toPins(schedule: PublicDay[]): MapPin[] {
  return schedule.flatMap((d) =>
    d.places.map((place) => ({
      kind: 'VISIT' as const,
      id: pinId(d.dayNo, place.order),
      order: place.order,
      day: d.dayNo,
      placeName: place.name ?? PLACE_NAME_FAIL,
      lat: place.lat,
      lng: place.lng,
      startTime: place.startTime,
      endTime: place.endTime,
      isRequired: false, // 필수 방문 표시는 공개하지 않음(PUB-01-02 공개 허용 목록에 없음)
      placeKey: place.placeKey, // 같은 장소를 핀 하나로 묶는 "provider:placeId"(예: "GOOGLE:장소ID")
    })),
  )
}

// 핀이 하나도 안 보일 때 쓰는 지도 가운데. 공개 데이터에는 도시 좌표가 없어서 좌표가 있는 장소들의 가운데로 정함.
// 좌표가 있는 장소가 없으면 null(지도 대신 빈 지도 자리)
function centerOf(schedule: PublicDay[]): { lat: number; lng: number } | null {
  const points = schedule.flatMap((d) => d.places).filter((p) => p.lat !== null && p.lng !== null)
  if (points.length === 0) return null
  const sum = points.reduce((acc, p) => ({ lat: acc.lat + (p.lat ?? 0), lng: acc.lng + (p.lng ?? 0) }), { lat: 0, lng: 0 })
  return { lat: sum.lat / points.length, lng: sum.lng / points.length }
}

interface PublicScheduleProps {
  schedule: PublicDay[]
  mapProvider: 'KAKAO' | 'GOOGLE' | null // 원래 여행 도시로 정해짐 (못 읽으면 null → 빈 지도 자리)
}

export default function PublicSchedule({ schedule, mapProvider }: PublicScheduleProps) {
  const [dayNo, setDayNo] = useState(schedule[0]?.dayNo ?? 1) // 처음엔 1일차
  const [highlightedId, setHighlightedId] = useState<string | null>(null) // 강조한 장소 (카드·핀 같이)
  const cardRefs = useRef(new Map<string, HTMLButtonElement>())
  const day = schedule.find((d) => d.dayNo === dayNo)
  const center = centerOf(schedule)
  // RTE-02-02 목록 맨 아래 출처 한 줄 ("경로 정보: 카카오맵"). 확인된 구간이 없으면 표시 안 함
  const sourceText = routeSourceText(
    (day?.places ?? []).flatMap((p) => (p.segmentToNext ? [p.segmentToNext] : [])),
  )

  // 일차를 바꾸면 강조를 지움 (다른 날 핀은 지도에 없음)
  const selectDay = (next: number) => {
    setDayNo(next)
    setHighlightedId(null)
  }

  // PUB-04-02 핀을 누르면 목록의 그 장소로 이동해 강조 (PLC-03-02와 같은 연동)
  const onPinClick = (id: number | string) => {
    const key = String(id)
    setHighlightedId(key)
    cardRefs.current.get(key)?.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
  }

  return (
    <>
      {/* N일차 탭 (실제 날짜는 보이지 않음) */}
      <div className="post-detail__days" role="tablist" aria-label="일차">
        {schedule.map((d) => (
          <button
            key={d.dayNo}
            type="button"
            role="tab"
            aria-selected={d.dayNo === dayNo}
            className={d.dayNo === dayNo ? 'post-day-tab post-day-tab--active' : 'post-day-tab'}
            onClick={() => selectDay(d.dayNo)}
          >
            {d.dayNo}일차
          </button>
        ))}
      </div>

      <div className="post-detail__body">
        {/* 장소 목록 + 맨 아래 경로 정보 출처 (지도와 나란히) */}
        <div>
          <ol className="post-places" aria-label={`${dayNo}일차 장소`}>
            {day?.places.map((place) => {
              const id = pinId(dayNo, place.order)
              const highlighted = id === highlightedId
              return (
                <li key={place.order}>
                  {/* PUB-04-02 장소 카드를 누르면 지도의 그 핀을 강조 */}
                  <button
                    type="button"
                    ref={(el) => {
                      if (el) cardRefs.current.set(id, el)
                      else cardRefs.current.delete(id)
                    }}
                    className={highlighted ? 'post-place post-place--highlighted' : 'post-place'}
                    aria-pressed={highlighted}
                    onClick={() => setHighlightedId(id)}
                  >
                    <span className="post-place__no">{place.order}</span>
                    <span>
                      <span className="post-place__name">{place.name ?? PLACE_NAME_FAIL}</span>
                      <span className="post-place__sub">{placeLine(place)}</span>
                    </span>
                  </button>
                  {/* RTE-02-02 다음 장소까지 구간 (요금 없음, 다시 조회 없음) */}
                  {place.segmentToNext && <SegmentInfo segment={place.segmentToNext} />}
                </li>
              )
            })}
          </ol>
          {sourceText && <p className="post-places__source">{sourceText}</p>}
        </div>
        {/* PUB-04-02 지도: C의 MapView VIEW 모드로 순서 번호 핀 + 방문 순서 직선(경로 API 호출 없음, segments 안 넘김).
            좌표 없는 장소는 MapView가 핀만 뺀다. 도시 지도 제공자나 좌표가 하나도 없으면 빈 지도 자리 */}
        <div className="post-map">
          {mapProvider && center ? (
            <MapView
              provider={mapProvider}
              mode="VIEW"
              center={center}
              pins={toPins(schedule)}
              selectedDay={dayNo}
              highlightedId={highlightedId}
              onPinClick={onPinClick}
              loadFailMessage={MAP_LOAD_FAIL_MESSAGE}
            />
          ) : (
            <div className="post-map__empty" aria-label="지도" />
          )}
        </div>
      </div>
    </>
  )
}
