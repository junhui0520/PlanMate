/*
 * B-03 여행 화면 (TRP-02-02 상세 진입·권한 재확인 + 탭 틀). 주소: /trips/:tripId
 * - 열 때마다 서버가 참여 관계·여행 상태를 다시 확인한다 (목록을 불러온 시점 정보로 판단하지 않음)
 * - 위쪽: 제목·기간·인원·도시, 오른쪽 아이콘 AI 추천·공유하기·여행 설정, 탭 [일정] [후보] [경비] [체크리스트]
 * - 탭 주소 (11/29 B·D 정함): 일정 /trips/:tripId, 후보 /candidates, 경비 /budget(D), 체크리스트 /checklist
 *   일정 탭은 이 화면이 직접 그리고, 다른 탭은 router.tsx의 하위 화면을 <Outlet />에 넣는다.
 *   하위 화면은 useOutletContext<TripDetailOutletContext>()로 여행 정보를 받을 수 있다.
 * - 들어갈 수 없음(404): 창 "이 여행에 더 이상 접근할 수 없어요." [확인] -> 내 여행 목록
 * - 실시간 (COL-06-01): 열어 둔 동안 이 여행에 들어가서, 다른 참여자가 제목·인원·기간을 바꾸면 다시 조회한다.
 *   참여가 끝나면(나가기·내보내기·휴지통) 접근 불가 창, 끊겼다 다시 붙으면 다시 조회
 * - 일정 탭 (SCH-01-01): 왼쪽 시간표 40% + 오른쪽 지도 60%. 시간표 항목과 지도 핀(방문 항목 ID)을 서로 강조
 */
import { useCallback, useEffect, useRef, useState } from 'react';
import { NavLink, useLocation, useNavigate, useOutlet, useParams } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Loading } from '../../../shared/components/Loading';
import { Modal } from '../../../shared/components/Modal';
import { useToast } from '../../../shared/hooks/useToast';
import { formatPeriod, todayIn } from '../../../shared/utils/date';
import { AiRecommend } from '../../ai/components/AiRecommend';
import { SyncStatus } from '../../collab/components/SyncStatus';
import { useTripSync } from '../../collab/hooks/useTripSync';
import { MapView } from '../../place/components/MapView';
import { PlaceDetail } from '../../place/components/PlaceDetail';
import type { MapPin, MapSegment } from '../../place/components/MapView';
import { formatUtcOffset, getTripDetail, getTripShareStatus } from '../../trip/api/tripApi';
import type { TravelMode, TripDetailResponse } from '../../trip/api/tripApi';
import { TripEditModal } from '../../trip/components/TripEditModal';
import { ReceivedTransferCard } from '../../participant/components/OwnershipTransferCard';
import { toMapSegment } from '../../route/api/routeApi';
import { PersonalTransferForm } from '../../route/components/PersonalTransferForm';
import { TravelModeSelector } from '../../route/components/TravelModeSelector';
import type { RouteSegmentInfo } from '../../route/api/routeApi';
import { dayWarnings, endTimeOf, getCandidatePlaces, refreshSegment, visitPlaceName } from '../api/scheduleApi';
import type { PlaceNameLoad, ScheduleChange, TimetableResponse, VisitItem } from '../api/scheduleApi';
import { DayTabs } from '../components/DayTabs';
import { WeatherWidget } from '../../weather/components/WeatherWidget';
import { ExportPngButton } from '../../export/components/ExportPngButton';
import { Timetable } from '../components/Timetable';
import { VisitEditModal } from '../components/VisitEditModal';
import { useChangedMarks, useReloadOnPeriodChange, useSchedule, useScheduleSave } from '../hooks/useSchedule';
import { tripBadge } from '../../trip/utils/tripBadge';
import './TripDetailPage.css';

/** 하위 탭 화면이 받는 값: useOutletContext<TripDetailOutletContext>() */
export interface TripDetailOutletContext {
  trip: TripDetailResponse;
  /** 여행 정보(내 역할 포함)를 조용히 다시 받기. 예: 일정 저장이 '편집 권한이 바뀜'으로 실패했을 때 */
  refreshTrip: () => void;
  /** AI 추천을 적용할 때마다 +1. 후보 탭은 이걸 보고 배치 상태('일정 없음')를 다시 받는다 */
  aiAppliedCount: number;
}

// 안내 문구 (기능정의서 TRP-02-02·SCH-01-01 그대로)
const MSG_NO_ACCESS = '이 여행에 더 이상 접근할 수 없어요.';
const MSG_DELETED_BY_OWNER = '소유자가 삭제한 여행이에요.'; // 휴지통 여행의 편집·조회 참여자
const MSG_LOAD_FAILED = '일정을 불러오지 못했어요.';
const MSG_CLONED = '날짜가 바뀌었어요. 이동시간·영업시간·요금을 다시 확인해 주세요.'; // PUB-07-03

