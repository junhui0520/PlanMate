/*
 * 가짜 데이터 모드(USE_MOCK)에서 AI 추천 화면(미리보기·비교·적용)을 볼 수 있게 하는 간단한 흉내.
 * 서버 계산(날짜 배분·실제 이동시간·순서)과 같지 않다. 서버가 붙으면(USE_MOCK = false) 쓰지 않는다.
 * - 추천: 고정 방문은 그대로, 나머지 후보는 날짜에 차례로 나눠 활동 시작부터 이어 붙인다(이동시간은 15분으로 둠)
 * - 생성 중 단계: 단계마다 1초씩 기다리며 바꾼다(화면에서 단계 강조를 볼 수 있게). 1분 간격은 화면 쪽 대기만 쓴다
 * - 적용: 가짜 시간표에 일정 저장(SCH-06-01)으로 반영한다. 생성 기준 상태가 다르면 '추천 이후 일정이 바뀌었어요'
 */
import { ApiError } from '../../../shared/api/client';
import { getCandidates, getTimetable, saveSchedule } from '../../schedule/api/scheduleApi';
import type { CandidateResponse, ScheduleChange, TimetableResponse, VisitItem } from '../../schedule/api/scheduleApi';
import { getTripDetail } from '../../trip/api/tripApi';
import type {
  AiApplyRequest,
  AiCondition,
  AiPlanPlace,
  AiPlanResponse,
  AiPlannedVisit,
  AiPlanWarning,
  AiProgressStep,
} from './aiApi';

const MOCK_TRAVEL_MINUTES = 15;
const MAX_PER_DAY = { RELAXED: 3, NORMAL: 5, PACKED: 25 } as const;
const MOCK_STAY: Record<string, number> = { ATTRACTION: 180, FOOD: 90, CAFE: 60, SHOPPING: 90, ETC: 60, LODGING: 30, TRANSPORT: 30 };

const appliedKeys = new Set<string>(); // 가짜: 이미 적용한 요청 식별값
const STEP_MS = 1000; // 가짜: 단계마다 기다리는 시간
let running: { tripId: number; requestKey: string; step: AiProgressStep } | null = null; // 가짜: 처리 중인 추천 요청

const toMinutes = (hhmm: string) => Number(hhmm.slice(0, 2)) * 60 + Number(hhmm.slice(3, 5));
const toHhMm = (minutes: number) =>
  `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}`;
const ceil5 = (minutes: number) => Math.ceil(minutes / 5) * 5;

function wait(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(resolve, ms);
    signal?.addEventListener('abort', () => {
      clearTimeout(timer);
      reject(new DOMException('aborted', 'AbortError'));
    });
  });
}

function placeOf(candidate: CandidateResponse): AiPlanPlace {
  return {
    candidateId: candidate.candidateId,
    provider: candidate.provider,
    placeId: candidate.placeId,
    placeName: candidate.placeName,
    address: candidate.address,
    lat: candidate.lat,
    lng: candidate.lng,
    category: candidate.category,
    required: candidate.required,
  };
}

/** 가짜 생성 중 단계 (처리 중인 그 요청일 때만) */
export async function mockGetAiProgress(tripId: number, requestKey: string): Promise<{ step: AiProgressStep | null }> {
  await wait(50);
  if (running === null || running.tripId !== tripId || running.requestKey !== requestKey) return { step: null };
  return { step: running.step };
}

export async function mockRequestAiPlan(
  tripId: number,
  requestKey: string,
  condition: AiCondition,
  signal?: AbortSignal,
): Promise<AiPlanResponse> {
  const current = { tripId, requestKey, step: 'CANDIDATES' as AiProgressStep };
  running = current;
  try {
    return await buildMockPlan(tripId, condition, signal, (step) => {
      current.step = step;
    });
  } finally {
    if (running === current) running = null;
  }
}

