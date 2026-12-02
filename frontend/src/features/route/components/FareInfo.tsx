/*
 * 일차 교통비 요약 (RTE-03-01). B 시간표 목록 맨 아래(출처 한 줄 근처)에 넣는다.
 *
 * 기능정의서 v34 그대로
 * - 확인된 금액만 같은 통화끼리 더한다. 요금을 모르는 구간은 "미확인 n건 제외"로 따로 센다(0원으로 바꾸지 않음)
 * - "교통비 3,000원 · 미확인 2건 제외", 통화가 섞이면 통화별로 한 줄씩 (글자 규칙은 routeApi.dayFareLines)
 * - 원화 환산은 하지 않는다(D 담당). 저장하지 않는다(구간 응답의 요금만 읽음)
 * - 공개 화면(D)에는 넣지 않는다(요금 제외, R11)
 *
 * 아직 없는 것: [경비에 반영](RTE-03-02, D 경비 API 필요)
 */
import { dayFareLines } from '../api/routeApi';
import type { RouteSegmentInfo } from '../api/routeApi';
import './SegmentInfo.css';

export interface FareInfoProps {
  /** 그 일차의 구간 전부 (시간표 응답 day.segments 그대로) */
  segments: RouteSegmentInfo[];
}

export function FareInfo({ segments }: FareInfoProps) {
  const lines = dayFareLines(segments);
  if (lines.length === 0) return null;
  return (
    <div className="fare-info">
      {lines.map((line) => (
        <p key={line} className="fare-info__line">
          {line}
        </p>
      ))}
    </div>
  );
}