// 탭 (11/29 정한 주소). end: 일정 탭은 /trips/:tripId에서만 강조
const TABS = [
  { to: '', label: '일정', end: true },
  { to: 'candidates', label: '후보', end: false },
  { to: 'budget', label: '경비', end: false },
  { to: 'checklist', label: '체크리스트', end: false },
];

type DetailState =
  | { status: 'done'; key: string; trip: TripDetailResponse }
  | { status: 'noAccess'; key: string; message: string } // 창(팝업) 문구
  | { status: 'error'; key: string };

/*
 * 들어갈 수 없는 응답 나누기 (TRP-02-02, 11/30 A와 정함)
 * - TRIP_IN_TRASH: 내가 소유자인 휴지통 여행 -> 창 없이 바로 휴지통 화면
 * - TRIP_DELETED_BY_OWNER: 소유자가 휴지통으로 옮김 -> "소유자가 삭제한 여행이에요."
 * - RESOURCE_NOT_ACCESSIBLE: 참여 중이 아님 -> "이 여행에 더 이상 접근할 수 없어요."
 * 그 밖의 오류면 null
 */
// D 복제 창이 보낸 주소 state인지 (PUB-07-03)
function isClonedState(state: unknown): boolean {
  return typeof state === 'object' && state !== null && (state as { cloned?: unknown }).cloned === true;
}

type Blocked = { kind: 'trash' } | { kind: 'noAccess'; message: string };
function readBlocked(error: unknown): Blocked | null {
  if (!(error instanceof ApiError)) return null;
  if (error.code === 'TRIP_IN_TRASH') return { kind: 'trash' };
  if (error.code === 'TRIP_DELETED_BY_OWNER') return { kind: 'noAccess', message: MSG_DELETED_BY_OWNER };
  if (error.code === 'RESOURCE_NOT_ACCESSIBLE') return { kind: 'noAccess', message: MSG_NO_ACCESS };
  return null;
}

// 나라 코드 -> 한국어 나라 이름 (예: JP -> 일본). 브라우저 기본 기능, 모르면 코드 그대로
function countryName(code: string): string {
  try {
    return new Intl.DisplayNames(['ko'], { type: 'region' }).of(code) ?? code;
  } catch {
    return code;
  }
}

// 처음 고르는 날짜: 여행 도시 현지 오늘이 기간 안이면 오늘, 아니면 1일차 (SCH-01-01)
function defaultDayNo(trip: TripDetailResponse): number {
  const today = todayIn(trip.city.timezone);
  return trip.days.find((day) => day.dayDate === today)?.dayNo ?? 1;
}

