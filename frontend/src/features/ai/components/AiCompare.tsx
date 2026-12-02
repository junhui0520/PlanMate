/*
 * 추천안 비교 (AIT-05-01 [비교하기]). 미리보기 위에 한 겹 더 여는 전체 창. [닫기]를 누르면 미리보기로 돌아간다.
 * - 위: 사용한 조건
 * - 같은 일차를 나란히: 왼쪽 원래 일정(지금 시간표를 다시 받아 옴), 오른쪽 AI 추천 일정
 * 정의서는 '새 페이지'라고 했지만 추천안을 서버에 저장하지 않아서(새로고침하면 사라짐) 창으로 만들었다(확정 필요)
 * 해외(구글) 여행은 구간 이동시간을 저장할 수 없어 원래 일정은 보고 있는 일차 구간만 받아 온다(B 시간표와 같음)
 */
import { useEffect, useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Loading } from '../../../shared/components/Loading';
import { getTimetable } from '../../schedule/api/scheduleApi';
import type { PlaceNameLoad, TimetableResponse } from '../../schedule/api/scheduleApi';
import { DayTabs } from '../../schedule/components/DayTabs';
import type { TripDetailResponse } from '../../trip/api/tripApi';
import { AI_TEXT, conditionSummary, hoursUnknownCandidates, planRows, timetableRows } from '../api/aiApi';
import type { AiCondition, AiPlanResponse } from '../api/aiApi';
import { AiOverlay } from './AiOverlay';
import { AiVisitList } from './AiVisitList';

export interface AiCompareProps {
  trip: TripDetailResponse;
  plan: AiPlanResponse;
  condition: AiCondition;
  dayNo: number;
  onSelectDay: (dayNo: number) => void;
  names: Map<number, PlaceNameLoad>;
  onLoadNames: (candidateIds: number[]) => void; // 원래 일정의 구글 장소 이름
  onClose: () => void;
}

const MSG_LOAD_FAILED = '일정을 불러오지 못했어요.'; // B 일정 화면과 같은 문구

type OriginalState = { key: string; status: 'done'; timetable: TimetableResponse } | { key: string; status: 'error' };

export function AiCompare({ trip, plan, condition, dayNo, onSelectDay, names, onLoadNames, onClose }: AiCompareProps) {
  const overseas = trip.city.mapProvider === 'GOOGLE';
  const viewDayNo = overseas ? dayNo : undefined;
  const [reloadKey, setReloadKey] = useState(0);
  const key = `${viewDayNo ?? ''}|${reloadKey}`;
  const [original, setOriginal] = useState<OriginalState | null>(null);
  const loading = original === null || original.key !== key;

  useEffect(() => {
    let active = true;
    getTimetable(trip.tripId, viewDayNo)
      .then((timetable) => {
        if (active) setOriginal({ key, status: 'done', timetable });
      })
      .catch((error: unknown) => {
        if (!active || (error instanceof ApiError && error.status === 401)) return;
        setOriginal({ key, status: 'error' });
      });
    return () => {
      active = false;
    };
  }, [trip.tripId, viewDayNo, key]);

  const originalDay =
    !loading && original?.status === 'done' ? (original.timetable.days.find((d) => d.dayNo === dayNo) ?? null) : null;

  // 원래 일정의 구글 장소 이름 (아직 안 받은 것만, 받는 쪽이 이미 요청한 것은 거른다)
  useEffect(() => {
    if (!originalDay) return;
    const missing = originalDay.visits
      .filter((visit) => visit.place.placeName === null && !names.has(visit.candidateId))
      .map((visit) => visit.candidateId);
    if (missing.length > 0) onLoadNames([...new Set(missing)]);
  }, [originalDay, names, onLoadNames]);

  const planDay = plan.days.find((d) => d.dayNo === dayNo) ?? null;

  return (
    <AiOverlay label={AI_TEXT.compareTitle} top>
      <div className="ai-preview">
        <header className="ai-preview__header">
          <div className="ai-preview__heading">
            <h2 className="ai-preview__title">{AI_TEXT.compareTitle}</h2>
          </div>
          <p className="ai-preview__condition">{conditionSummary(condition)}</p>
        </header>
        <div className="ai-compare__tabs">
          <DayTabs
            days={plan.days.map((d) => ({ dayNo: d.dayNo, dayDate: d.date }))}
            selectedDayNo={dayNo}
            onSelect={onSelectDay}
          />
        </div>
        <div className="ai-compare__body">
          <section className="ai-compare__column" aria-label={AI_TEXT.compareBefore}>
            <h3 className="ai-compare__heading">{AI_TEXT.compareBefore}</h3>
            {loading && <Loading count={3} />}
            {!loading && original?.status === 'error' && (
              <div className="ai-notice ai-notice--error" role="alert">
                <p>{MSG_LOAD_FAILED}</p>
                <Button variant="text" onClick={() => setReloadKey((k) => k + 1)}>
                  다시 시도
                </Button>
              </div>
            )}
            {originalDay && <AiVisitList rows={timetableRows(originalDay, names)} />}
          </section>
          <section className="ai-compare__column" aria-label={AI_TEXT.compareAfter}>
            <h3 className="ai-compare__heading">{AI_TEXT.compareAfter}</h3>
            <AiVisitList rows={planDay ? planRows(planDay, names, hoursUnknownCandidates(plan)) : []} />
          </section>
        </div>
        <footer className="ai-preview__footer">
          <Button variant="secondary" onClick={onClose}>
            닫기
          </Button>
        </footer>
      </div>
    </AiOverlay>
  );
}
