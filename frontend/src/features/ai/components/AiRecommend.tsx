/*
 * AI 추천 흐름 전체 (AIT-01-01 조건 -> AIT-02 요청 -> AIT-07-01 생성 중·실패·1분 간격 -> AIT-05-01 미리보기·비교 -> AIT-06-01 적용).
 * 여행 화면 AI 추천 아이콘을 누르면 부르는 쪽(B 여행 화면)이 이 부품을 그린다:
 *   {aiOpen && <AiRecommend trip={trip} onClose={() => setAiOpen(false)} onApplied={(timetable) => { setAiOpen(false); ... }} />}
 * - 추천안은 서버에 저장하지 않고 이 부품이 들고 있다. 닫으면 버린다(기존 일정 유지)
 * - 미리보기 중 다른 참여자가 일정·여행 기간을 저장하면(COL-06-01 전파) 적용을 막고 [다시 추천]을 보인다
 * - 적용 성공: "일정에 적용 완료"(3초 뒤 자동으로 사라짐) -> onApplied(적용 뒤 시간표). 창을 닫고 시간표·지도를 갱신하는 건 부르는 쪽
 *   (내 저장은 나에게 전파되지 않아서 부르는 쪽이 받은 시간표로 바꾸거나 다시 받아야 한다)
 */
import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { useToast } from '../../../shared/hooks/useToast';
import { useTripChanges } from '../../collab/hooks/useTripSync';
import { getCandidatePlaces, MAX_PLACE_LOOKUP } from '../../schedule/api/scheduleApi';
import type { PlaceNameLoad, TimetableResponse } from '../../schedule/api/scheduleApi';
import { USE_MOCK } from '../../trip/api/tripApi';
import type { TripDetailResponse } from '../../trip/api/tripApi';
import { MOCK_SYNC_PREVIEW } from '../../trip/mockData';
import { AI_TEXT, applyAiPlan, applyFailure } from '../api/aiApi';
import type { AiApplyFailure, AiCondition } from '../api/aiApi';
import { useAiRequest, useAiWaitSeconds } from '../hooks/useAiRequest';
import { AiCompare } from './AiCompare';
import { AiConditionModal } from './AiConditionModal';
import { AiPreview } from './AiPreview';
import { AiStatus } from './AiStatus';

export interface AiRecommendProps {
  trip: TripDetailResponse;
  /** 닫기 (조건 창 [취소], 생성 중·실패 [닫기], 미리보기 [닫기]). 기존 일정은 그대로 */
  onClose: () => void;
  /** 적용 성공. 적용한 뒤의 여행 전체 시간표(B 일정 저장 응답과 같음) */
  onApplied: (timetable: TimetableResponse) => void;
}

type Step = 'condition' | 'result' | 'compare';