export function TripDetailPage() {
  const { tripId: tripIdParam } = useParams();
  const tripId = Number(tripIdParam);
  const navigate = useNavigate();
  const location = useLocation();
  const toast = useToast();

  // PUB-07-03 복제 후 재확인 안내: D 복제 창이 location.state.cloned = true로 보낸다(복제한 사람에게만).
  // 저장하지 않는다. 읽자마자 주소의 state를 지워서 새로고침하거나 다시 들어오면 보이지 않게 한다
  const [clonedNotice, setClonedNotice] = useState(() => isClonedState(location.state));
  useEffect(() => {
    if (isClonedState(location.state)) {
      navigate({ pathname: location.pathname, search: location.search }, { replace: true, state: null });
    }
  }, [location, navigate]);

  const [state, setState] = useState<DetailState | null>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const key = `${tripId}|${reloadKey}`;
  // AI 추천 (AIT, C 화면). 적용하면 C가 B 일정 저장을 불러 저장하고, 저장된 최신 시간표를 넘겨준다.
  // 내 저장은 나한테 전파가 안 와서, 그 시간표로 일정 탭을 바로 바꾸고 후보 탭은 다시 받는다(12/02 C와 정함)
  const [aiOpen, setAiOpen] = useState(false);
  const [aiApplied, setAiApplied] = useState<{ timetable: TimetableResponse; count: number } | null>(null);
  const loading = state === null || state.key !== key;

  // 열 때마다(다른 여행으로 바뀔 때도) 서버가 권한을 다시 확인
  useEffect(() => {
    let ignore = false;
    getTripDetail(tripId)
      .then((trip) => {
        if (!ignore) setState({ status: 'done', key, trip });
      })
      .catch((error: unknown) => {
        if (ignore) return;
        // 401은 client.ts가 로그인 화면으로 보낸다
        if (error instanceof ApiError && error.status === 401) return;
        const blocked = readBlocked(error);
        if (blocked?.kind === 'trash') {
          navigate('/trips/trash', { replace: true }); // 뒤로가기로 이 주소에 다시 오지 않게
          return;
        }
        if (blocked) {
          setState({ status: 'noAccess', key, message: blocked.message });
          return;
        }
        const badAddress =
          !Number.isInteger(tripId) || // 주소가 /trips/abc처럼 잘못됨
          (error instanceof ApiError && error.code === 'INVALID_INPUT');
        setState(badAddress ? { status: 'noAccess', key, message: MSG_NO_ACCESS } : { status: 'error', key });
      });
    return () => {
      ignore = true;
    };
  }, [tripId, key, navigate]);

  // 조회 실패: 화면 아래 가운데 상태 창 + [다시 시도] (Figma B-03)
  const failed = !loading && state?.status === 'error';
  useEffect(() => {
    if (failed) {
      toast.show({
        message: MSG_LOAD_FAILED,
        type: 'error',
        action: { label: '다시 시도', onClick: () => setReloadKey((k) => k + 1) },
      });
    }
  }, [failed, toast]);

  // 실시간 (COL-06-01)
  const syncTripId = !loading && state?.status === 'done' ? state.trip.tripId : null;
  useTripSync(syncTripId, {
    onChanged: (message) => {
      // 위쪽 제목·기간·인원과 날짜 탭에 쓰는 값이 바뀌었으면 조용히 다시 조회 (빈 카드 없이)
      if (message.changeType === 'TRIP_INFO' || message.changeType === 'TRIP_PERIOD') refreshTrip();
    },
    onAccessEnded: () => recheckAccess(), // 왜 끝났는지(휴지통·나가기 등) 다시 조회해서 맞는 문구로
    onRejoined: () => refreshTrip(), // 끊긴 동안 바뀐 것까지 다시 받기
  });

  // 화면을 비우지 않고 여행 정보만 다시 받기 (실패하면 지금 화면 유지, 들어갈 수 없으면 접근 불가 창)
  const refreshTrip = () => {
    getTripDetail(tripId)
      .then((next) => setState({ status: 'done', key, trip: next }))
      .catch((error: unknown) => {
        const blocked = readBlocked(error);
        if (blocked?.kind === 'trash') navigate('/trips/trash', { replace: true });
        else if (blocked) setState({ status: 'noAccess', key, message: blocked.message });
      });
  };

  // 실시간으로 접근이 끝났다고 받음 -> 여행 정보를 다시 조회해 이유에 맞는 창을 띄운다
  // (휴지통이면 "소유자가 삭제한 여행이에요.", 그 밖이면 "이 여행에 더 이상 접근할 수 없어요.")
  const recheckAccess = () => {
    getTripDetail(tripId)
      .then((next) => setState({ status: 'done', key, trip: next })) // 그사이 다시 들어갈 수 있게 됐으면 그대로 보여 줌
      .catch((error: unknown) => {
        const blocked = readBlocked(error);
        if (blocked?.kind === 'trash') navigate('/trips/trash', { replace: true });
        else setState({ status: 'noAccess', key, message: blocked?.message ?? MSG_NO_ACCESS });
      });
  };

  // 고른 날짜 (어느 여행에서 고른 건지 같이 기억해서, 다른 여행으로 바뀌면 처음 날짜로)
  const [picked, setPicked] = useState<{ tripId: number; dayNo: number } | null>(null);
  const [settingsOpen, setSettingsOpen] = useState(false); // 여행 설정 창

  const trip = !loading && state?.status === 'done' ? state.trip : null;

  // PUB-01-01 공개 중이면 [공유하기] 끄기. 소유자일 때만 D에게 묻는다. 못 받아 오면 켜 둔다(공유 화면에서 다시 막힘)
  const shareTripId = trip?.myRole === 'OWNER' ? trip.tripId : null;
  const [publicTripId, setPublicTripId] = useState<number | null>(null); // 공개 중이라고 확인된 여행
  useEffect(() => {
    if (shareTripId === null) return;
    let ignore = false;
    getTripShareStatus(shareTripId)
      .then((status) => {
        if (!ignore) setPublicTripId(status === 'PUBLIC' ? shareTripId : null);
      })
      .catch(() => {
        if (!ignore) setPublicTripId(null);
      });
    return () => {
      ignore = true;
    };
  }, [shareTripId]);
  const sharedPublicly = shareTripId !== null && publicTripId === shareTripId;
  // 제목 옆 날짜 알약: 시작 전 "D-n", 여행 중 "여행 중", 지난 여행은 없음 (디자인2 B-03)
  const badge = trip ? tripBadge(trip.startDate, trip.endDate, todayIn(trip.city.timezone)) : null;
  const noAccessMessage = !loading && state?.status === 'noAccess' ? state.message : null;

  // 후보·경비·체크리스트 탭 화면 (일정 탭이면 null). 하위 화면에 여행 정보를 넘긴다
  const outletContext: TripDetailOutletContext | undefined = trip
    ? { trip, refreshTrip, aiAppliedCount: aiApplied?.count ?? 0 }
    : undefined;
  const outlet = useOutlet(outletContext);

  return (
    <section className="trip-detail">
      {/* 실시간 연결 끊김·다시 연결됨·불안정 안내 */}
      <SyncStatus />
      {loading && <Loading count={3} />}

      {trip && (
        <>
          {clonedNotice && (
            <div className="trip-detail__notice" role="status">
              <p className="trip-detail__notice-text">{MSG_CLONED}</p>
              <Button variant="secondary" onClick={() => setClonedNotice(false)}>
                닫기
              </Button>
            </div>
          )}
          <ReceivedTransferCard tripId={trip.tripId} />
          {/* 디자인2 B-03 여행 머리: 제목 줄(제목·날짜 알약·공개 상태 ...... AI·공유·설정) + 탭 줄(탭 ...... 기간·인원·도시) */}
          <header className="trip-detail__header">
            <div className="trip-detail__title-row">
              <h1 className="trip-detail__title">{trip.title}</h1>
              {badge && <span className={`trip-detail__pill trip-detail__pill--${badge.tone}`}>{badge.label}</span>}
              {/* 공개 상태 (소유자만 알 수 있음, PUB-02-03 '공개' / '비공개' 글자) */}
              {shareTripId === trip.tripId && (
                <span className="trip-detail__pill">{sharedPublicly ? '공개' : '비공개'}</span>
              )}
              <div className="trip-detail__icons">
                {/* AI 추천 (AIT-01-01, C 화면). 조회 참여자도 열 수 있음(조건 창이 읽기 전용, [추천받기] 없음) */}
                <button
                  type="button"
                  className="trip-detail__icon trip-detail__icon--ai"
                  title="AI 추천"
                  onClick={() => setAiOpen(true)}
                >
                  AI
                </button>
                {/* 공유하기는 소유자에게만 (Figma B-13). D 화면 /trips/:tripId/share는 틀 밖에 따로 연다.
                    공개 중이면 비활성 (TRP-02-02 '공유하기(PUB-01-01, 공개 중이면 비활성)') */}
                {trip.myRole === 'OWNER' && (
                  <button
                    type="button"
                    className="trip-detail__icon"
                    aria-label={sharedPublicly ? '공유하기 (공개 중)' : '공유하기'}
                    title={sharedPublicly ? '공유하기 (공개 중)' : '공유하기'}
                    disabled={sharedPublicly}
                    onClick={() => navigate(`/trips/${trip.tripId}/share`)}
                  >
                    <ShareIcon />
                  </button>
                )}
                {/* 여행 설정 창 (B-09 소유자·B-10 참여자). 조회 참여자도 열 수 있고 안에서 칸이 비활성 */}
                <button
                  type="button"
                  className="trip-detail__icon"
                  aria-label="여행 설정"
                  title="여행 설정"
                  onClick={() => setSettingsOpen(true)}
                >
                  <SettingsIcon />
                </button>
              </div>
            </div>

            <div className="trip-detail__tab-row">
              <nav className="trip-detail__tabs" aria-label="여행 화면">
                {TABS.map((tab) => (
                  <NavLink
                    key={tab.label}
                    to={tab.to === '' ? `/trips/${trip.tripId}` : `/trips/${trip.tripId}/${tab.to}`}
                    end={tab.end}
                    className={({ isActive }) => (isActive ? 'trip-detail__tab is-active' : 'trip-detail__tab')}
                  >
                    {tab.label}
                  </NavLink>
                ))}
              </nav>
              <p className="trip-detail__summary">
                {formatPeriod(trip.startDate, trip.endDate)} · {trip.peopleCount}명 · {trip.city.nameKo} ·{' '}
                {countryName(trip.city.countryCode)}
              </p>
            </div>
          </header>

          {outlet ? (
            <div className="trip-detail__tab-body">{outlet}</div>
          ) : (
            <ScheduleTab
              trip={trip}
              selectedDayNo={
                // 기간을 바꿔 고른 일차가 없어졌으면 처음 날짜로
                picked?.tripId === trip.tripId && trip.days.some((day) => day.dayNo === picked.dayNo)
                  ? picked.dayNo
                  : defaultDayNo(trip)
              }
              onSelectDay={(dayNo) => setPicked({ tripId: trip.tripId, dayNo })}
              onPermissionChanged={refreshTrip}
              onTripChanged={refreshTrip}
              aiAppliedTimetable={aiApplied?.timetable ?? null}
            />
          )}

          <TripEditModal
            open={settingsOpen}
            trip={trip}
            onClose={() => setSettingsOpen(false)}
            // 저장한 값으로 위쪽 제목·기간·인원과 날짜 탭을 바로 바꾼다
            onTripChange={(next) => setState({ status: 'done', key, trip: next })}
          />

          {aiOpen && (
            <AiRecommend
              trip={trip}
              onClose={() => setAiOpen(false)}
              onApplied={(timetable) => {
                setAiOpen(false); // 완료 안내 "일정에 적용 완료"는 AiRecommend가 띄운다
                setAiApplied((prev) => ({ timetable, count: (prev?.count ?? 0) + 1 }));
              }}
            />
          )}
        </>
      )}

      <Modal
        open={noAccessMessage !== null}
        size="sm"
        footer={<Button onClick={() => navigate('/trips')}>확인</Button>}
      >
        {noAccessMessage}
      </Modal>
    </section>
  );
}