async function buildMockPlan(
  tripId: number,
  condition: AiCondition,
  signal: AbortSignal | undefined,
  moveTo: (step: AiProgressStep) => void,
): Promise<AiPlanResponse> {
  const [trip, candidates, timetable] = await Promise.all([getTripDetail(tripId), getCandidates(tripId), getTimetable(tripId)]);
  await wait(STEP_MS, signal); // 생성 중 화면을 볼 수 있게
  moveTo('TRAVEL');
  await wait(STEP_MS, signal);
  moveTo('SCHEDULE');
  await wait(STEP_MS, signal);
  if (trip.myRole === 'VIEWER') throw new ApiError(403, 'EDIT_PERMISSION_DENIED', [], '편집 권한이 없어요.');
  if (candidates.length === 0) {
    throw new ApiError(409, 'AI_NO_CANDIDATES', [], '추천할 후보 장소를 먼저 추가해 주세요.');
  }
  const byId = new Map(candidates.map((candidate) => [candidate.candidateId, candidate]));
  const visits: { dayNo: number; visit: VisitItem }[] = timetable.days.flatMap((day) =>
    day.visits.map((visit) => ({ dayNo: day.dayNo, visit })),
  );
  const pinned = visits.filter(({ visit }) => visit.pinType !== 'NONE' && byId.has(visit.candidateId));
  const pinnedIds = new Set(pinned.map(({ visit }) => visit.candidateId));
  const reusable = new Map<number, VisitItem>();
  let repeatVisitsRemoved = 0; // 서버처럼: 같은 후보의 두 번째부터, 고정 방문이 있는 후보의 고정 안 된 방문
  visits.forEach(({ visit }) => {
    if (visit.pinType !== 'NONE' || !byId.has(visit.candidateId)) return;
    if (reusable.has(visit.candidateId)) repeatVisitsRemoved++;
    else reusable.set(visit.candidateId, visit);
  });
  reusable.forEach((_, candidateId) => {
    if (pinnedIds.has(candidateId)) repeatVisitsRemoved++;
  });

  // 고정 아닌 후보를 날짜에 차례로 (하루 최대 개수 = 밀도)
  const free = [...candidates]
    .filter((candidate) => !pinnedIds.has(candidate.candidateId) && candidate.lat !== null && candidate.lng !== null)
    .sort((a, b) => a.candidateId - b.candidateId);
  const perDay = new Map<number, CandidateResponse[]>(trip.days.map((day) => [day.dayNo, []]));
  const unplaced: CandidateResponse[] = [];
  free.forEach((candidate, index) => {
    const day = trip.days[index % trip.days.length];
    const list = perDay.get(day.dayNo) ?? [];
    const pinCount = pinned.filter((p) => p.dayNo === day.dayNo).length;
    if (list.length + pinCount < MAX_PER_DAY[condition.density]) list.push(candidate);
    else unplaced.push(candidate);
  });

  const start = toMinutes(condition.activityStart);
  const end = toMinutes(condition.activityEnd);
  const days = trip.days.map((day) => {
    const timePins = pinned
      .filter((p) => p.dayNo === day.dayNo)
      .map(({ visit }) => ({ visit, from: toMinutes(visit.startTime), to: toMinutes(visit.startTime) + visit.stayMinutes }));
    const planned: AiPlannedVisit[] = [];
    let clock = start;
    for (const candidate of perDay.get(day.dayNo) ?? []) {
      const reused = reusable.get(candidate.candidateId);
      const stay = reused?.stayMinutes ?? MOCK_STAY[candidate.category ?? 'ETC'] ?? 60;
      let from = ceil5(clock + (planned.length > 0 || condition.lodgingPlace ? MOCK_TRAVEL_MINUTES : 0));
      // 고정 방문과 겹치면 그 뒤로
      for (const pin of timePins) if (from < pin.to && from + stay > pin.from) from = ceil5(pin.to + MOCK_TRAVEL_MINUTES);
      if (from + stay > end) {
        unplaced.push(candidate);
        continue;
      }
      planned.push({
        visitId: reused?.visitId ?? null,
        startTime: toHhMm(from),
        stayMinutes: stay,
        pinType: 'NONE',
        travelMinutes: planned.length > 0 || condition.lodgingPlace ? MOCK_TRAVEL_MINUTES : null,
        travelConfirmed: true,
        place: placeOf(candidate),
      });
      clock = from + stay;
    }
    timePins.forEach(({ visit }) =>
      planned.push({
        visitId: visit.visitId,
        startTime: visit.startTime,
        stayMinutes: visit.stayMinutes,
        pinType: visit.pinType,
        travelMinutes: MOCK_TRAVEL_MINUTES,
        travelConfirmed: true,
        place: placeOf(byId.get(visit.candidateId) as CandidateResponse),
      }),
    );
    planned.sort((a, b) => toMinutes(a.startTime) - toMinutes(b.startTime));
    return { dayNo: day.dayNo, date: day.dayDate, visits: planned };
  });

  // 서버처럼 영업시간은 모르므로 모든 장소가 '영업시간 미확인'. 필수 장소를 못 넣었으면 검토 필요
  const warnings: AiPlanWarning[] = days.flatMap((day) =>
    day.visits.map((visit) => ({
      type: 'OPENING_HOURS_UNKNOWN' as const,
      dayNo: day.dayNo,
      candidateId: visit.place.candidateId,
      visitId: visit.visitId,
    })),
  );
  const requiredUnplaced = unplaced.filter((candidate) => candidate.required);
  requiredUnplaced.forEach((candidate) =>
    warnings.push({ type: 'REQUIRED_UNPLACED', dayNo: null, candidateId: candidate.candidateId, visitId: null }),
  );
  const legs = days.reduce((count, day) => count + day.visits.filter((visit) => visit.travelMinutes !== null).length, 0);
  return {
    status: requiredUnplaced.length > 0 ? 'NEEDS_REVIEW' : 'NEEDS_CONFIRM',
    travelMode: condition.travelMode,
    days,
    unplacedPlaces: unplaced.map(placeOf),
    warnings,
    requiredMissing: requiredUnplaced.length,
    // 가짜 값: 기본 순서는 구간마다 3분 더 걸린다고 둔다
    travelTotal: { defaultOrderMinutes: legs * (MOCK_TRAVEL_MINUTES + 3), recommendedOrderMinutes: legs * MOCK_TRAVEL_MINUTES },
    baseline: visits.map(({ visit }) => ({ visitId: visit.visitId, version: visit.version })),
    repeatVisitsRemoved,
  };
}