export function AiRecommend({ trip, onClose, onApplied }: AiRecommendProps) {
  const toast = useToast();
  const { state, request, cancel } = useAiRequest(trip.tripId);
  const waitSeconds = useAiWaitSeconds(); // AIT-07-01 1분 간격 남은 초
  const [step, setStep] = useState<Step>('condition');
  const [condition, setCondition] = useState<AiCondition | null>(null);
  const [dayNo, setDayNo] = useState(trip.days[0]?.dayNo ?? 1);
  const [changedByOthers, setChangedByOthers] = useState(false);
  const [applying, setApplying] = useState(false);
  const [applyError, setApplyError] = useState<AiApplyFailure | null>(null);

  const plan = state.status === 'done' ? state.plan : null;
  const showingPlan = plan !== null && step !== 'condition';

  // AIT-05-01 미리보기 중 다른 참여자가 이 여행의 일정·기간을 저장함 -> 적용 막음
  // (가짜 데이터일 때는 서버에 그 여행이 없어 B 여행 화면처럼 연결하지 않는다)
  useTripChanges(
    trip.tripId,
    (message) => {
      if (message.changeType === 'VISIT' || message.changeType === 'TRIP_PERIOD') setChangedByOthers(true);
    },
    showingPlan && (!USE_MOCK || MOCK_SYNC_PREVIEW),
  );

  // ===== 구글 장소 이름 (B 시간표처럼 이름이 없는 장소만 후보 장소 정보로 받는다) =====
  const [names, setNames] = useState<Map<number, PlaceNameLoad>>(new Map());
  const requested = useRef<Set<number>>(new Set());
  const loadNames = useCallback(
    (candidateIds: number[]) => {
      const ids = [...new Set(candidateIds)].filter((id) => !requested.current.has(id));
      if (ids.length === 0) return;
      ids.forEach((id) => requested.current.add(id));
      setNames((prev) => {
        const next = new Map(prev);
        ids.forEach((id) => next.set(id, { status: 'loading' }));
        return next;
      });
      for (let start = 0; start < ids.length; start += MAX_PLACE_LOOKUP) {
        const chunk = ids.slice(start, start + MAX_PLACE_LOOKUP);
        getCandidatePlaces(trip.tripId, chunk)
          .then((places) => {
            setNames((prev) => {
              const next = new Map(prev);
              chunk.forEach((id) => {
                const place = places.find((p) => p.candidateId === id);
                next.set(
                  id,
                  place?.placeName
                    ? { status: 'loaded', placeName: place.placeName, category: place.category }
                    : { status: 'failed' },
                );
              });
              return next;
            });
          })
          .catch(() => {
            setNames((prev) => {
              const next = new Map(prev);
              chunk.forEach((id) => next.set(id, { status: 'failed' }));
              return next;
            });
          });
      }
    },
    [trip.tripId],
  );
  useEffect(() => {
    if (!plan) return;
    loadNames(
      plan.days.flatMap((day) =>
        day.visits.filter((visit) => visit.place.placeName === null).map((visit) => visit.place.candidateId),
      ),
    );
  }, [plan, loadNames]);

  // ===== 동작 =====

  const submit = (next: AiCondition) => {
    setCondition(next);
    setChangedByOthers(false);
    setApplyError(null);
    setDayNo(trip.days[0]?.dayNo ?? 1);
    setStep('result');
    request(next);
  };

  // [다시 추천]: 방금 쓴 조건으로 조건 창을 다시 연다
  const recommendAgain = () => {
    cancel();
    setStep('condition');
  };

  const apply = (confirmed: boolean) => {
    if (state.status !== 'done' || applying) return;
    setApplying(true);
    setApplyError(null);
    applyAiPlan(trip.tripId, { requestKey: state.requestKey, confirmed, plan: state.plan })
      .then((timetable) => {
        toast.show({ message: AI_TEXT.applied });
        onApplied(timetable);
      })
      .catch((error: unknown) => {
        if (error instanceof ApiError && error.status === 401) return; // client.ts가 로그인 화면으로 보낸다
        setApplyError(applyFailure(error));
      })
      .finally(() => setApplying(false));
  };

  // ===== 화면 =====

  if (step === 'condition' || condition === null) {
    return (
      <AiConditionModal
        trip={trip}
        initialCondition={condition}
        waitSeconds={waitSeconds}
        onClose={onClose}
        onSubmit={submit}
      />
    );
  }
  if (state.status !== 'done') {
    return (
      <AiStatus
        step={state.status === 'loading' ? state.step : 'CANDIDATES'}
        failure={state.status === 'failed' ? state.message : null}
        waitSeconds={waitSeconds}
        onRetry={() => {
          if (waitSeconds === 0) request(condition);
        }}
        onClose={() => {
          cancel();
          onClose();
        }}
      />
    );
  }
  return (
    <>
      <AiPreview
        key={state.requestKey}
        trip={trip}
        plan={state.plan}
        condition={condition}
        dayNo={dayNo}
        onSelectDay={setDayNo}
        names={names}
        changedByOthers={changedByOthers}
        applying={applying}
        applyError={applyError}
        onApply={apply}
        onRetryApply={apply}
        onCompare={() => setStep('compare')}
        onRecommendAgain={recommendAgain}
        onClose={onClose}
      />
      {step === 'compare' && (
        <AiCompare
          trip={trip}
          plan={state.plan}
          condition={condition}
          dayNo={dayNo}
          onSelectDay={setDayNo}
          names={names}
          onLoadNames={loadNames}
          onClose={() => setStep('result')}
        />
      )}
    </>
  );
}
