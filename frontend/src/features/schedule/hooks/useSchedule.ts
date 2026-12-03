/*
 * 시간표 가져오기·저장 (SCH-01-01, SCH-06-01). 약속: contracts/schedule.yaml
 *
 * useSchedule(tripId, viewDayNo): 여행 전체 시간표 + 다른 참여자 변경·다시 연결 때 조용히 다시 받기(COL-06-01)
 *   viewDayNo는 해외 여행만 넘긴다. 날짜 탭을 바꾸면 그 일차 구글 이동시간을 받으려고 조용히 다시 받는다
 * useScheduleSave(tripId, 콜백): 편집 동작 1건 저장. 일정 탭과 후보 탭의 [일정에 추가]가 같이 쓴다
 *
 * 저장 규칙 (SCH-06-01)
 * - 저장 버튼 없음. 편집 동작마다 바로 저장하고, 성공하면 서버가 돌려준 최신 시간표로 바꾼다(성공 안내 없음)
 * - 화면은 저장이 끝나기 전에 미리 바꾸지 않는다. 그래서 실패해도 되돌릴 것이 없고, 저장된 것처럼 보이지 않는다
 * - 실패 안내는 화면 아래 가운데 상태 창(자동으로 사라지지 않음). [다시 시도]는 같은 요청 식별값으로 다시 보낸다
 */
import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { useToast } from '../../../shared/hooks/useToast';
import { useTripChanges, useTripRejoined, useUnreadCountPush } from '../../collab/hooks/useTripSync';
import { USE_MOCK } from '../../trip/api/tripApi';
import { MOCK_SYNC_PREVIEW } from '../../trip/mockData';
import { getChangedMarks, getTimetable, newRequestKey, saveSchedule } from '../api/scheduleApi';
import type { ScheduleChange, TimetableResponse } from '../api/scheduleApi';

// 안내 문구 (기능정의서 SCH-06-01 그대로)
const MSG_SAVE_NETWORK = '저장하지 못했어요. (이유: 서버 연결이 끊겼어요)';
const MSG_PERMISSION_CHANGED = '편집 권한이 바뀌어 저장할 수 없어요.';
const MSG_INVALID = (count: number) => `확인이 필요한 일정이 ${count}개 있어요. 아무 변경도 저장되지 않았어요.`;

export type TimetableState =
  | { status: 'loading' }
  | { status: 'error' }
  | { status: 'done'; timetable: TimetableResponse };

/** SCH-01-01 여행 전체 시간표. reload()는 빈 카드 없이 조용히 다시 받는다 */
export function useSchedule(tripId: number, viewDayNo?: number) {
  const [state, setState] = useState<TimetableState>({ status: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    let ignore = false;
    getTimetable(tripId, viewDayNo)
      .then((timetable) => {
        if (!ignore) setState({ status: 'done', timetable });
      })
      .catch((error: unknown) => {
        if (ignore || (error instanceof ApiError && error.status === 401)) return;
        // 이미 보여 주던 시간표가 있으면 그대로 두고(조용히 다시 받기 실패), 처음 열 때만 실패 표시
        setState((prev) => (prev.status === 'done' ? prev : { status: 'error' }));
      });
    return () => {
      ignore = true;
    };
  }, [tripId, viewDayNo, reloadKey]);

  const reload = useCallback(() => setReloadKey((k) => k + 1), []);
  const retry = useCallback(() => {
    setState({ status: 'loading' });
    setReloadKey((k) => k + 1);
  }, []);
  // 저장 성공 응답(최신 시간표)으로 바로 바꾸기
  const replace = useCallback((timetable: TimetableResponse) => setState({ status: 'done', timetable }), []);

  // 다시 받기 (COL-06-01): 다른 참여자가 일정·메모·후보(장소 이름·별)·기간·이동수단을 바꿈,
  // C의 구간 조회가 끝남(ROUTE_SEGMENT: "경로 확인 중..." -> 이동시간), 끊겼다 다시 붙음
  const syncEnabled = !USE_MOCK || MOCK_SYNC_PREVIEW;
  useTripChanges(
    tripId,
    (message) => {
      if (['VISIT', 'MEMO', 'CANDIDATE', 'TRIP_PERIOD', 'TRIP_INFO', 'ROUTE_SEGMENT'].includes(message.changeType)) {
        reload();
      }
    },
    syncEnabled,
  );
  useTripRejoined(tripId, reload, syncEnabled);

  return { state, reload, retry, replace };
}

export interface ScheduleSaveCallbacks {
  /** 저장 성공: 서버가 돌려준 최신 시간표 */
  onSaved: (timetable: TimetableResponse) => void;
  /** 시간표를 다시 받아야 할 때 (고정 오류·이미 삭제된 일정) */
  onReload: () => void;
  /** 편집 권한이 바뀜·참여 종료·휴지통: 여행 정보를 다시 받아 편집 불가로 바꾼다 */
  onPermissionChanged: () => void;
}

/**
 * SCH-06-01 편집 동작 1건 저장. save(changes)는 성공하면 true.
 * 실패하면 원인별 안내 (그 동작은 화면에 반영하지 않았으므로 되돌릴 것은 없다)
 * - 네트워크·서버: "저장하지 못했어요. (이유: 서버 연결이 끊겼어요)" [다시 시도] [닫기]
 * - 권한 변경: "편집 권한이 바뀌어 저장할 수 없어요." + 여행 정보 다시 받기
 * - 형식: "확인이 필요한 일정이 n개 있어요. 아무 변경도 저장되지 않았어요." (n = 문제 항목 수)
 * - 고정: 서버 문구 + 시간표를 다시 받아 최신 고정 상태 표시
 * - 이미 삭제됨: 서버 문구 + 시간표 다시 받기
 * - 그 밖(25개 초과 같은 항목 문구가 하나뿐): 항목 문구
 */