interface ScheduleTabProps {
  trip: TripDetailResponse;
  selectedDayNo: number;
  onSelectDay: (dayNo: number) => void;
  onPermissionChanged: () => void;
  onTripChanged: () => void; // 여행 정보(이동수단 등) 다시 받기
  aiAppliedTimetable: TimetableResponse | null; // AI 추천 적용 뒤 저장된 최신 시간표 (적용할 때마다 새 값)
}

/*
 * 일정 탭: 왼쪽 시간표 40% + 오른쪽 지도 60% (SCH-01-01, PC 기준 폭 1024px 이상)
 * - 여행 전체 시간표를 한 번 받고, 날짜 탭을 바꿀 때는 다시 부르지 않는다
 *   해외(구글) 여행만 예외: 구간 이동시간을 저장할 수 없어 보고 있는 일차 구간만 서버가 그때 받아 준다(12/01 C와 정함).
 *   그래서 날짜 탭을 바꾸면 다시 받고, 저장 응답(구간 '미확인')으로 바꾼 뒤에도 한 번 더 받는다
 * - 구글 장소(해외)는 이름을 저장하지 않아 고른 날의 장소만 이름을 받는다(공동 후보와 같은 방식)
 * - 지도 핀 id = 방문 항목 ID (C 경로선이 핀에 이어지는 기준), 핀 번호 = 시간표 순서 번호
 * - 구간 이동 정보·경로선은 시간표 응답의 segments (C RouteService). 조회가 끝나면 ROUTE_SEGMENT로 다시 받는다
 */
