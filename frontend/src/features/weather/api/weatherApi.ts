// SUP-01-01 여행지 일자별 날씨 서버 호출. 약속: contracts/weather.yaml
import { api } from '../../../shared/api/client'

// FORECAST 예보 있음 / PAST 지난 날짜(표시 안 함) / NOT_YET 16일보다 뒤(안내 배지)
export type WeatherStatus = 'FORECAST' | 'PAST' | 'NOT_YET'

export interface WeatherDay {
  dayNo: number
  date: string // 현지 날짜 "2026-12-04"
  status: WeatherStatus
  weatherCode: number | null // WMO 날씨 코드
  minTemp: number | null // 섭씨 정수
  maxTemp: number | null
  precipitationProbability: number | null // % 정수
}

export interface WeatherResponse {
  tripId: number
  source: string // "Open-Meteo"
  days: WeatherDay[]
}

// 시간표 목록 맨 아래 출처 (SUP-01-01·SCH-01-01, Open-Meteo 이용 조건). B의 Timetable이 표시
export const WEATHER_SOURCE_TEXT = '날씨 정보: Open-Meteo'

export function getTripWeather(tripId: number) {
  return api.get<WeatherResponse>(`/api/trips/${tripId}/weather`)
}

// 날씨 코드(WMO) -> 아이콘 대응표 (11/03 결정)
// 0 맑음 / 1·2 구름 조금 / 3 흐림 / 45·48 안개 / 51~57 이슬비 / 61~67·80~82 비 / 71~77·85·86 눈 / 95~99 뇌우
// 표에 없는 코드는 아이콘 없음(weatherLabel이 null)
export type WeatherKind = 'clear' | 'partly' | 'cloudy' | 'fog' | 'drizzle' | 'rain' | 'snow' | 'thunder'

export const WEATHER_LABELS: Record<WeatherKind, string> = {
  clear: '맑음',
  partly: '구름 조금',
  cloudy: '흐림',
  fog: '안개',
  drizzle: '이슬비',
  rain: '비',
  snow: '눈',
  thunder: '뇌우',
}

export function weatherKind(code: number | null): WeatherKind | null {
  if (code === null) return null
  if (code === 0) return 'clear'
  if (code === 1 || code === 2) return 'partly'
  if (code === 3) return 'cloudy'
  if (code === 45 || code === 48) return 'fog'
  if ([51, 53, 55, 56, 57].includes(code)) return 'drizzle'
  if ([61, 63, 65, 66, 67, 80, 81, 82].includes(code)) return 'rain'
  if ([71, 73, 75, 77, 85, 86].includes(code)) return 'snow'
  if ([95, 96, 99].includes(code)) return 'thunder'
  return null
}

export function weatherLabel(code: number | null): string | null {
  const kind = weatherKind(code)
  return kind ? WEATHER_LABELS[kind] : null
}
