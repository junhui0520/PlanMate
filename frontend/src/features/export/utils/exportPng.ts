// SUP-04-01 일정표 PNG 만들기 (html2canvas, 서버에 저장하지 않음)
// - 화면 밖에 따로 그린 일정표(ScheduleTicket)를 PNG로 바꿔 바로 내려받는다
// - 이미지 폭 1080px(정의서), 길이는 일정 수에 맞춤. 파일 이름 "{여행 제목}_1일차.png"
// - 일정 데이터는 B(여행 정보·저장된 시간표·후보 장소 이름)와 C(구간 글자)의 것을 읽기만 한다
import html2canvas from 'html2canvas'
import { formatTime } from '../../../shared/utils/date'
import { isConfirmed, segmentLineText, type RouteSegmentInfo } from '../../route/api/routeApi'
import { endTimeOf, getCandidatePlaces, getTimetable, MAX_PLACE_LOOKUP, type PinType } from '../../schedule/api/scheduleApi'
import { getTripDetail, type TripDetailResponse } from '../../trip/api/tripApi'

export const PNG_WIDTH = 1080 // 정의서 '이미지 폭 1080px'
export const TICKET_WIDTH = 540 // 화면에 그리는 폭 (2배로 저장)

/** 일정표 한 장에 들어가는 값 (경비·참여자 이름·집<->공항·환율·교통비·날씨·지도는 넣지 않음) */
export interface TicketData {
  title: string
  peopleCount: number
  dayNo: number
  date: string // "2026-11-20"
  dayCount: number // 여행 일수
  days: { dayNo: number; date: string }[] // DAY 탭
  cityName: string
  utcOffset: string // "+09:00"
  stops: TicketStop[]
  legs: TicketLeg[] // legs[i] = stops[i] -> stops[i+1]
}

export interface TicketStop {
  visitId: number
  startTime: string // "HH:mm"
  endTime: string
  stayMinutes: number
  placeName: string
  pinType: PinType
  memo: string | null
}

export interface TicketLeg {
  confirmed: boolean // 이동시간 확인됨. 아니면 주황 점선 "이동시간 미확인"
  mode: RouteSegmentInfo['travelMode']
  durationMin: number | null
  text: string // "대중교통 25분(예상) · 3.2km · 지하철 긴자선 → 도보"
}

const isEditor = (trip: TripDetailResponse) => trip.myRole === 'OWNER' || trip.myRole === 'EDITOR'

/** 저장된 일정 기준으로 그날 일정표 값 모으기. 권한이 없거나 일정이 없거나 장소 이름을 못 받으면 실패 */
export async function loadTicketData(tripId: number, dayNo: number): Promise<TicketData> {
  const trip = await getTripDetail(tripId)
  if (!isEditor(trip)) throw new Error('소유자·편집 참여자만 저장할 수 있음')
  // 해외 여행은 보고 있는 일차를 넘겨야 그 일차 구간 이동시간이 채워진다(B 시간표와 같음)
  const timetable = await getTimetable(tripId, trip.city.mapProvider === 'GOOGLE' ? dayNo : undefined)
  const day = timetable.days.find((d) => d.dayNo === dayNo)
  if (!day || day.visits.length === 0) throw new Error('그날 일정 없음')

  // 구글 장소는 이름을 저장하지 않아 그때 받아 온다 (B 후보 장소 조회)
  const needNames = day.visits.filter((v) => !v.place.placeName).map((v) => v.candidateId)
  const names = new Map<number, string>()
  for (let i = 0; i < needNames.length; i += MAX_PLACE_LOOKUP) {
    const places = await getCandidatePlaces(tripId, needNames.slice(i, i + MAX_PLACE_LOOKUP))
    places.forEach((p) => {
      if (p.placeName) names.set(p.candidateId, p.placeName)
    })
  }

  const stops = day.visits.map((v) => {
    const placeName = v.place.placeName ?? names.get(v.candidateId)
    if (!placeName) throw new Error('장소 이름을 받지 못함')
    return {
      visitId: v.visitId,
      startTime: v.startTime,
      endTime: endTimeOf(v.startTime, v.stayMinutes),
      stayMinutes: v.stayMinutes,
      placeName,
      pinType: v.pinType,
      memo: v.memo?.content.trim() || null,
    }
  })

  const legs = day.segments.map((s) => {
    const confirmed = isConfirmed(s)
    // 이미지는 한 순간을 찍으므로 '확인 중'도 미확인으로 둔다. 다시 조회 버튼이 없으니 canRefetch = false
    const base = confirmed ? segmentLineText(s, false) : '이동시간 미확인'
    return {
      confirmed,
      mode: s.travelMode,
      durationMin: confirmed ? s.durationMin : null,
      text: confirmed && s.transitSummary ? `${base} · ${s.transitSummary}` : base,
    }
  })

  return {
    title: trip.title,
    peopleCount: trip.peopleCount,
    dayNo,
    date: day.date,
    dayCount: trip.days.length,
    days: timetable.days.map((d) => ({ dayNo: d.dayNo, date: d.date })),
    cityName: trip.city.nameKo,
    utcOffset: trip.city.utcOffset,
    stops,
    legs,
  }
}

