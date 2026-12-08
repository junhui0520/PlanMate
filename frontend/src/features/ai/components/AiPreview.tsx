/*
 * 추천안 미리보기 (AIT-05-01). 일정 화면 위 전체 창. 열거나 닫는 것만으로는 일정이 바뀌지 않는다.
 * - 위: 결과 상태 배지(추천 완료·확인 필요·검토 필요), 사용한 조건 요약, 기본 순서 대비 총 이동시간 변화
 * - 안내: 다른 참여자가 일정을 바꿨으면 적용 막음 + [다시 추천] / 적용 실패 안내 / 검토 필요 사유 /
 *   같은 장소를 여러 번 넣은 방문이 빠지면 "같은 장소를 여러 번 넣은 방문 n개는 빠져요."(적용은 막지 않음, 확정 필요) /
 *   확인 필요 경고 + "위 내용을 확인했어요" 체크(체크해야 [일정에 적용하기] 활성)
 * - 왼쪽: 일차 탭 + 추천 시간표(고정 항목만 '고정', 일정에서 빠진 항목·넣지 못한 장소는 보이지 않음)
 * - 오른쪽: 지도(추천 핀, VIEW 모드라 방문 순서대로 직선으로 이음, PLC-03)
 * - 버튼: [취소](기존 일정 유지, Figma 12/04 변경 목록 7번) [비교하기] [일정에 적용하기]. 사용한 조건 줄 오른쪽에 둔다(12/07 하영 결정, 디자인2 C-10은 제목 줄)
 * TODO(AIT-04-01): 항목별 다시 추천 아이콘(고정 항목 제외). AI 연결 단계에서 더한다
 * 확정 필요: 창 제목, 안내 위치·모양, 버튼 순서(정의서 목록과 반대로 주요 버튼을 오른쪽 끝에 둠)
 */
import { useState } from 'react';
import { Button } from '../../../shared/components/Button';
import { MapView } from '../../place/components/MapView';
import type { MapPin } from '../../place/components/MapView';
import { endTimeOf } from '../../schedule/api/scheduleApi';
import type { PlaceNameLoad } from '../../schedule/api/scheduleApi';
import { DayTabs } from '../../schedule/components/DayTabs';
import type { TripDetailResponse } from '../../trip/api/tripApi';
import {
  AI_STATUS_LABEL,
  AI_TEXT,
  canApplyPlan,
  conditionSummary,
  hoursUnknownCandidates,
  hoursUnknownCount,
  hoursUnknownText,
  loadedPlace,
  needsConfirm,
  planRows,
  repeatRemovedText,
  reviewReasons,
  travelChangeText,
} from '../api/aiApi';
import type { AiApplyFailure, AiCondition, AiPlanResponse } from '../api/aiApi';
import { AiOverlay } from './AiOverlay';
import { AiVisitList } from './AiVisitList';

export interface AiPreviewProps {
  trip: TripDetailResponse;
  plan: AiPlanResponse;
  condition: AiCondition; // 이 추천안을 만든 조건 (위쪽 요약)
  dayNo: number;
  onSelectDay: (dayNo: number) => void;
  names: Map<number, PlaceNameLoad>; // 구글 장소 이름
  changedByOthers: boolean; // 미리보기 중 다른 참여자가 일정·기간을 저장함
  applying: boolean;
  applyError: AiApplyFailure | null;
  onApply: (confirmed: boolean) => void;
  onRetryApply: (confirmed: boolean) => void;
  onCompare: () => void;
  onRecommendAgain: () => void; // [다시 추천]: 조건 창
  onClose: () => void;
}

