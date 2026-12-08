/*
 * 추천안 비교 (AIT-05-01 [비교하기]). 미리보기 위에 한 겹 더 여는 전체 창. [닫기]를 누르면 미리보기로 돌아간다.
 * - 위: 사용한 조건, 일차 탭 오른쪽 [목록 | 지도] 토글 (AIT-05-01 v37, 처음 [목록])
 * - [목록] 같은 일차를 나란히: 왼쪽 원래 일정(지금 시간표를 다시 받아 옴), 오른쪽 AI 추천 일정.
 *   추천 쪽 바뀐 장소는 파란 테두리 + '새 장소'/'시간 변경', 원래 쪽 빠진 장소는 흐리게 + '빠짐', 아래 범례 줄
 * - [지도] Figma C-12 지도 보기대로 왼쪽 원래 일정 지도(회색 점선)·오른쪽 AI 추천 지도(파란 실선)를 나란히.
 *   정의서 v37(왼쪽 추천 목록 + 지도 하나에 두 선)과 다르다(12/7 하영 결정, 팀 공유 필요)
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
import { MapView } from '../../place/components/MapView';
import type { MapPin } from '../../place/components/MapView';
import { endTimeOf } from '../../schedule/api/scheduleApi';
import type { TripDetailResponse } from '../../trip/api/tripApi';
import {
  AI_TEXT,
  conditionSummary,
  hoursUnknownCandidates,
  loadedPlace,
  markCompareChanges,
  planRows,
  timetableRows,
  travelChangeText,
} from '../api/aiApi';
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
  // [목록 | 지도]: 처음 [목록]. 아래 내용만 바뀌고 일차·사용한 조건은 그대로
  const [view, setView] = useState<'LIST' | 'MAP'>('LIST');
  const rows = markCompareChanges(
    originalDay,
    planDay,
    originalDay ? timetableRows(originalDay, names) : [],
    planDay ? planRows(planDay, names, hoursUnknownCandidates(plan)) : [],
  );
  // 추천 쪽 첫 장소 위 이동(도착 장소·숙소에서 오는 이동)은 왼쪽 원래 일정과 줄이 안 맞아 비교 화면에서는 뺀다
  const recommendedRows = rows.recommended.map((row, index) => (index === 0 ? { ...row, travelText: null } : row));

  // [지도] 핀: 왼쪽 = 원래 방문, 오른쪽 = 추천 방문. 선은 핀끼리 직선(경로 조회 없음). 좌표 없는 장소는 건너뜀
  const center = { lat: trip.city.centerLat, lng: trip.city.centerLng };
  const originalPins: MapPin[] = (originalDay?.visits ?? []).map((visit, index) => ({
    kind: 'VISIT' as const,
    id: `before-${index}`,
    order: index + 1,
    day: dayNo,
    placeName:
      loadedPlace({ candidateId: visit.candidateId, placeName: visit.place.placeName, category: visit.place.category }, names)
        .placeName ?? '',
    lat: visit.place.lat,
    lng: visit.place.lng,
    startTime: visit.startTime,
    endTime: endTimeOf(visit.startTime, visit.stayMinutes),
    isRequired: visit.place.required,
  }));
  const planPins: MapPin[] = (planDay?.visits ?? []).map((visit, index) => ({
    kind: 'VISIT' as const,
    id: `after-${index}`,
    order: index + 1,
    day: dayNo,
    placeName: loadedPlace(visit.place, names).placeName ?? '',
    lat: visit.place.lat,
    lng: visit.place.lng,
    startTime: visit.startTime,
    endTime: endTimeOf(visit.startTime, visit.stayMinutes),
    isRequired: visit.place.required,
  }));
  const pathOf = (pins: MapPin[]) =>
    pins.flatMap((pin) => (pin.lat !== null && pin.lng !== null ? [{ lat: pin.lat, lng: pin.lng }] : []));

  return (
    <AiOverlay label={AI_TEXT.compareTitle} top>
      <div className="ai-preview ai-compare">
        {/* 디자인2 C-12: 제목 ........ [닫기] / 사용한 조건 / 일차 탭 ........ [목록 | 지도] */}
        <header className="ai-preview__header">
          <div className="ai-preview__heading">
            <h2 className="ai-preview__title">{AI_TEXT.compareTitle}</h2>
            <div className="ai-preview__actions">
              <Button variant="secondary" onClick={onClose}>
                닫기
              </Button>
            </div>
          </div>
          <p className="ai-preview__condition">{conditionSummary(condition)}</p>
          <div className="ai-compare__bar">
            <DayTabs
              days={plan.days.map((d) => ({ dayNo: d.dayNo, dayDate: d.date }))}
              selectedDayNo={dayNo}
              onSelect={onSelectDay}
            />
            <div className="ai-compare__toggle" role="group" aria-label="보기 방식">
              {(['LIST', 'MAP'] as const).map((value) => (
                <button
                  key={value}
                  type="button"
                  className={`ai-compare__toggle-button${view === value ? ' is-selected' : ''}`}
                  aria-pressed={view === value}
                  onClick={() => setView(value)}
                >
                  {value === 'LIST' ? AI_TEXT.viewList : AI_TEXT.viewMap}
                </button>
              ))}
            </div>
          </div>
        </header>
        <div className="ai-compare__scroll">
          {view === 'LIST' && (
            <div className="ai-compare__body">
              <section className="ai-compare__column ai-compare__column--before" aria-label={AI_TEXT.compareBefore}>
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
                {originalDay && <AiVisitList rows={rows.original} />}
              </section>
              <section className="ai-compare__column ai-compare__column--after" aria-label={AI_TEXT.compareAfter}>
                <div className="ai-compare__heading-row">
                  <h3 className="ai-compare__heading">{AI_TEXT.compareAfter}</h3>
                  <span className="ai-compare__travel">{travelChangeText(plan.travelTotal)}</span>
                </div>
                <AiVisitList rows={recommendedRows} />
              </section>
            </div>
          )}
          {view === 'MAP' && (
            // [지도] (Figma C-12 지도 보기, 정의서 v37과 다름): 왼쪽 원래 일정 지도(회색 점선), 오른쪽 AI 추천 지도(파란 실선)
            <div className="ai-compare__body">
              <section className="ai-compare__column ai-compare__column--before" aria-label={AI_TEXT.compareBefore}>
                <h3 className="ai-compare__heading">{AI_TEXT.compareBefore}</h3>
                <div className="ai-compare__map">
                  <MapView
                    provider={trip.city.mapProvider}
                    mode="VIEW"
                    center={center}
                    pins={originalPins}
                    selectedDay={dayNo}
                    compareLines={[{ kind: 'BEFORE', path: pathOf(originalPins) }]}
                  />
                </div>
              </section>
              <section className="ai-compare__column ai-compare__column--after" aria-label={AI_TEXT.compareAfter}>
                <div className="ai-compare__heading-row">
                  <h3 className="ai-compare__heading">{AI_TEXT.compareAfter}</h3>
                  <span className="ai-compare__travel">{travelChangeText(plan.travelTotal)}</span>
                </div>
                <div className="ai-compare__map">
                  <MapView
                    provider={trip.city.mapProvider}
                    mode="VIEW"
                    center={center}
                    pins={planPins}
                    selectedDay={dayNo}
                    compareLines={[{ kind: 'AFTER', path: pathOf(planPins) }]}
                  />
                </div>
              </section>
            </div>
          )}
          {/* 범례: [목록]은 카드 테두리, [지도]는 선 모양 */}
          <p className="ai-compare__legend">{view === 'MAP' ? AI_TEXT.compareMapLegend : AI_TEXT.compareLegend}</p>
        </div>
      </div>
    </AiOverlay>
  );
}