// ===== 표시 도우미 =====

/** "14:05" -> ["오후", "02:05"] */
export function splitTime(hhmm: string): [string, string] {
  const [period, clock] = formatTime(hhmm).split(' ')
  return [period ?? '', clock ?? hhmm]
}

/** 분 -> "6H 30M" / "35M" / "2H" */
export function formatDuration(minutes: number): string {
  const h = Math.floor(minutes / 60)
  const m = minutes % 60
  if (h === 0) return `${m}M`
  return m === 0 ? `${h}H` : `${h}H ${m}M`
}

/** 여행 일수 -> "3박 4일" (하루면 "당일치기") */
export function tripLengthText(dayCount: number): string {
  return dayCount <= 1 ? '당일치기' : `${dayCount - 1}박 ${dayCount}일`
}

/** 첫 장소 시작부터 마지막 장소 끝까지(분). 자정을 넘긴 끝은 다음날로 셈 */
export function spanMinutes(stops: TicketStop[]): number {
  if (stops.length === 0) return 0
  const toMin = (t: string) => Number(t.slice(0, 2)) * 60 + Number(t.slice(3, 5))
  const first = toMin(stops[0].startTime)
  const last = stops[stops.length - 1]
  return toMin(last.startTime) + last.stayMinutes - first
}

/** 파일 이름 "{여행 제목}_1일차.png" (파일 이름에 못 쓰는 글자는 _) */
export function pngFileName(title: string, dayNo: number): string {
  const safe = title.replace(/[\\/:*?"<>|\p{Cc}]/gu, '_').trim() || 'PlanMate'
  return `${safe}_${dayNo}일차.png`
}

/** 그린 일정표 -> PNG 내려받기. 실패하면 예외 */
export async function downloadPng(element: HTMLElement, fileName: string): Promise<void> {
  const canvas = await html2canvas(element, {
    scale: PNG_WIDTH / element.offsetWidth,
    backgroundColor: cssVar('--color-bg') || null,
    logging: false,
  })
  const blob = await new Promise<Blob>((resolve, reject) =>
    canvas.toBlob((b) => (b ? resolve(b) : reject(new Error('PNG 변환 실패'))), 'image/png'),
  )
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = fileName
  document.body.appendChild(link)
  link.click()
  link.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

/**
 * variables.css 값 읽기. html2canvas는 SVG를 그림 파일로 바꿔 그려서 CSS(var·currentColor)가 SVG에 적용되지 않는다.
 * 그래서 SVG 아이콘 색은 그릴 때 변수 값을 읽어 속성으로 넣는다.
 */
export function cssVar(name: string): string {
  return getComputedStyle(document.documentElement).getPropertyValue(name).trim()
}

/** 확인되지 않은 구간 수 (STATUS "확인 필요 n", TOTAL "+ 미확인 n") */
export function unconfirmedCount(legs: TicketLeg[]): number {
  return legs.filter((l) => !l.confirmed).length
}
