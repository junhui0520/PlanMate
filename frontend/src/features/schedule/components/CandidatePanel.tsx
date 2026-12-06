/*
 * B-06 후보 탭 (PLC-05-01 후보 추가·삭제, PLC-05-02 목록·배치 상태, PLC-05-03 필수 방문). 주소: /trips/:tripId/candidates
 * 왼쪽 40%: C의 장소 검색창(PLC-01-01) + 후보 목록 / 오른쪽 60%: C의 지도(MapView)
 * - 검색창에 입력하기 전에는 후보 목록, 입력하면 C의 검색 결과, X를 누르면 다시 후보 목록
 * - 검색 결과 카드·상세의 [후보에 추가](PLC-01-03, 소유자·편집 참여자만). 이미 후보면 [후보에 있음]
 *   [후보에 있음]을 다시 누르면 후보에서 뺀다(12/02 B 결정, 정의서 v35·v36). 그냥 후보는 바로,
 *   필수 방문 후보는 후보 카드와 같은 확인 창(12/02 B 결정, v36 요청),
 *   일정에 있는 후보는 "일정에서도 빠져요" 확인 창 후 그 방문들을 일정에서 지우고 후보에서 뺀다
 *   모양: 눌려 있는(켜진) 버튼 = 회색 채움 + 채운 체크(와이어프레임 회색 칩). 마우스를 올리면 테두리 + "후보에서 빼기"
 * - 후보 카드 [...] > [후보에서 삭제]도 같은 방식: 일정에 있는 후보면 확인 창에 "일정에서도 빠져요" 한 줄을 더한다
 *   (12/02 B 결정: 전에는 시간표에 있으면 삭제 불가였음, PLC-05-01 v35 반영 요청). 고정된 방문이 있으면 빼지 않음
 * - 검색 결과 카드·상세의 [일정에 추가](PLC-01-03·SCH-02-01, 11/23 결정): 이미 후보인 장소에도 보임(반복 방문 허용).
 *   일차 선택 창 [추가] -> 후보에 없으면 공동 후보에 먼저 추가 -> 그날 마지막 일정 뒤에 저장. [취소]하면 아무것도 저장 안 함
 * - 필터 [전체] [일정 없음] [필수 방문], 일정에 없는 후보가 있으면 필터 아래 안내 문구, 그 카드에는 "일정 없음" 글씨
 * - 구글 장소(해외)는 이름을 저장하지 않아 보이는 카드만 장소 정보를 받는다(11/30 결정). 국내(카카오)는 바로 보임
 * - 다른 참여자가 후보·일정·기간을 바꾸거나 끊겼다 다시 붙으면 목록을 다시 받는다(COL-06-01)
 * - 후보 카드·지도 핀을 누르면 목록 자리에 C의 장소 상세(PLC-02-01), [이전]으로 목록 복귀. 상세를 여는 동안 지도에는
 *   그 장소 핀 하나만(지도가 그 장소로 옮겨 감, 검색 결과 상세와 같게). 상세의 버튼은 검색 결과와 같은 renderActions
 * - 후보 카드 [...] > [일정에 추가](SCH-02-01): 일차 선택 창 -> 그날 마지막 일정 뒤에 바로 저장(시간은 서버가 채움)
 * - [내 보관함에서 불러오기](PLC-05-01): SavedPlaceImportModal
 * - 하트(PLC-04-01, D SavedPlaceHeart): 검색 결과 카드 오른쪽 위·장소 상세 장소명 오른쪽. 조회 참여자도 보임(내 보관함은 개인 것)
 */
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useLocation, useOutletContext } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import SavedPlaceHeart from '../../savedplace/components/SavedPlaceHeart';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Loading } from '../../../shared/components/Loading';
import { Modal } from '../../../shared/components/Modal';
import { formatDateShort } from '../../../shared/utils/date';
import { useToast } from '../../../shared/hooks/useToast';
import { useTripChanges, useTripRejoined } from '../../collab/hooks/useTripSync';
import { placeKey } from '../../place/api/placeApi';
import type { PlaceSearchItem } from '../../place/api/placeApi';
import { MapView } from '../../place/components/MapView';
import type { MapPin } from '../../place/components/MapView';
import { PlaceDetail } from '../../place/components/PlaceDetail';
import { PlaceSearch } from '../../place/components/PlaceSearch';
import {
  addCandidate,
  deleteCandidate,
  getCandidatePlaces,
  getCandidates,
  getTimetable,
  MAX_PLACE_LOOKUP,
  MAX_VISITS_PER_DAY,
  newRequestKey,
  saveSchedule as saveScheduleNow,
  setCandidateRequired,
} from '../api/scheduleApi';
import type { CandidateResponse, TimetableDay } from '../api/scheduleApi';
import { useChangedMarks, useReloadOnPeriodChange, useScheduleSave } from '../hooks/useSchedule';
import type { TripDetailOutletContext } from '../pages/TripDetailPage';
import { CandidateItem } from './CandidateItem';
import type { PlaceLoad } from './CandidateItem';
import { SavedPlaceImportModal } from './SavedPlaceImportModal';
import type { ImportResult } from './SavedPlaceImportModal';
import './CandidatePanel.css';