function ScheduleTab({
  trip,
  selectedDayNo,
  onSelectDay,
  onPermissionChanged,
  onTripChanged,
  aiAppliedTimetable,
}: ScheduleTabProps) {
  const tripId = trip.tripId;
  const canEdit = trip.myRole === 'OWNER' || trip.myRole === 'EDITOR';
  const navigate = useNavigate();
  const toast = useToast();
  const overseas = trip.city.mapProvider === 'GOOGLE';
  const { state, reload, retry, replace } = useSchedule(tripId, overseas ? selectedDayNo : undefined);
  const onSaved = useCallback(
    (latest: TimetableResponse) => {
      replace(latest);
      if (overseas) reload(); // 저장 응답의 해외 구간은 '미확인'이라 보고 있는 일차 이동시간을 다시 받는다
    },
    [replace, reload, overseas],
  );
  const { save, saving } = useScheduleSave(tripId, { onSaved, onReload: reload, onPermissionChanged });
  useReloadOnPeriodChange(trip.startDate, trip.endDate, reload); // 기간을 바꾸면 비워진 일정을 바로 보여 준다
  // AI 추천 적용: 받은 시간표로 바로 바꾼다(깜빡임 없음, 지도도 이 시간표로 다시 그림). 처음 그릴 때 이미 있던 값은 건너뜀
  const handledAiApplied = useRef(aiAppliedTimetable);
  useEffect(() => {
    if (aiAppliedTimetable === null || handledAiApplied.current === aiAppliedTimetable) return;
    handledAiApplied.current = aiAppliedTimetable;
    onSaved(aiAppliedTimetable); // 일정 저장 성공과 같게 (해외면 보고 있는 일차 이동시간을 다시 받음)
  }, [aiAppliedTimetable, onSaved]);
  const changedMarks = useChangedMarks(tripId); // 바뀐 항목 점 (COL-06-01)
  const [editing, setEditing] = useState<VisitItem | null>(null); // [수정] 창 대상 (SCH-04-01)

  // RTE-01-01 내가 방금 바꾼 이동수단: 여행 정보를 다시 받을 때까지 이 값으로 보여 준다
  // (다시 받아서 여행 정보의 값이 바뀌면 그 값을 따른다. 다른 참여자가 또 바꿔도 여행 정보가 기준)
  const [modeChange, setModeChange] = useState<{ from: TravelMode; to: TravelMode } | null>(null);
  if (modeChange && trip.travelMode !== modeChange.from) setModeChange(null);
  const shownTravelMode = modeChange ? modeChange.to : trip.travelMode;
  const [highlightedId, setHighlightedId] = useState<number | null>(null);
  // PLC-02-01 장소 상세: 일정 카드 [상세정보]·지도 핀을 누르면 시간표 자리에 C의 PlaceDetail, [이전]으로 시간표 복귀(12/02)
  // 일정 카드 이름·시간을 누르면 상세는 안 열고 지도 핀만 강조 (12/08 C 요청)
  const [detailOpen, setDetailOpen] = useState<{ visitId: number; openedAt: string } | null>(null);
  const openDetail = (visitId: number) => {
    setHighlightedId(visitId); // 핀·카드 강조는 그대로 (PLC-03-02)
    setDetailOpen({ visitId, openedAt: new Date().toISOString() });
  };

  const timetable = state.status === 'done' ? state.timetable : null;
  const day = timetable?.days.find((d) => d.dayNo === selectedDayNo) ?? null;

  // ===== 구글 장소 이름: 고른 날의 장소 중 아직 안 받은 것만 =====
  const [placeNames, setPlaceNames] = useState<Map<number, PlaceNameLoad>>(new Map());
  const requested = useRef<Set<number>>(new Set());
  const loadPlaceNames = useCallback(
    (candidateIds: number[]) => {
      if (candidateIds.length === 0) return;
      candidateIds.forEach((id) => requested.current.add(id));
      setPlaceNames((prev) => {
        const next = new Map(prev);
        candidateIds.forEach((id) => next.set(id, { status: 'loading' }));
        return next;
      });
      getCandidatePlaces(tripId, candidateIds)
        .then((places) => {
          setPlaceNames((prev) => {
            const next = new Map(prev);
            candidateIds.forEach((id) => {
              const place = places.find((p) => p.candidateId === id);
              next.set(
                id,
                place?.placeName ? { status: 'loaded', placeName: place.placeName, category: place.category } : { status: 'failed' },
              );
            });
            return next;
          });
        })
        .catch(() => {
          setPlaceNames((prev) => {
            const next = new Map(prev);
            candidateIds.forEach((id) => next.set(id, { status: 'failed' }));
            return next;
          });
        });
    },
    [tripId],
  );
  useEffect(() => {
    if (!day) return;
    const missing = [
      ...new Set(
        day.visits
          .filter((v) => v.place.placeName === null && !requested.current.has(v.candidateId))
          .map((v) => v.candidateId),
      ),
    ];
    loadPlaceNames(missing);
  }, [day, loadPlaceNames]);

  // SCH-02-01 [삭제]: 그 방문 하나만 (메모 확인 창은 Timetable이 띄움)
  const deleteVisit = (visit: VisitItem) => save([{ type: 'DELETE', visitId: visit.visitId }]);
  // SCH-04-02 고정 해제 (압정 > "고정을 해제할까요?")
  const unpinVisit = (visit: VisitItem) => save([{ type: 'UPDATE', visitId: visit.visitId, pinType: 'NONE' }]);
  // SCH-04-01 [수정] 창 [저장]: 성공하면 창을 닫는다(실패하면 창을 그대로 두고 안내)
  const saveEdit = async (change: ScheduleChange) => {
    if (await save([change])) setEditing(null);
  };
  // SCH-03-01 드래그로 옮김: 옮긴 항목의 방문시간만 (Timetable이 규칙대로 계산)
  const moveVisit = (visit: VisitItem, startTime: string) =>
    save([{ type: 'UPDATE', visitId: visit.visitId, startTime }]);
  // SCH-05-01 메모 [완료]·[삭제] (내용을 다 지우고 [완료]해도 서버가 삭제로 처리)
  const saveMemo = (visit: VisitItem, content: string) =>
    save([{ type: 'MEMO_SAVE', visitId: visit.visitId, content }]);
  const deleteMemo = (visit: VisitItem) => save([{ type: 'MEMO_DELETE', visitId: visit.visitId }]);
  const placeNameOf = (visit: VisitItem) => visitPlaceName(visit, placeNames) ?? '';

  // SCH-04-01 경고가 있는 날짜 탭 (개수 없이 구별 표시)
  const warningDayNos = new Set(
    (timetable?.days ?? [])
      .filter((d) => {
        const list = d.visits.map((v) => ({
          visitId: v.visitId,
          startTime: v.startTime,
          stayMinutes: v.stayMinutes,
          placeName: placeNameOf(v),
        }));
        return dayWarnings(list, d.segments).size > 0;
      })
      .map((d) => d.dayNo),
  );

  // RTE-02-01 구간 [다시 조회] (소유자·편집 참여자). 바로 "경로 확인 중..."으로 바꾸고, 끝나면 ROUTE_SEGMENT로 다시 받는다
  const [refetchingVisitId, setRefetchingVisitId] = useState<number | null>(null);
  const refetchSegment = async (segment: RouteSegmentInfo) => {
    if (!timetable) return;
    setRefetchingVisitId(segment.fromVisitId);
    try {
      const next = await refreshSegment(tripId, segment.fromVisitId);
      replace({
        ...timetable,
        days: timetable.days.map((d) => ({
          ...d,
          segments: d.segments.map((s) => (s.fromVisitId === next.fromVisitId ? next : s)),
        })),
      });
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) return;
      if (error instanceof ApiError && error.message) toast.show({ message: error.message, type: 'error' }); // 권한 없음 등 서버 문구
      reload(); // 그사이 구간이 바뀌었을 수 있어서 최신 시간표로
    } finally {
      setRefetchingVisitId(null);
    }
  };

  // 지도 핀: 여행 전체 방문 (지도가 고른 일차만 보여 줌). 같은 장소 여러 번 방문은 핀 하나에 "2·5"
  const pins: MapPin[] = (timetable?.days ?? []).flatMap((d) =>
    d.visits.map((visit, index) => ({
      kind: 'VISIT' as const,
      id: visit.visitId,
      order: index + 1,
      day: d.dayNo,
      placeName: visitPlaceName(visit, placeNames) ?? '',
      lat: visit.place.lat,
      lng: visit.place.lng,
      startTime: visit.startTime,
      endTime: endTimeOf(visit.startTime, visit.stayMinutes),
      isRequired: visit.place.required,
      placeKey: `${visit.place.provider}:${visit.place.placeId}`,
    })),
  );

  // 지도 경로선: 확인 구간은 일차 색 실선, 미확인·확인 중은 회색 점선 (C toMapSegment)
  const segments: MapSegment[] = (timetable?.days ?? []).flatMap((d) => d.segments.map((s) => toMapSegment(s, d.dayNo)));
  // 상세를 연 방문 (고른 일차에 있을 때만. 날짜를 바꾸거나 그 방문이 지워지면 저절로 닫힘)
  const detailVisit = day?.visits.find((v) => v.visitId === detailOpen?.visitId) ?? null;
  // 상세를 여는 동안 지도에는 그 장소 핀 하나만 -> 지도가 그 장소로 옮겨 간다(검색 결과 상세와 같게, 12/01 C와 정함)
  const shownPins = detailVisit ? pins.filter((pin) => pin.id === detailVisit.visitId) : pins;
  const shownSegments = detailVisit ? [] : segments;

  return (
    <div className="trip-schedule">
      <div className="trip-schedule__timetable">
        <DayTabs
          days={trip.days}
          selectedDayNo={selectedDayNo}
          onSelect={onSelectDay}
          warningDayNos={warningDayNos}
        />
        {/* 날씨 알약 + 현지 시간 줄 + 오른쪽 [이미지로 저장] (디자인2 B-03 '현지 시간·날씨' 한 줄)
            - SUP-01-01 고른 날짜의 날씨 (날씨 부품)
            - SUP-04-01 [이미지로 저장] (D 부품, 소유자·편집 참여자만 보임) */}
        <div className="trip-schedule__day-bar">
          <WeatherWidget tripId={tripId} dayNo={selectedDayNo} />
          <p className="trip-schedule__local-time">
            현지 시간 기준 · {trip.city.nameKo}({formatUtcOffset(trip.city.utcOffset)})
          </p>
          <ExportPngButton
            tripId={tripId}
            dayNo={selectedDayNo}
            canEdit={canEdit}
            hasVisits={(day?.visits.length ?? 0) > 0}
          />
        </div>
        {/* RTE-01-01 기본 이동수단 (C 부품, 일정 화면 위쪽). 바꾸면 여행 정보·시간표를 다시 받는다(내게는 전파가 안 옴) */}
        <TravelModeSelector
          tripId={tripId}
          travelMode={shownTravelMode}
          canEdit={canEdit}
          onChanged={(travelMode) => {
            setModeChange({ from: trip.travelMode, to: travelMode }); // 여행 정보를 다시 받기 전에도 바로 표시
            onTripChanged();
            reload();
          }}
        />
        {/* RTE-04-02 나의 출발 안내 (C 부품, 1일차 위, 본인 것만 서버가 줌) */}
        {selectedDayNo === 1 && <PersonalTransferForm tripId={tripId} />}

        {/* 불러오는 중: 빈 카드 3개, 스피너 없음 (TRP-02-01 규칙과 동일) */}
        {state.status === 'loading' && <Loading count={3} />}
        {state.status === 'error' && (
          <EmptyState
            message={MSG_LOAD_FAILED}
            action={
              <Button variant="secondary" onClick={retry}>
                다시 시도
              </Button>
            }
          />
        )}
        {detailVisit && (
          <PlaceDetail
            key={detailVisit.visitId}
            tripId={tripId}
            place={{
              ...detailVisit.place,
              // 구글 장소는 이름을 저장하지 않아 화면이 받아 둔 이름을 넘긴다
              placeName: visitPlaceName(detailVisit, placeNames),
              fetchedAt: detailOpen?.openedAt ?? '',
            }}
            onBack={() => setDetailOpen(null)}
          />
        )}
        {/* 상세를 여는 동안 시간표는 숨기기만 한다(메모 입력 중이던 내용 유지) */}
        {day && (
          <div hidden={detailVisit !== null}>
            <Timetable
              day={day}
              placeNames={placeNames}
              canEdit={canEdit}
              highlightedId={highlightedId}
              changedVisitIds={changedMarks.visitIds}
              onSelect={(visitId) => setHighlightedId((current) => (current === visitId ? null : visitId))}
              onOpenDetail={openDetail}
              onDelete={deleteVisit}
              onEdit={setEditing}
              onUnpin={unpinVisit}
              onMove={moveVisit}
              onSaveMemo={saveMemo}
              onDeleteMemo={deleteMemo}
              saving={saving}
              // 후보 탭 검색창에 바로 커서 (11/30 C와 정함)
              onAddFromCandidates={() => navigate(`/trips/${tripId}/candidates`, { state: { focusSearch: true } })}
              onRefetchSegment={canEdit ? (segment) => void refetchSegment(segment) : undefined}
              refetchingVisitId={refetchingVisitId}
            />
          </div>
        )}
      </div>
      {/*
        C의 공통 지도 (PLC-03-01, 국내 카카오·해외 구글). 고른 일차의 핀만 보인다.
        시간표 항목을 누르면 그 핀 강조, 핀을 누르면 그 항목 강조·스크롤 (SCH-01-01)
      */}
      {editing && timetable && (
        <VisitEditModal
          visit={editing}
          currentDayNo={
            timetable.days.find((d) => d.visits.some((v) => v.visitId === editing.visitId))?.dayNo ?? selectedDayNo
          }
          tripDays={trip.days}
          timetableDays={timetable.days}
          placeNameOf={placeNameOf}
          saving={saving}
          onSave={(change) => void saveEdit(change)}
          onClose={() => setEditing(null)}
        />
      )}
      <div className="trip-schedule__map">
        <MapView
          provider={trip.city.mapProvider}
          mode="EDIT"
          center={{ lat: trip.city.centerLat, lng: trip.city.centerLng }}
          pins={shownPins}
          segments={shownSegments}
          selectedDay={selectedDayNo}
          highlightedId={highlightedId}
          focusHighlighted
          onPinClick={(id) => openDetail(typeof id === 'number' ? id : Number(id))}
        />
      </div>
    </div>
  );
}

// 공유 아이콘 (점 3개를 이은 모양, 24x24 선 아이콘)
function ShareIcon() {
  return (
    <svg
      width="20"
      height="20"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <circle cx="18" cy="5" r="3" />
      <circle cx="6" cy="12" r="3" />
      <circle cx="18" cy="19" r="3" />
      <line x1="8.6" y1="13.5" x2="15.4" y2="17.5" />
      <line x1="15.4" y1="6.5" x2="8.6" y2="10.5" />
    </svg>
  );
}

// 여행 설정 아이콘 (톱니바퀴, 24x24 선 아이콘 선 굵기 2, 디자인 0)
function SettingsIcon() {
  return (
    <svg
      width="20"
      height="20"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
    >
      <circle cx="12" cy="12" r="3" />
      <path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z" />
    </svg>
  );
}