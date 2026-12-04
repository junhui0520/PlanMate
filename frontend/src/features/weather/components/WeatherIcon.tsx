// SUP-01-01 날씨 코드 아이콘 (18px, 선 아이콘). 대응표는 api/weatherApi.ts weatherKind
import { WEATHER_LABELS, weatherKind } from '../api/weatherApi'

// 구름 모양 (흐림·비·눈 등에 함께 씀)
const CLOUD = 'M5 13.5h8a3 3 0 0 0 .4-5.97A4 4 0 0 0 5.6 7.1 3.2 3.2 0 0 0 5 13.5Z'

export function WeatherIcon({ code }: { code: number }) {
  const kind = weatherKind(code)
  if (!kind) return null
  const s = { stroke: 'currentColor', strokeWidth: 1.3, strokeLinecap: 'round' as const, strokeLinejoin: 'round' as const, fill: 'none' }
  return (
    <svg className="weather-row__icon weather-row__icon--weather" width="18" height="18" viewBox="0 0 18 18" role="img" aria-label={WEATHER_LABELS[kind]}>
      <title>{WEATHER_LABELS[kind]}</title>
      {kind === 'clear' && (
        <g {...s}>
          <circle cx="9" cy="9" r="3.2" />
          {[0, 45, 90, 135, 180, 225, 270, 315].map((deg) => (
            <path key={deg} d="M9 1.8v1.6" transform={`rotate(${deg} 9 9)`} />
          ))}
        </g>
      )}
      {kind === 'partly' && (
        <g {...s}>
          <circle cx="6.5" cy="6" r="2.6" />
          <path d="M6.5 1.4v.9M2.4 6h-.9M3.6 3.1l-.6-.6M9.4 3.1l.6-.6" />
          <path d="M7 15h6.5a2.6 2.6 0 0 0 .3-5.17A3.4 3.4 0 0 0 7.4 9.5 2.75 2.75 0 0 0 7 15Z" />
        </g>
      )}
      {kind === 'cloudy' && <path {...s} d={CLOUD} transform="translate(0 1)" />}
      {kind === 'fog' && (
        <g {...s}>
          <path d={CLOUD} transform="translate(0 -2.5)" />
          <path d="M3 14h12M5 16.3h8" />
        </g>
      )}
      {kind === 'drizzle' && (
        <g {...s}>
          <path d={CLOUD} transform="translate(0 -2.5)" />
          <path d="M6.5 13.8v.4M9 15v.4M11.5 13.8v.4" />
        </g>
      )}
      {kind === 'rain' && (
        <g {...s}>
          <path d={CLOUD} transform="translate(0 -2.5)" />
          <path d="M6.5 13.3l-.7 2M9.3 13.3l-.7 2M12.1 13.3l-.7 2" />
        </g>
      )}
      {kind === 'snow' && (
        <g {...s}>
          <path d={CLOUD} transform="translate(0 -2.5)" />
          <path d="M6 14.6h.01M9 14h.01M12 14.6h.01M7.5 16.6h.01M10.5 16.6h.01" strokeWidth={1.8} />
        </g>
      )}
      {kind === 'thunder' && (
        <g {...s}>
          <path d={CLOUD} transform="translate(0 -2.5)" />
          <path d="M9.6 12.2l-1.8 2.6h2.2l-1.6 2.4" />
        </g>
      )}
    </svg>
  )
}