// 안내 문구 (기능정의서 PLC-05-01·02·03 그대로)
const MSG_EMPTY = '아직 후보가 없어요. 장소를 검색해 추가해 보세요.';
const MSG_LOAD_FAILED = '후보를 불러오지 못했어요.';
const MSG_UNSCHEDULED = '후보 중에 일정에 없는 장소가 있습니다.';
// 필터 결과가 없을 때 (정의서에 없던 문구, 12/04 B 결정)
const MSG_FILTER_EMPTY: Record<Exclude<Filter, 'ALL'>, string> = {
  UNSCHEDULED: '모든 후보가 일정에 들어 있어요.',
  REQUIRED: '필수 방문으로 표시한 후보가 없어요.',
};
const MSG_DELETE_CONFIRM = '후보에서 삭제할까요?';
const MSG_DELETE_REQUIRED = '필수 방문으로 표시된 장소예요.'; // 필수 방문 후보면 확인 창 맨 앞에 한 줄
const MSG_REQUIRED_FAILED = '바꾸지 못했어요. 다시 시도해 주세요.';
// 일정에 있는 후보를 뺄 때 확인 창 맨 앞 한 줄 (12/02 B 결정, 방문을 지우면 메모도 같이 삭제)
const MSG_DELETE_SCHEDULED = '일정에 들어 있는 장소예요. 후보에서 빼면 일정에서도 빠지고 메모도 삭제돼요.';
const MSG_DELETE_PINNED = '고정을 해제한 뒤 삭제할 수 있어요.'; // 고정된 방문이 있으면 (SCH-02-01 문구 그대로)
const MSG_DELETE_FAILED = '후보에서 빼지 못했어요. 다시 시도해 주세요.';

type Filter = 'ALL' | 'UNSCHEDULED' | 'REQUIRED';
const FILTERS: { value: Filter; label: string }[] = [
  { value: 'ALL', label: '전체' },
  { value: 'UNSCHEDULED', label: '일정 없음' },
  { value: 'REQUIRED', label: '필수 방문' },
];

type ListState = { status: 'loading' } | { status: 'error' } | { status: 'done'; items: CandidateResponse[] };