export function useScheduleSave(tripId: number, callbacks: ScheduleSaveCallbacks) {
  const toast = useToast();
  const [saving, setSaving] = useState(false);
  const callbacksRef = useRef(callbacks);
  useEffect(() => {
    callbacksRef.current = callbacks;
  });

  const send = useCallback(
    // 이름 있는 함수: [다시 시도]가 자기 자신을 같은 요청 식별값으로 다시 부른다
    async function sendOnce(requestKey: string, changes: ScheduleChange[]): Promise<boolean> {
      setSaving(true);
      try {
        const timetable = await saveSchedule(tripId, { requestKey, changes });
        toast.close(); // 앞선 실패 안내가 남아 있으면 닫기
        callbacksRef.current.onSaved(timetable);
        return true;
      } catch (error) {
        if (error instanceof ApiError && error.status === 401) return false; // client.ts가 로그인 화면으로
        const { onReload, onPermissionChanged } = callbacksRef.current;
        if (!(error instanceof ApiError) || error.status === 0 || error.status >= 500) {
          toast.show({
            message: MSG_SAVE_NETWORK,
            type: 'error',
            action: { label: '다시 시도', onClick: () => void sendOnce(requestKey, changes) },
            closeLabel: '닫기',
          });
        } else if (
          error.code === 'SCHEDULE_EDIT_PERMISSION_CHANGED' ||
          error.code === 'RESOURCE_NOT_ACCESSIBLE' ||
          error.code === 'EDIT_PERMISSION_DENIED'
        ) {
          toast.show({ message: MSG_PERMISSION_CHANGED, type: 'error' });
          onPermissionChanged();
        } else if (error.code === 'SCHEDULE_INVALID') {
          // 문제가 하나뿐이면 그 항목 문구(예: "그날은 이미 25개의 일정이 있어요.")가 더 알기 쉽다
          const message =
            error.fieldErrors.length === 1 ? error.fieldErrors[0].message : MSG_INVALID(error.fieldErrors.length);
          toast.show({ message, type: 'error' });
        } else if (error.code === 'VISIT_PINNED' || error.code === 'VISIT_ALREADY_DELETED') {
          toast.show({ message: error.message, type: 'error' });
          onReload();
        } else {
          toast.show({ message: error.message || MSG_SAVE_NETWORK, type: 'error' });
        }
        return false;
      } finally {
        setSaving(false);
      }
    },
    [tripId, toast],
  );

  /** 편집 동작 1건 저장 (새 요청 식별값) */
  const save = useCallback((changes: ScheduleChange[]) => send(newRequestKey(), changes), [send]);

  return { save, saving };
}

/**
 * TRP-03-03 기간이 바뀌면 reload() 한 번 (처음 그릴 때는 부르지 않음).
 * 내가 기간을 바꾸면 서버는 다른 참여자에게만 TRIP_PERIOD를 보내서, 내 화면은 여행 정보(기간)가 바뀐 걸 보고 다시 받는다.
 * 예: 설정 창에서 [변경] -> 위쪽 기간이 바뀌는 순간 시간표가 빈 일정으로, 후보 카드가 '일정 없음'으로
 */
export function useReloadOnPeriodChange(startDate: string, endDate: string, reload: () => void) {
  const period = `${startDate}|${endDate}`;
  const lastPeriod = useRef(period);
  useEffect(() => {
    if (lastPeriod.current === period) return;
    lastPeriod.current = period;
    reload();
  }, [period, reload]);
}

/**
 * COL-06-01 바뀐 항목 점: 안 읽은 일정 변경 알림이 있는 방문·후보 ID.
 * 읽지 않은 알림 수(UNREAD_COUNT)가 오거나 다시 연결되면 다시 받는다. 알림함(A)에서 읽으면 UNREAD_COUNT가 와서 점이 바로 빠진다.
 * 실패해도 점만 안 보일 뿐이라 안내 없이 빈 목록으로 둔다
 */
export function useChangedMarks(tripId: number) {
  const [marks, setMarks] = useState<{ visitIds: Set<number>; candidateIds: Set<number> }>(() => ({
    visitIds: new Set(),
    candidateIds: new Set(),
  }));
  const [reloadKey, setReloadKey] = useState(0);
  const reload = useCallback(() => setReloadKey((k) => k + 1), []);

  useEffect(() => {
    let ignore = false;
    getChangedMarks(tripId)
      .then((res) => {
        if (!ignore) setMarks({ visitIds: new Set(res.visitIds), candidateIds: new Set(res.candidateIds) });
      })
      .catch(() => {
        // 점은 보조 표시라 실패해도 조용히 둔다
      });
    return () => {
      ignore = true;
    };
  }, [tripId, reloadKey]);

  // 다시 받기: TRIP_CHANGED가 아니라 UNREAD_COUNT를 받을 때 (12/03 A).
  // 알림은 일정 저장이 커밋된 뒤 새 트랜잭션에서 저장돼서, TRIP_CHANGED 직후에 부르면 새 점을 놓칠 수 있다.
  // UNREAD_COUNT는 알림 저장 뒤에 오고, 알림함에서 읽었을 때도 와서 읽은 점이 바로 사라진다
  const syncEnabled = !USE_MOCK || MOCK_SYNC_PREVIEW;
  useUnreadCountPush(reload, syncEnabled);
  useTripRejoined(tripId, reload, syncEnabled);

  return marks;
}