export function AiPreview({
  trip,
  plan,
  condition,
  dayNo,
  onSelectDay,
  names,
  changedByOthers,
  applying,
  applyError,
  onApply,
  onRetryApply,
  onCompare,
  onRecommendAgain,
  onClose,
}: AiPreviewProps) {
  const [confirmed, setConfirmed] = useState(false);
  const [highlightedKey, setHighlightedKey] = useState<string | null>(null);
  // 일정 카드·핀을 누르면 그 장소를 강조하고 지도를 그 핀으로 이동·확대, 같은 것을 다시 누르면 강조를 풀고 전체 보기(12/08, 일정 화면과 같음)
  const toggleHighlight = (key: string) => setHighlightedKey((current) => (current === key ? null : key));

  const reasons = reviewReasons(plan);
  const confirmNeeded = reasons.length === 0 && needsConfirm(plan);
  const hoursSet = hoursUnknownCandidates(plan);
  const enabled = canApplyPlan(plan, confirmed, changedByOthers) && !applyError?.blocked;
  const day = plan.days.find((d) => d.dayNo === dayNo) ?? plan.days[0];
  const rows = day ? planRows(day, names, hoursSet) : [];

  // 지도 핀: 여행 전체 추천 방문 (지도가 고른 일차만 보여 줌). id = 카드 key
  const pins: MapPin[] = plan.days.flatMap((d) =>
    d.visits.map((visit, index) => ({
      kind: 'VISIT' as const,
      id: `${d.dayNo}-${index}`,
      order: index + 1,
      day: d.dayNo,
      placeName: loadedPlace(visit.place, names).placeName ?? '',
      lat: visit.place.lat,
      lng: visit.place.lng,
      startTime: visit.startTime,
      endTime: endTimeOf(visit.startTime, visit.stayMinutes),
      isRequired: visit.place.required,
      placeKey: `${visit.place.provider}:${visit.place.placeId}`,
    })),
  );

  return (
    <AiOverlay label={AI_TEXT.previewTitle}>
      <div className="ai-preview">
        {/* 디자인2 C-10·C-11: 제목·상태 알약·이동시간 변화 한 줄, 그 아래 사용한 조건과 버튼이 한 줄(12/07 하영 결정: 버튼을 조건 줄 오른쪽으로) */}
        <header className="ai-preview__header">
          <div className="ai-preview__heading">
            <h2 className="ai-preview__title">{AI_TEXT.previewTitle}</h2>
            <span className={`ai-badge ai-badge--${plan.status.toLowerCase()}`}>{AI_STATUS_LABEL[plan.status]}</span>
            <p className="ai-preview__travel">{travelChangeText(plan.travelTotal)}</p>
          </div>
          <div className="ai-preview__sub">
            <p className="ai-preview__condition">{conditionSummary(condition)}</p>
            <div className="ai-preview__actions">
              <Button variant="secondary" onClick={onClose} disabled={applying}>
                취소
              </Button>
              <Button variant="secondary" onClick={onCompare} disabled={applying}>
                비교하기
              </Button>
              <Button
                onClick={() => onApply(confirmed)}
                disabled={!enabled}
                loading={applying}
                loadingText={AI_TEXT.applying}
              >
                일정에 적용하기
              </Button>
            </div>
          </div>
        </header>

        <div className="ai-preview__notices">
          {changedByOthers && (
            <div className="ai-notice ai-notice--error" role="alert">
              <p>{AI_TEXT.changedByOthers}</p>
              <Button variant="text" onClick={onRecommendAgain}>
                다시 추천
              </Button>
            </div>
          )}
          {applyError && (
            <div className="ai-notice ai-notice--error" role="alert">
              <p>{applyError.message}</p>
              {applyError.action === 'recommend' && (
                <Button variant="text" onClick={onRecommendAgain}>
                  다시 추천
                </Button>
              )}
              {applyError.action === 'retry' && (
                <Button variant="text" onClick={() => onRetryApply(confirmed)} disabled={applying}>
                  다시 시도
                </Button>
              )}
            </div>
          )}
          {reasons.length > 0 && (
            <div className="ai-notice ai-notice--error">
              {reasons.map((reason) => (
                <p key={reason}>{reason}</p>
              ))}
            </div>
          )}
          {plan.repeatVisitsRemoved > 0 && (
            <div className="ai-notice ai-notice--caution">
              <p>{repeatRemovedText(plan.repeatVisitsRemoved)}</p>
            </div>
          )}
          {confirmNeeded && (
            <div className="ai-notice ai-notice--caution">
              {hoursUnknownCount(plan) > 0 && <p>{hoursUnknownText(hoursUnknownCount(plan))}</p>}
              <label className="ai-notice__check">
                <input
                  type="checkbox"
                  checked={confirmed}
                  onChange={(event) => setConfirmed(event.target.checked)}
                />
                {AI_TEXT.confirmCheck}
              </label>
            </div>
          )}
        </div>

        <div className="ai-preview__body">
          <div className="ai-preview__list">
            <DayTabs
              days={plan.days.map((d) => ({ dayNo: d.dayNo, dayDate: d.date }))}
              selectedDayNo={day?.dayNo ?? dayNo}
              onSelect={onSelectDay}
            />
            <AiVisitList rows={rows} highlightedKey={highlightedKey} onSelect={toggleHighlight} />
          </div>
          <div className="ai-preview__map">
            <MapView
              provider={trip.city.mapProvider}
              mode="VIEW"
              center={{ lat: trip.city.centerLat, lng: trip.city.centerLng }}
              pins={pins}
              selectedDay={day?.dayNo ?? dayNo}
              highlightedId={highlightedKey}
              focusHighlighted
              onPinClick={(id) => toggleHighlight(String(id))}
            />
          </div>
        </div>

      </div>
    </AiOverlay>
  );
}