export function CandidatePanel() {
  const { trip, refreshTrip, aiAppliedCount } = useOutletContext<TripDetailOutletContext>();
  const tripId = trip.tripId;
  const canEdit = trip.myRole === 'OWNER' || trip.myRole === 'EDITOR';
  const toast = useToast();
  const location = useLocation();
  // 일정 탭 빈 날짜의 [후보에서 장소 추가하기]로 왔을 때만 검색창에 바로 커서 (11/30 C와 정함)
  const focusSearch = (location.state as { focusSearch?: boolean } | null)?.focusSearch === true;

  const [state, setState] = useState<ListState>({ status: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);
  const [filter, setFilter] = useState<Filter>('ALL');
  const [results, setResults] = useState<PlaceSearchItem[] | null>(null); // null = 후보 목록을 보여 줌
  const [highlightedId, setHighlightedId] = useState<number | string | null>(null);
  const [detailOpen, setDetailOpen] = useState<{ candidateId: number; openedAt: string } | null>(null); // 장소 상세 (PLC-02-01)
  const [adding, setAdding] = useState<Set<string>>(new Set()); // [후보에 추가] 처리 중인 장소 키
  const [deleteTarget, setDeleteTarget] = useState<CandidateResponse | null>(null);
  const [deleting, setDeleting] = useState(false);
  const [removing, setRemoving] = useState<Set<string>>(new Set()); // 검색 결과 [후보에 있음]으로 빼는 중인 장소 키
  // [일정에 추가]를 누른 대상: 후보 카드(후보) 또는 검색 결과(장소, 후보에 없을 수 있음)
  const [scheduleTarget, setScheduleTarget] = useState<ScheduleTarget | null>(null);
  const [addingForSchedule, setAddingForSchedule] = useState(false); // 검색 결과 장소를 후보에 먼저 넣는 중
  const scheduledCandidateId = useRef<number | null>(null); // 일정 저장이 끝나면 '일정 있음'으로 바꿀 후보

  // ===== 후보 목록 =====
  useEffect(() => {
    let ignore = false;
    getCandidates(tripId)
      .then((items) => {
        if (!ignore) setState({ status: 'done', items });
      })
      .catch((error: unknown) => {
        if (ignore || (error instanceof ApiError && error.status === 401)) return;
        setState({ status: 'error' });
      });
    return () => {
      ignore = true;
    };
  }, [tripId, reloadKey]);

  // 조용히 다시 받기 (빈 카드 없이). 다른 참여자 변경·다시 연결·일부 실패 뒤
  const reload = useCallback(() => setReloadKey((k) => k + 1), []);
  useTripChanges(tripId, (message) => {
    // 후보 추가·삭제·별, 일정 추가·삭제(배치 상태), 기간 변경(일정 비움)
    if (message.changeType === 'CANDIDATE' || message.changeType === 'VISIT' || message.changeType === 'TRIP_PERIOD') reload();
  });
  useTripRejoined(tripId, reload);
  useReloadOnPeriodChange(trip.startDate, trip.endDate, reload); // 기간을 바꾸면 카드가 바로 '일정 없음'으로
  // AI 추천을 적용하면 배치 상태가 바뀐다(내 저장은 나한테 전파가 안 옴). 처음 그릴 때는 건너뜀
  const handledAiCount = useRef(aiAppliedCount);
  useEffect(() => {
    if (handledAiCount.current === aiAppliedCount) return;
    handledAiCount.current = aiAppliedCount;
    reload();
  }, [aiAppliedCount, reload]);
  const changedMarks = useChangedMarks(tripId); // 바뀐 항목 점 (COL-06-01)

  const items = useMemo(() => (state.status === 'done' ? state.items : []), [state]);

  // ===== 구글 장소: 보이는 카드만 장소 정보 받기 =====
  const [placeLoads, setPlaceLoads] = useState<Map<number, PlaceLoad>>(new Map());
  const pending = useRef<Set<number>>(new Set());
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);

  // 화면에 들어온 카드를 잠깐 모았다가 한 번에 요청 (스크롤 중 한 장씩 따로 부르지 않게)
  const requestPlaces = useCallback(
    (candidateIds: number[]) => {
      candidateIds.forEach((id) => pending.current.add(id));
      setPlaceLoads((prev) => {
        const next = new Map(prev);
        candidateIds.forEach((id) => next.set(id, { status: 'loading' }));
        return next;
      });
      if (timer.current !== null) return;
      timer.current = setTimeout(() => {
        timer.current = null;
        const ids = [...pending.current].slice(0, MAX_PLACE_LOOKUP);
        ids.forEach((id) => pending.current.delete(id));
        getCandidatePlaces(tripId, ids)
          .then((places) => {
            setPlaceLoads((prev) => {
              const next = new Map(prev);
              ids.forEach((id) => {
                const place = places.find((p) => p.candidateId === id);
                // 이름이 비어 있으면 구글에서 받아 오지 못한 것 -> 그 카드만 실패 표시
                next.set(id, place && place.placeName ? { status: 'loaded', place } : { status: 'failed' });
              });
              return next;
            });
          })
          .catch(() => {
            setPlaceLoads((prev) => {
              const next = new Map(prev);
              ids.forEach((id) => next.set(id, { status: 'failed' }));
              return next;
            });
          });
      }, 100);
    },
    [tripId],
  );
  useEffect(
    () => () => {
      if (timer.current !== null) clearTimeout(timer.current);
    },
    [],
  );

  // ===== 필터·안내 =====
  const shownItems = items.filter((c) =>
    filter === 'UNSCHEDULED' ? !c.scheduled : filter === 'REQUIRED' ? c.required : true,
  );
  const hasUnscheduled = items.some((c) => !c.scheduled);
  const candidateByKey = useMemo(() => new Map(items.map((c) => [placeKey(c), c])), [items]); // 장소 키 -> 후보

  // ===== PLC-05-01 [내 보관함에서 불러오기] =====
  const [importOpen, setImportOpen] = useState(false);
  const candidateKeys = useMemo(() => new Set(candidateByKey.keys()), [candidateByKey]);
  const onImported = (result: ImportResult) => {
    setImportOpen(false);
    if (result.added.length > 0 || result.skipped > 0) reload(); // 새 후보(구글 장소 이름 포함)를 다시 받는다
    if (result.stoppedMessage) {
      toast.show({ message: result.stoppedMessage, type: 'error' }); // 개수 초과·권한 없음 등은 서버 문구 그대로
    } else if (result.skipped > 0) {
      toast.show({
        message: `${result.selected}개 중 ${result.added.length}개를 추가했어요. 이미 후보인 장소는 건너뛰었어요.`,
      });
    }
  };

  // ===== PLC-05-01 [후보에 추가] (검색 결과 카드) =====
  // 성공하면 새 후보, 실패하면 null (안내는 여기서 띄움). [일정에 추가]도 후보에 없는 장소를 이걸로 먼저 넣는다
  const add = async (item: PlaceSearchItem): Promise<CandidateResponse | null> => {
    const { place } = item;
    if (place.provider === 'ADDRESS' || place.placeId === null || place.lat === null || place.lng === null) return null;
    const key = placeKey(place);
    setAdding((prev) => new Set(prev).add(key));
    try {
      const created = await addCandidate(tripId, {
        provider: place.provider,
        placeId: place.placeId,
        placeName: place.placeName,
        address: place.address,
        lat: place.lat,
        lng: place.lng,
        category: place.category,
      });
      // 새 후보는 맨 위. 구글 장소는 저장하지 않아 이름이 없으니 검색 결과 값을 그대로 보여 준다
      if (created.provider === 'GOOGLE') {
        setPlaceLoads((prev) =>
          new Map(prev).set(created.candidateId, {
            status: 'loaded',
            place: { ...created, placeName: place.placeName, address: place.address, category: place.category },
          }),
        );
      }
      setState((prev) => (prev.status === 'done' ? { status: 'done', items: [created, ...prev.items] } : prev));
      return created;
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) return null;
      // 중복·개수 초과·권한 없음은 서버 문구 그대로 (기능정의서 PLC-05-01)
      if (error instanceof ApiError && error.message) toast.show({ message: error.message, type: 'error' });
      if (error instanceof ApiError && error.code === 'CANDIDATE_DUPLICATE') reload(); // 그사이 다른 참여자가 추가
      return null;
    } finally {
      setAdding((prev) => {
        const next = new Set(prev);
        next.delete(key);
        return next;
      });
    }
  };

  // 검색 결과 카드·상세 오른쪽 버튼 (소유자·편집 참여자만): [후보에 추가] 또는 "후보에 있음" + [일정에 추가]
  const renderActions = (item: PlaceSearchItem) => {
    const key = placeKey(item.place);
    // 장소 ID·장소명·좌표가 없으면 넘길 수 없음 (PLC-01-03 '넘기기 전 필수값 확인')
    const incomplete = !item.place.placeId || !item.place.placeName || item.place.lat === null || item.place.lng === null;
    const scheduleButton = (
      <Button variant="secondary" disabled={incomplete} onClick={() => setScheduleTarget({ kind: 'SEARCH', item })}>
        일정에 추가
      </Button>
    );
    const candidate = candidateByKey.get(key);
    if (candidate) {
      return (
        <>
          {/* 다시 누르면 후보에서 뺌. 일정에 있거나 필수 방문이면 확인 창 먼저 (후보 카드 [후보에서 삭제]와 같은 창) */}
          <Button
            variant="secondary"
            className="candidate-tab__toggle candidate-tab__in-list"
            aria-pressed
            aria-label="후보에 있음, 누르면 후보에서 빼기"
            loading={removing.has(key)}
            loadingText="빼는 중..."
            onClick={() =>
              candidate.scheduled || candidate.required
                ? setDeleteTarget(candidate)
                : void removeFromSearch(candidate)
            }
          >
            <CheckIcon filled />
            <span className="candidate-tab__in-list-label">후보에 있음</span>
            <span className="candidate-tab__in-list-hover">후보에서 빼기</span>
          </Button>
          {scheduleButton}
        </>
      );
    }
    return (
      <>
        <Button
          variant="secondary"
          className="candidate-tab__toggle"
          disabled={incomplete}
          loading={adding.has(key)}
          loadingText="추가 중..."
          onClick={() => void add(item)}
        >
          <CheckIcon filled={false} />
          후보에 추가
        </Button>
        {scheduleButton}
      </>
    );
  };

  // ===== PLC-05-03 별 (누르면 화면 먼저 바꾸고, 실패하면 되돌림) =====
  const toggleRequired = async (candidate: CandidateResponse) => {
    const next = !candidate.required;
    const apply = (required: boolean) =>
      setState((prev) =>
        prev.status === 'done'
          ? {
              status: 'done',
              items: prev.items.map((c) => (c.candidateId === candidate.candidateId ? { ...c, required } : c)),
            }
          : prev,
      );
    apply(next);
    try {
      await setCandidateRequired(tripId, candidate.candidateId, next);
    } catch (error) {
      apply(!next);
      if (error instanceof ApiError && error.status === 401) return;
      const message = error instanceof ApiError && error.code === 'EDIT_PERMISSION_DENIED' ? error.message : MSG_REQUIRED_FAILED;
      toast.show({ message, type: 'error' });
    }
  };

  // ===== PLC-05-01 [후보에서 삭제] =====
  // 후보 하나 빼기 (카드 [...] > [후보에서 삭제] 확인 창, 검색 결과 [후보에 있음] 공통)
  const removeCandidate = async (target: CandidateResponse) => {
    try {
      if (target.scheduled) {
        // 이 후보로 만든 방문을 먼저 일정에서 지운다(메모도 같이). 서버는 일정에 있는 후보 삭제를 막아서(PLC-05-01)
        const timetable = await getTimetable(tripId);
        const visits = timetable.days.flatMap((day) => day.visits).filter((v) => v.candidateId === target.candidateId);
        if (visits.some((v) => v.pinType !== 'NONE')) {
          toast.show({ message: MSG_DELETE_PINNED, type: 'error' });
          return;
        }
        if (visits.length > 0) {
          await saveScheduleNow(tripId, {
            requestKey: newRequestKey(),
            changes: visits.map((v) => ({ type: 'DELETE' as const, visitId: v.visitId })),
          });
        }
      }
      await deleteCandidate(tripId, target.candidateId);
      setState((prev) =>
        prev.status === 'done' ? { status: 'done', items: prev.items.filter((c) => c.candidateId !== target.candidateId) } : prev,
      );
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) return;
      if (error instanceof ApiError && error.code === 'RESOURCE_NOT_ACCESSIBLE') {
        reload(); // 그사이 다른 참여자가 지움 -> 목록에서 빠진다
      } else {
        // 시간표에 있음(그사이 다른 참여자가 넣음)·권한 없음·고정은 서버 문구 그대로
        const message = error instanceof ApiError && error.message ? error.message : MSG_DELETE_FAILED;
        toast.show({ message, type: 'error' });
      }
    }
  };

  const confirmDelete = async () => {
    if (!deleteTarget) return;
    setDeleting(true);
    try {
      await removeCandidate(deleteTarget);
    } finally {
      setDeleting(false);
      setDeleteTarget(null);
    }
  };

  // 검색 결과 [후보에 있음]: 확인 창 없이 바로 뺀다 (버튼이 '빼는 중...' -> [후보에 추가]로 돌아감)
  const removeFromSearch = async (target: CandidateResponse) => {
    const key = placeKey(target);
    setRemoving((prev) => new Set(prev).add(key));
    try {
      await removeCandidate(target);
    } finally {
      setRemoving((prev) => {
        const next = new Set(prev);
        next.delete(key);
        return next;
      });
    }
  };

  // ===== SCH-02-01 [일정에 추가] (일차 선택 창에서 [추가]) =====
  const { save: saveSchedule, saving: scheduling } = useScheduleSave(tripId, {
    // 성공 안내 없음: 카드의 "일정 없음"이 바로 사라진다
    onSaved: () => {
      const candidateId = scheduledCandidateId.current;
      scheduledCandidateId.current = null;
      setScheduleTarget(null);
      if (candidateId === null) return;
      setState((prev) =>
        prev.status === 'done'
          ? {
              status: 'done',
              items: prev.items.map((c) => (c.candidateId === candidateId ? { ...c, scheduled: true } : c)),
            }
          : prev,
      );
    },
    onReload: reload,
    onPermissionChanged: () => {
      setScheduleTarget(null);
      refreshTrip();
    },
  });
  const addToSchedule = async (dayNo: number) => {
    if (!scheduleTarget) return;
    let candidateId: number;
    if (scheduleTarget.kind === 'CANDIDATE') {
      candidateId = scheduleTarget.candidate.candidateId;
    } else {
      // 검색 결과: 이미 후보면 그 후보로, 아니면 공동 후보에 먼저 추가 (PLC-05-01)
      const key = placeKey(scheduleTarget.item.place);
      const existing = items.find((c) => placeKey(c) === key);
      if (existing) {
        candidateId = existing.candidateId;
      } else {
        setAddingForSchedule(true);
        const created = await add(scheduleTarget.item);
        setAddingForSchedule(false);
        if (!created) {
          setScheduleTarget(null); // 후보 추가 실패 안내는 add가 띄움. 일정도 저장하지 않음
          return;
        }
        candidateId = created.candidateId;
      }
    }
    scheduledCandidateId.current = candidateId;
    void saveSchedule([{ type: 'ADD', candidateId, dayNo }]);
  };

  // ===== PLC-02-01 후보 카드·지도 핀 -> 장소 상세 =====
  // 상세를 연 후보 (검색 중이면 닫힘, 그 후보가 빠지면 저절로 닫힘)
  const detailCandidate =
    results === null ? (items.find((c) => c.candidateId === detailOpen?.candidateId) ?? null) : null;
  const openDetail = (candidateId: number) => {
    setHighlightedId(candidateId); // 카드·핀 강조는 그대로
    setDetailOpen({ candidateId, openedAt: new Date().toISOString() });
  };
  // 상세에 넘길 장소: 구글 후보는 이름 등을 저장하지 않아 받아 둔 값(placeLoads)을 쓴다
  const detailPlace = (candidate: CandidateResponse): PlaceSearchItem['place'] => {
    const load = placeLoads.get(candidate.candidateId);
    const shown = load?.status === 'loaded' ? load.place : candidate;
    return {
      provider: candidate.provider,
      placeId: candidate.placeId,
      placeName: shown.placeName,
      address: shown.address,
      lat: candidate.lat,
      lng: candidate.lng,
      category: shown.category,
      fetchedAt: detailOpen?.openedAt ?? '',
    };
  };

  // ===== 지도 핀 (검색 중이면 검색 결과, 아니면 지금 필터의 후보. 상세를 열면 그 후보 하나만) =====
  const pins: MapPin[] =
    results !== null
      ? results.map((item) => {
          const key = placeKey(item.place);
          const candidate = items.find((c) => placeKey(c) === key);
          return {
            kind: 'PLACE',
            id: key,
            placeName: item.place.placeName ?? '',
            lat: item.place.lat,
            lng: item.place.lng,
            mark: candidate ? (candidate.required ? 'REQUIRED' : 'CANDIDATE') : 'NONE',
          };
        })
      : (detailCandidate ? [detailCandidate] : shownItems).map((c) => {
          const load = placeLoads.get(c.candidateId);
          return {
            kind: 'PLACE',
            id: c.candidateId,
            placeName: (load?.status === 'loaded' ? load.place.placeName : c.placeName) ?? '',
            lat: c.lat,
            lng: c.lng,
            mark: c.required ? 'REQUIRED' : 'CANDIDATE', // 후보는 체크, 필수 방문은 별 (PLC-05-02)
          };
        });

  return (
    <div className="candidate-tab">
      <div className="candidate-tab__list">
        <PlaceSearch
          tripId={tripId}
          autoFocus={focusSearch}
          onResultsChange={(next) => {
            setResults(next);
            if (next !== null) setDetailOpen(null); // 검색을 시작하면 후보 상세는 닫는다
          }}
          renderActions={canEdit ? renderActions : undefined}
          renderFavorite={(item) => <SavedPlaceHeart place={item.place} />}
          highlightedKey={typeof highlightedId === 'string' ? highlightedId : null}
        />

        {detailCandidate && (
          <PlaceDetail
            key={detailCandidate.candidateId}
            tripId={tripId}
            place={detailPlace(detailCandidate)}
            actions={
              <>
                <SavedPlaceHeart place={detailPlace(detailCandidate)} />
                {canEdit &&
                  renderActions({ place: detailPlace(detailCandidate), distanceMeters: 0, farFromCenter: false })}
              </>
            }
            onBack={() => setDetailOpen(null)}
          />
        )}

        {/* 상세를 여는 동안 목록은 숨기기만 한다(필터·스크롤 위치 유지) */}
        {results === null && (
          <div hidden={detailCandidate !== null}>
            <div className="candidate-tab__filters" role="group" aria-label="후보 필터">
              {canEdit && (
                <Button variant="secondary" className="candidate-tab__import" onClick={() => setImportOpen(true)}>
                  내 보관함에서 불러오기
                </Button>
              )}
              {/* 회색 알약 묶음 안에서 고른 칸만 흰 알약 (디자인2 B-06, 여행 탭과 같은 모양) */}
              <div className="candidate-tab__filter-group">
                {FILTERS.map((f) => (
                  <button
                    key={f.value}
                    type="button"
                    className={`candidate-tab__filter${filter === f.value ? ' is-active' : ''}`}
                    aria-pressed={filter === f.value}
                    onClick={() => setFilter(f.value)}
                  >
                    {f.label}
                  </button>
                ))}
              </div>
            </div>
            {state.status === 'done' && hasUnscheduled && <p className="candidate-tab__notice">{MSG_UNSCHEDULED}</p>}

            {/* 불러오는 중: 빈 카드 3개, 스피너 없음 */}
            {state.status === 'loading' && <Loading count={3} />}
            {state.status === 'error' && (
              <EmptyState
                message={MSG_LOAD_FAILED}
                action={
                  <Button
                    variant="secondary"
                    onClick={() => {
                      setState({ status: 'loading' });
                      reload();
                    }}
                  >
                    다시 시도
                  </Button>
                }
              />
            )}
            {state.status === 'done' && items.length === 0 && <EmptyState message={MSG_EMPTY} />}
            {state.status === 'done' && items.length > 0 && shownItems.length === 0 && filter !== 'ALL' && (
              <EmptyState message={MSG_FILTER_EMPTY[filter]} />
            )}

            {shownItems.length > 0 && (
              <ul className="candidate-tab__items">
                {shownItems.map((candidate) => (
                  <CandidateItem
                    key={candidate.candidateId}
                    candidate={candidate}
                    placeLoad={placeLoads.get(candidate.candidateId)}
                    canEdit={canEdit}
                    highlighted={highlightedId === candidate.candidateId}
                    changed={changedMarks.candidateIds.has(candidate.candidateId)}
                    onSelect={() => openDetail(candidate.candidateId)}
                    onVisible={() => requestPlaces([candidate.candidateId])}
                    onRetry={() => requestPlaces([candidate.candidateId])}
                    onToggleRequired={() => void toggleRequired(candidate)}
                    onAddToSchedule={() => setScheduleTarget({ kind: 'CANDIDATE', candidate })}
                    onDelete={() => setDeleteTarget(candidate)}
                  />
                ))}
              </ul>
            )}
          </div>
        )}
      </div>

      <div className="candidate-tab__map">
        <MapView
          provider={trip.city.mapProvider}
          mode="EDIT"
          center={{ lat: trip.city.centerLat, lng: trip.city.centerLng }}
          pins={pins}
          selectedDay="ALL"
          highlightedId={highlightedId}
          // 후보 핀 -> 장소 상세 / 검색 결과 핀 -> 그 결과 카드 강조 (상세는 C 검색 화면이 엶)
          onPinClick={(id) => (typeof id === 'number' ? openDetail(id) : setHighlightedId(id))}
        />
      </div>

      <SavedPlaceImportModal
        open={importOpen}
        tripId={tripId}
        candidateKeys={candidateKeys}
        onClose={() => setImportOpen(false)}
        onDone={onImported}
      />
      <ConfirmDialog
        open={deleteTarget !== null}
        message={
          <>
            {deleteTarget?.scheduled && (
              <>
                {MSG_DELETE_SCHEDULED}
                <br />
              </>
            )}
            {deleteTarget?.required && (
              <>
                {MSG_DELETE_REQUIRED}
                <br />
              </>
            )}
            {MSG_DELETE_CONFIRM}
          </>
        }
        confirmLabel="삭제"
        confirmLoading={deleting}
        confirmLoadingText="삭제 중..."
        onConfirm={() => void confirmDelete()}
        onCancel={() => setDeleteTarget(null)}
      />


      {scheduleTarget && (
        <DayPickModal
          tripId={tripId}
          saving={scheduling || addingForSchedule}
          onAdd={(dayNo) => void addToSchedule(dayNo)}
          onCancel={() => setScheduleTarget(null)}
        />
      )}
    </div>
  );
}

