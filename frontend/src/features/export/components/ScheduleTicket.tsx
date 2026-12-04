// SUP-04-01 PNG용 일정표 한 장 (디자인 팀원 시안 '비행기 표' 모양, 하루 1장)
// - 위: PLANMATE 로고 · "TRIP PASS · 4 PAX"(인원 수만) · "여행 제목 · 1일차" · 첫 장소 시작 -> 마지막 장소 끝 · DATE/TRIP/STOPS/STATUS
// - 가운데: DAY 탭(고른 날만 채움) · 장소 카드(시각·이름·머문 시간·고정·메모) · 카드 사이 이동 줄(미확인은 주황 점선)
// - 아래: TOTAL TRIP TIME(머문 시간 · 이동 시간) · DAY n 도장 · 바코드 모양 장식 · "즐거운 여행 되세요!" · 현지 시간 기준 문구
// - 빼는 것(정의서): 집<->공항, 경비, 참여자 이름, 환율, 교통비, 날씨, 지도
// - 머문 시간·확인 필요 n은 정의서(체류시간·경고 제외)와 다르지만 시안대로 넣음(12/04 결정)
import { forwardRef } from 'react'
import { formatDateShort } from '../../../shared/utils/date'
import { formatUtcOffset } from '../../trip/api/tripApi'
import {
  cssVar,
  formatDuration,
  spanMinutes,
  splitTime,
  TICKET_WIDTH,
  tripLengthText,
  unconfirmedCount,
  type TicketData,
  type TicketLeg,
} from '../utils/exportPng'
import { Barcode, CarIcon, DayStamp, MemoIcon, PlaneIcon, TrainIcon, WalkIcon } from './TicketIcons'
import './ScheduleTicket.css'

const PIN_LABEL = { DATE: '날짜 고정', TIME: '시간 고정' } as const

export const ScheduleTicket = forwardRef<HTMLDivElement, { data: TicketData }>(function ScheduleTicket({ data }, ref) {
  // SVG 아이콘 색 (variables.css 값)
  const c = {
    primary: cssVar('--color-primary'),
    primarySub: cssVar('--color-primary-sub'),
    onPrimary: cssVar('--color-on-primary'),
    sub: cssVar('--color-text-sub'),
    warning: cssVar('--color-warning'),
  }
  const mono = 'ui-monospace, SFMono-Regular, Menlo, Consolas, monospace'

  const first = data.stops[0]
  const last = data.stops[data.stops.length - 1]
  const [fromPeriod, fromClock] = splitTime(first.startTime)
  const [toPeriod, toClock] = splitTime(last.endTime)
  const unknown = unconfirmedCount(data.legs)
  const stayTotal = data.stops.reduce((sum, s) => sum + s.stayMinutes, 0)
  const moveTotal = data.legs.reduce((sum, l) => sum + (l.durationMin ?? 0), 0)
  const code = `${data.date.replaceAll('-', '')}-DAY${data.dayNo}`

  return (
    <div ref={ref} className="ticket" style={{ width: TICKET_WIDTH }}>
      {/* ===== 위 ===== */}
      <header className="ticket__top">
        <div className="ticket__brand">
          <PlaneIcon color={c.onPrimary} size={18} />
          <span className="ticket__logo">PLANMATE</span>
          <span className="ticket__pass">TRIP PASS · {data.peopleCount} PAX</span>
        </div>
        <p className="ticket__title">
          {data.title} · {data.dayNo}일차
        </p>
        <div className="ticket__flight">
          <div className="ticket__end">
            <div className="ticket__clock">
              <span className="ticket__period">{fromPeriod}</span>
              <b>{fromClock}</b>
            </div>
            <span className="ticket__place">{first.placeName}</span>
          </div>
          <div className="ticket__path">
            <span className="ticket__dash" />
            <PlaneIcon color={c.onPrimary} size={18} />
            <span className="ticket__dash" />
          </div>
          <div className="ticket__end ticket__end--to">
            <div className="ticket__clock">
              <span className="ticket__period">{toPeriod}</span>
              <b>{toClock}</b>
            </div>
            <span className="ticket__place">{last.placeName}</span>
          </div>
        </div>
        <div className="ticket__facts">
          <span className="ticket__facts-bg" />
          <Fact label="DATE" value={formatDateShort(data.date)} />
          <Fact label="TRIP" value={tripLengthText(data.dayCount)} />
          <Fact label="STOPS" value={`${data.stops.length}곳`} />
          <div className="ticket__fact">
            <span className="ticket__fact-label">STATUS</span>
            {unknown > 0 ? (
              <span className="ticket__status ticket__status--warn">확인 필요 {unknown}</span>
            ) : (
              <span className="ticket__status">확인 완료</span>
            )}
          </div>
        </div>
      </header>

      <Perforation dotted />

      {/* ===== 가운데 ===== */}
      <section className="ticket__body">
        <div className="ticket__tabs">
          {data.days.map((d) => (
            <div key={d.dayNo} className={d.dayNo === data.dayNo ? 'ticket__tab is-on' : 'ticket__tab'}>
              <b>DAY {String(d.dayNo).padStart(2, '0')}</b>
              <span>{formatDateShort(d.date)}</span>
            </div>
          ))}
        </div>

        <ol className="ticket__stops">
          {data.stops.map((stop, i) => {
            const [period, clock] = splitTime(stop.startTime)
            const leg = data.legs[i]
            return (
              <li key={stop.visitId}>
                <div className="ticket__card">
                  <div className="ticket__time">
                    <b>{clock}</b>
                    <span>{period}</span>
                  </div>
                  <div className="ticket__info">
                    <div className="ticket__name-row">
                      <span className="ticket__name">{stop.placeName}</span>
                      {stop.pinType !== 'NONE' && <span className="ticket__pin">{PIN_LABEL[stop.pinType]}</span>}
                    </div>
                    <span className="ticket__stay">
                      {stop.stayMinutes}분 · ~ {splitTime(stop.endTime).join(' ')}
                    </span>
                    {stop.memo && (
                      <span className="ticket__memo">
                        <MemoIcon color={c.sub} />
                        <span>{stop.memo}</span>
                      </span>
                    )}
                  </div>
                </div>
                {leg && <Leg leg={leg} colors={c} />}
              </li>
            )
          })}
        </ol>

        <div className="ticket__total">
          <div className="ticket__total-row">
            <b className="ticket__total-label">TOTAL TRIP TIME</b>
            <b className="ticket__total-value">{formatDuration(spanMinutes(data.stops))}</b>
          </div>
          <div className="ticket__total-row ticket__total-row--sub">
            <span>머문 시간 · 이동 시간</span>
            <span>
              {formatDuration(stayTotal)} · {formatDuration(moveTotal)}
              {unknown > 0 && ` + 미확인 ${unknown}`}
            </span>
          </div>
          <div className="ticket__stamp">
            <DayStamp color={c.primarySub} dayNo={data.dayNo} fontFamily={mono} />
          </div>
        </div>
      </section>

      <Perforation />

      {/* ===== 아래 ===== */}
      <footer className="ticket__bottom">
        <Barcode code={code} />
        <p className="ticket__code">{code.split('').join(' ')}</p>
        <p className="ticket__bye">즐거운 여행 되세요!</p>
        <p className="ticket__note">
          PlanMate에서 만든 일정표 · 현지 시간 기준 · {data.cityName}({formatUtcOffset(data.utcOffset)})
        </p>
      </footer>
      <Zigzag color={c.primary} />
    </div>
  )
})

