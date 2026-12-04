// SUP-04-01 일정표 그림 안 아이콘·도장·바코드 (SVG·div로 직접 그림)
// html2canvas는 SVG에 CSS를 적용하지 않으므로 색은 color 속성으로 받는다(variables.css 값을 읽어서 넘김)

interface IconProps {
  color: string
  size?: number
}

const line = (color: string) => ({
  fill: 'none',
  stroke: color,
  strokeWidth: 1.6,
  strokeLinecap: 'round' as const,
  strokeLinejoin: 'round' as const,
})

export function PlaneIcon({ color, size = 20 }: IconProps) {
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" aria-hidden="true">
      <path
        fill={color}
        d="M21.5 10.6c.8 0 1.5.6 1.5 1.4s-.7 1.4-1.5 1.4h-5.7L11 21h-2.4l2.4-7.6H5.7L4 15.6H2l1-3.6-1-3.6h2l1.7 2.2H11L8.6 3H11l4.8 7.6Z"
      />
    </svg>
  )
}

export function TrainIcon({ color, size = 16 }: IconProps) {
  return (
    <svg width={size} height={size} viewBox="0 0 16 16" aria-hidden="true">
      <g {...line(color)} strokeWidth={1.4}>
        <rect x="3" y="1.8" width="10" height="10" rx="2.2" />
        <path d="M3 7.2h10M5.4 14.4l1.2-2.2M10.6 14.4l-1.2-2.2" />
      </g>
      <circle cx="5.7" cy="9.6" r="0.9" fill={color} />
      <circle cx="10.3" cy="9.6" r="0.9" fill={color} />
    </svg>
  )
}

export function CarIcon({ color, size = 16 }: IconProps) {
  return (
    <svg width={size} height={size} viewBox="0 0 16 16" aria-hidden="true">
      <g {...line(color)} strokeWidth={1.4}>
        <path d="M2.2 11.2V8.4l1.5-3.6c.2-.5.7-.8 1.2-.8h6.2c.5 0 1 .3 1.2.8l1.5 3.6v2.8Z" />
        <path d="M3 11.2v1.6M13 11.2v1.6M2.4 8.4h11.2" />
      </g>
      <circle cx="5" cy="9.9" r="0.9" fill={color} />
      <circle cx="11" cy="9.9" r="0.9" fill={color} />
    </svg>
  )
}

export function WalkIcon({ color, size = 16 }: IconProps) {
  return (
    <svg width={size} height={size} viewBox="0 0 16 16" aria-hidden="true">
      <circle cx="8.6" cy="2.6" r="1.4" fill={color} />
      <path {...line(color)} strokeWidth={1.5} d="M7.6 5.4 6.4 9.6l2.4 1.6.8 3.4M7.6 5.4l2 1.4 1.6 1.8M6.4 9.6l-1.2 4.8M7.6 5.4 5.2 7.4 4.8 9" />
    </svg>
  )
}

export function MemoIcon({ color, size = 15 }: IconProps) {
  return (
    <svg width={size} height={size} viewBox="0 0 16 16" aria-hidden="true">
      <g {...line(color)} strokeWidth={1.4}>
        <path d="M3.5 1.8h6l3 3v9.4h-9Z" />
        <path d="M9.5 1.8v3h3M5.8 8.2h4.4M5.8 10.8h4.4" />
      </g>
    </svg>
  )
}

/** "DAY 1" 도장 (가장자리 글자 PLANMATE · READY) */
export function DayStamp({ color, dayNo, fontFamily }: { color: string; dayNo: number; fontFamily: string }) {
  return (
    <svg width="112" height="112" viewBox="0 0 112 112" aria-hidden="true">
      <defs>
        <path id="ticket-stamp-top" d="M20 56a36 36 0 0 1 72 0" />
      </defs>
      <circle cx="56" cy="56" r="52" fill="none" stroke={color} strokeWidth="3" />
      <circle cx="56" cy="56" r="44" fill="none" stroke={color} strokeWidth="1.4" />
      <text fill={color} fontFamily={fontFamily} fontSize="9" fontWeight="700" letterSpacing="2">
        <textPath href="#ticket-stamp-top" startOffset="50%" textAnchor="middle">
          PLANMATE
        </textPath>
      </text>
      <text x="56" y="63" fill={color} fontFamily={fontFamily} fontSize="20" fontWeight="700" textAnchor="middle">
        DAY {dayNo}
      </text>
      <text x="56" y="86" fill={color} fontFamily={fontFamily} fontSize="9" fontWeight="700" letterSpacing="2" textAnchor="middle">
        READY
      </text>
    </svg>
  )
}

/** 바코드 모양 장식 (읽히는 바코드 아님). 같은 글자면 늘 같은 무늬 */
export function Barcode({ code }: { code: string }) {
  const bars: number[] = []
  let seed = 0
  for (const ch of code) seed = (seed * 31 + ch.charCodeAt(0)) >>> 0
  for (let i = 0; i < 64; i++) {
    seed = (seed * 1103515245 + 12345) >>> 0
    bars.push(1 + (seed % 3)) // 굵기 1~3
  }
  return (
    <div className="ticket-barcode" aria-hidden="true">
      {bars.map((w, i) => (
        <span key={i} className={i % 2 === 0 ? 'ticket-barcode__bar' : 'ticket-barcode__gap'} style={{ width: w * 1.5 }} />
      ))}
    </div>
  )
}
