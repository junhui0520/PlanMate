// SUP-01-01 여행지 일자별 날씨 한 줄 (일정 화면 날짜 탭 바로 아래, 피그마 '디자인' 일정 화면 '날씨 한 줄')
// - 예보 있음: 날씨 아이콘 + 기온 아이콘 "12° / 20°"(최저/최고) + 강수 아이콘 "30%"
// - 16일보다 뒤: 주황 경고 아이콘 + "날씨 예보는 여행일 16일 전부터 제공돼요"
// - 지난 날짜: 표시 안 함 / 불러오는 중: 빈 줄(스켈레톤) / 실패: "날씨 정보를 불러오지 못했어요."(일정은 그대로)
// - 서버가 도시별로 1시간 들고 있으므로 화면은 여행을 열 때 한 번만 부르고, 날짜 탭을 바꾸면 받아 둔 값에서 고른다
// - 출처 "날씨 정보: Open-Meteo"는 시간표 목록 맨 아래(B Timetable, WEATHER_SOURCE_TEXT)
import { useEffect, useState } from 'react'
import { WarnBadge } from '../../schedule/components/WarnBadge'
import { getTripWeather, weatherLabel, type WeatherDay } from '../api/weatherApi'
import { WeatherIcon } from './WeatherIcon'
import './WeatherWidget.css'

const LOAD_FAILED = '날씨 정보를 불러오지 못했어요.'
const NOT_YET = '날씨 예보는 여행일 16일 전부터 제공돼요'

// 받은 결과에 여행 ID를 같이 둔다(다른 여행으로 바뀌면 그 결과가 올 때까지 불러오는 중)
type Result = { tripId: number; days: WeatherDay[] | null } // days null = 실패

interface WeatherWidgetProps {
  tripId: number
  dayNo: number // 지금 고른 일차
}

export function WeatherWidget({ tripId, dayNo }: WeatherWidgetProps) {
  const [result, setResult] = useState<Result | null>(null)

  useEffect(() => {
    let ignore = false
    getTripWeather(tripId)
      .then((res) => {
        if (!ignore) setResult({ tripId, days: res.days })
      })
      .catch(() => {
        if (!ignore) setResult({ tripId, days: null })
      })
    return () => {
      ignore = true
    }
  }, [tripId])

  // 불러오는 중: 날씨 자리에 빈 줄(스켈레톤, 스피너 없음)
  if (!result || result.tripId !== tripId) {
    return <div className="weather-row weather-row--loading" aria-busy="true" />
  }
  if (!result.days) {
    return <p className="weather-row weather-row--muted">{LOAD_FAILED}</p>
  }

  const day = result.days.find((d) => d.dayNo === dayNo)
  if (!day || day.status === 'PAST') return null

  if (day.status === 'NOT_YET') {
    return (
      <p className="weather-row weather-row--muted">
        <WarnBadge size={16} />
        {NOT_YET}
      </p>
    )
  }

  const label = weatherLabel(day.weatherCode)
  const hasTemp = day.minTemp !== null && day.maxTemp !== null
  return (
    <div className="weather-row" aria-label={`날씨 ${label ?? ''}`.trim()}>
      {/* 표에 없는 코드는 아이콘 없이 기온·강수확률만 */}
      {label && day.weatherCode !== null && <WeatherIcon code={day.weatherCode} />}
      {hasTemp && (
        <span className="weather-row__item" aria-label={`최저 ${day.minTemp}도, 최고 ${day.maxTemp}도`}>
          <ThermometerIcon />
          {day.minTemp}° / {day.maxTemp}°
        </span>
      )}
      {day.precipitationProbability !== null && (
        <span className="weather-row__item" aria-label={`강수확률 ${day.precipitationProbability}%`}>
          <UmbrellaIcon />
          {day.precipitationProbability}%
        </span>
      )}
    </div>
  )
}

function ThermometerIcon() {
  return (
    <svg className="weather-row__icon" width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
      <path d="M6.5 9.6V3a1.5 1.5 0 0 1 3 0v6.6a2.75 2.75 0 1 1-3 0Z" stroke="currentColor" strokeWidth="1.3" />
      <circle cx="8" cy="12" r="1.2" fill="currentColor" />
      <path d="M8 6.5v5" stroke="currentColor" strokeWidth="1.3" strokeLinecap="round" />
    </svg>
  )
}

function UmbrellaIcon() {
  return (
    <svg className="weather-row__icon" width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
      <path d="M1.75 8a6.25 6.25 0 0 1 12.5 0Z" stroke="currentColor" strokeWidth="1.3" strokeLinejoin="round" />
      <path d="M8 8v4.5a1.5 1.5 0 0 1-3 0" stroke="currentColor" strokeWidth="1.3" strokeLinecap="round" />
    </svg>
  )
}