function Fact({ label, value }: { label: string; value: string }) {
  return (
    <div className="ticket__fact">
      <span className="ticket__fact-label">{label}</span>
      <b className="ticket__fact-value">{value}</b>
    </div>
  )
}

// 카드 사이 이동 줄: 이동수단 아이콘 + 글자. 미확인은 주황 점선과 "?"
function Leg({ leg, colors }: { leg: TicketLeg; colors: { sub: string; warning: string } }) {
  if (!leg.confirmed) {
    return (
      <div className="ticket__leg ticket__leg--unknown">
        <span className="ticket__leg-line" />
        <span className="ticket__leg-q">?</span>
        <span>{leg.text}</span>
      </div>
    )
  }
  const icon =
    leg.mode === 'WALK' ? <WalkIcon color={colors.sub} /> : leg.mode === 'CAR' ? <CarIcon color={colors.sub} /> : <TrainIcon color={colors.sub} />
  return (
    <div className="ticket__leg">
      <span className="ticket__leg-line" />
      {icon}
      <span>{leg.text}</span>
    </div>
  )
}

// 표를 뜯는 자리: 양쪽 반원 홈 (+ 위쪽은 점선)
function Perforation({ dotted = false }: { dotted?: boolean }) {
  return (
    <div className={dotted ? 'ticket__perf ticket__perf--dotted' : 'ticket__perf'} aria-hidden="true">
      <span className="ticket__notch ticket__notch--left" />
      <span className="ticket__notch ticket__notch--right" />
    </div>
  )
}

// 맨 아래 톱니 모양
function Zigzag({ color }: { color: string }) {
  const teeth = 36
  const w = TICKET_WIDTH / teeth
  const points = [`0,0`]
  for (let i = 0; i < teeth; i++) points.push(`${i * w + w / 2},8`, `${(i + 1) * w},0`)
  return (
    <svg className="ticket__zigzag" width={TICKET_WIDTH} height="8" viewBox={`0 0 ${TICKET_WIDTH} 8`} aria-hidden="true">
      <polygon points={points.join(' ')} fill={color} />
    </svg>
  )
}
