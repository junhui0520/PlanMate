/*
 * 일차 교통비 요약 (RTE-03-01) + [경비에 반영] (RTE-03-02). B 시간표 목록 맨 아래(출처 한 줄 근처)에 넣는다.
 *
 * 기능정의서 v35 그대로
 * - 확인된 금액만 같은 통화끼리 더한다. 요금을 모르는 구간은 "미확인 n건 제외"로 따로 센다(0원으로 바꾸지 않음)
 * - "교통비 3,000원 · 미확인 2건 제외", 통화가 섞이면 통화별로 한 줄씩 (글자 규칙은 routeApi.dayFareLines)
 * - 원화 환산은 하지 않는다(D 담당). 저장하지 않는다(구간 응답의 요금만 읽음)
 * - 공개 화면(D)에는 넣지 않는다(요금 제외, R11)
 * - [경비에 반영]: reflect를 넘긴 화면(소유자·편집 참여자)에만 보인다 -> 반영 미리보기 창(FareReflectModal)
 *   여행 ID는 주소(/trips/:tripId)에서 읽는다(B 시간표가 여행 ID를 갖고 있지 않아서)
 * - 디자인2 C-05: 흰 카드 안 왼쪽 교통비 글자, 오른쪽 끝 [경비에 반영] 보조 버튼(흰 바탕 + 연회색 테두리)
 */
import { useMemo, useState } from 'react';
import { useParams } from 'react-router';
import { Button } from '../../../shared/components/Button';
import { visitPlaceName } from '../../schedule/api/scheduleApi';
import type { PlaceNameLoad, VisitItem } from '../../schedule/api/scheduleApi';
import { FARE_REFLECT_TEXT, dayFareLines } from '../api/routeApi';
import type { RouteSegmentInfo } from '../api/routeApi';
import { FareReflectModal } from './FareReflectModal';
import './SegmentInfo.css';

export interface FareInfoProps {
  /** 그 일차의 구간 전부 (시간표 응답 day.segments 그대로) */
  segments: RouteSegmentInfo[];
  /**
   * [경비에 반영] (RTE-03-02). 소유자·편집 참여자 화면만 넘긴다(없으면 버튼 없음).
   * visits·placeNames는 반영 창의 구간 이름("카페 A → 식당 B")에 쓴다
   */
  reflect?: { dayNo: number; visits: VisitItem[]; placeNames: Map<number, PlaceNameLoad> };
}

export function FareInfo({ segments, reflect }: FareInfoProps) {
  const { tripId: tripIdParam } = useParams();
  const tripId = Number(tripIdParam);
  const [open, setOpen] = useState(false);
  const lines = dayFareLines(segments);

  const visitNames = useMemo(() => {
    const names = new Map<number, string>();
    reflect?.visits.forEach((visit) => {
      const name = visitPlaceName(visit, reflect.placeNames);
      if (name) names.set(visit.visitId, name);
    });
    return names;
  }, [reflect]);

  if (lines.length === 0) return null;
  return (
    <div className="fare-info">
      <div className="fare-info__lines">
        {lines.map((line) => (
          <p key={line} className="fare-info__line">
            {line}
          </p>
        ))}
      </div>
      {reflect && Number.isFinite(tripId) && (
        <>
          <Button variant="secondary" className="fare-info__reflect" onClick={() => setOpen(true)}>
            {FARE_REFLECT_TEXT.button}
          </Button>
          <FareReflectModal
            open={open}
            tripId={tripId}
            dayNo={reflect.dayNo}
            visitNames={visitNames}
            onClose={() => setOpen(false)}
          />
        </>
      )}
    </div>
  );
}