/** [일정에 추가]를 누른 대상: 후보 카드의 후보, 또는 검색 결과의 장소(후보에 없으면 [추가] 때 후보에 먼저 넣음) */
type ScheduleTarget = { kind: 'CANDIDATE'; candidate: CandidateResponse } | { kind: 'SEARCH'; item: PlaceSearchItem };

// 안내 문구 (기능정의서 SCH-02-01 그대로)
const MSG_DAY_FULL = '그날은 이미 25개의 일정이 있어요.';
const MSG_DAYS_FAILED = '일정을 불러오지 못했어요.';

interface DayPickModalProps {
  tripId: number;
  saving: boolean;
  onAdd: (dayNo: number) => void;
  onCancel: () => void;
}

/*
 * SCH-02-01 일차 선택 창: 일차별 한 줄 "1일차 11.05(목) · 일정 4개", 하나만 선택.
 * 그날 일정이 25개면 고를 수 없음. [추가]는 일차를 골랐을 때만 활성. 시간 입력 칸 없음(추가한 뒤 [수정]에서 바꿈)
 * 열 때마다 시간표를 받아 그날 일정 개수를 보여 준다(다른 참여자가 그사이 추가했을 수 있어서)
 */
function DayPickModal({ tripId, saving, onAdd, onCancel }: DayPickModalProps) {
  const [days, setDays] = useState<TimetableDay[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [selected, setSelected] = useState<number | null>(null);

  useEffect(() => {
    let ignore = false;
    getTimetable(tripId)
      .then((timetable) => {
        if (!ignore) setDays(timetable.days);
      })
      .catch(() => {
        if (!ignore) setFailed(true);
      });
    return () => {
      ignore = true;
    };
  }, [tripId]);

  return (
    <Modal
      open
      title="일정에 추가"
      size="sm"
      // 디자인2 B-07: [취소] 대신 제목 줄 [×]. 추가하는 중에는 닫지 않음
      onClose={saving ? undefined : onCancel}
      footer={
        <Button
          disabled={selected === null}
          loading={saving}
          loadingText="추가 중..."
          onClick={() => selected !== null && onAdd(selected)}
        >
          추가
        </Button>
      }
    >
      {days === null && !failed && <Loading count={3} />}
      {failed && <p className="day-pick__failed">{MSG_DAYS_FAILED}</p>}
      {days && (
        <ul className="day-pick" role="radiogroup" aria-label="일차">
          {days.map((day) => {
            const full = day.visits.length >= MAX_VISITS_PER_DAY;
            return (
              <li key={day.dayNo}>
                <label className={full ? 'day-pick__row is-disabled' : 'day-pick__row'} title={full ? MSG_DAY_FULL : undefined}>
                  <input
                    type="radio"
                    name="day-pick"
                    value={day.dayNo}
                    checked={selected === day.dayNo}
                    disabled={full || saving}
                    onChange={() => setSelected(day.dayNo)}
                  />
                  {day.dayNo}일차 {formatDateShort(day.date)} · 일정 {day.visits.length}개
                </label>
              </li>
            );
          })}
        </ul>
      )}
    </Modal>
  );
}

// [후보에 추가] 앞 빈 체크 / "후보에 있음" 앞 채운 체크 (PLC-01-03, 11/13 결정)
function CheckIcon({ filled }: { filled: boolean }) {
  return (
    <svg className="candidate-tab__check" width="14" height="14" viewBox="0 0 16 16" aria-hidden="true">
      <circle cx="8" cy="8" r="6.5" fill={filled ? 'currentColor' : 'none'} stroke="currentColor" strokeWidth="1.3" />
      <path
        d="m5 8.2 2 2 4-4.2"
        fill="none"
        stroke={filled ? 'var(--color-bg)' : 'currentColor'}
        strokeWidth="1.4"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}