export async function mockApplyAiPlan(tripId: number, request: AiApplyRequest): Promise<TimetableResponse> {
  if (appliedKeys.has(request.requestKey)) {
    throw new ApiError(409, 'AI_ALREADY_APPLIED', [], '이미 적용한 추천이에요.');
  }
  const current = await getTimetable(tripId);
  const currentVisits = current.days.flatMap((day) => day.visits.map((visit) => ({ dayNo: day.dayNo, visit })));
  const versions = new Map(currentVisits.map(({ visit }) => [visit.visitId, visit.version]));
  const sameBase =
    versions.size === request.plan.baseline.length &&
    request.plan.baseline.every((base) => versions.get(base.visitId) === base.version);
  if (!sameBase) {
    throw new ApiError(409, 'AI_PLAN_OUTDATED', [], '추천 이후 일정이 바뀌었어요. 다시 추천받아 주세요.');
  }
  // 서버 AiApplyService와 같은 순서: 빠진 방문 삭제 -> 바뀐 방문 수정 -> 새 장소 추가
  const planned = new Set<number>();
  const updates: ScheduleChange[] = [];
  const adds: ScheduleChange[] = [];
  request.plan.days.forEach((day) =>
    day.visits.forEach((visit) => {
      if (visit.visitId === null) {
        adds.push({ type: 'ADD', candidateId: visit.place.candidateId, dayNo: day.dayNo, startTime: visit.startTime, stayMinutes: visit.stayMinutes });
        return;
      }
      planned.add(visit.visitId);
      const now = currentVisits.find(({ visit: v }) => v.visitId === visit.visitId);
      if (now && (now.dayNo !== day.dayNo || now.visit.startTime !== visit.startTime || now.visit.stayMinutes !== visit.stayMinutes)) {
        updates.push({ type: 'UPDATE', visitId: visit.visitId, dayNo: day.dayNo, startTime: visit.startTime, stayMinutes: visit.stayMinutes });
      }
    }),
  );
  const deletes: ScheduleChange[] = currentVisits
    .filter(({ visit }) => !planned.has(visit.visitId) && visit.pinType === 'NONE')
    .map(({ visit }) => ({ type: 'DELETE', visitId: visit.visitId }));
  const changes = [...deletes, ...updates, ...adds];
  const result = changes.length > 0 ? await saveSchedule(tripId, { requestKey: request.requestKey, changes }) : current;
  appliedKeys.add(request.requestKey);
  return result;
}
