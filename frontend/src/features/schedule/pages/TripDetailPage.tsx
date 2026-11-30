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
 */
import { useEffect, useState } from 'react';
import { NavLink, useNavigate, useOutlet, useParams } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Loading } from '../../../shared/components/Loading';
import { Modal } from '../../../shared/components/Modal';
import { useToast } from '../../../shared/hooks/useToast';
import { formatPeriod, todayIn } from '../../../shared/utils/date';
import { SyncStatus } from '../../collab/components/SyncStatus';
import { useTripSync } from '../../collab/hooks/useTripSync';
import { MapView } from '../../place/components/MapView';
import { formatUtcOffset, getTripDetail, getTripShareStatus, USE_MOCK } from '../../trip/api/tripApi';
import type { TripDetailResponse } from '../../trip/api/tripApi';
import { TripEditModal } from '../../trip/components/TripEditModal';
import { MOCK_SYNC_PREVIEW } from '../../trip/mockData';
import { DayTabs } from '../components/DayTabs';
import './TripDetailPage.css';

/** 하위 탭 화면이 받는 값: useOutletContext<TripDetailOutletContext>() */
export interface TripDetailOutletContext {
  trip: TripDetailResponse;
}

// 안내 문구 (기능정의서 TRP-02-02·SCH-01-01 그대로)
const MSG_NO_ACCESS = '이 여행에 더 이상 접근할 수 없어요.';
const MSG_DELETED_BY_OWNER = '소유자가 삭제한 여행이에요.'; // 휴지통 여행의 편집·조회 참여자
const MSG_LOAD_FAILED = '일정을 불러오지 못했어요.';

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
  const toast = useToast();

  const [state, setState] = useState<DetailState | null>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const key = `${tripId}|${reloadKey}`;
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

  // 실시간 (COL-06-01). 가짜 데이터일 때는 서버에 그 여행이 없어서 연결하지 않는다 (MOCK_SYNC_PREVIEW로 미리 보기)
  const syncTripId = !loading && state?.status === 'done' ? state.trip.tripId : null;
  useTripSync(
    syncTripId,
    {
      onChanged: (message) => {
        // 위쪽 제목·기간·인원과 날짜 탭에 쓰는 값이 바뀌었으면 조용히 다시 조회 (빈 카드 없이)
        if (message.changeType === 'TRIP_INFO' || message.changeType === 'TRIP_PERIOD') refreshTrip();
      },
      onAccessEnded: () => recheckAccess(), // 왜 끝났는지(휴지통·나가기 등) 다시 조회해서 맞는 문구로
      onRejoined: () => refreshTrip(), // 끊긴 동안 바뀐 것까지 다시 받기
    },
    !USE_MOCK || MOCK_SYNC_PREVIEW,
  );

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
  const noAccessMessage = !loading && state?.status === 'noAccess' ? state.message : null;

  // 후보·경비·체크리스트 탭 화면 (일정 탭이면 null). 하위 화면에 여행 정보를 넘긴다
  const outletContext: TripDetailOutletContext | undefined = trip ? { trip } : undefined;
  const outlet = useOutlet(outletContext);

  return (
    <section className="trip-detail">
      {/* 실시간 연결 끊김·다시 연결됨·불안정 안내 */}
      <SyncStatus />
      {loading && <Loading count={3} />}

      {trip && (
        <>
          <header className="trip-detail__header">
            <div className="trip-detail__heading">
              <h1 className="trip-detail__title">{trip.title}</h1>
              <p className="trip-detail__summary">
                {formatPeriod(trip.startDate, trip.endDate)} · {trip.peopleCount}명 · {trip.city.nameKo} ·{' '}
                {countryName(trip.city.countryCode)}
              </p>
            </div>
            <div className="trip-detail__icons">
              {/* TODO(C): AI 추천 (AIT-01-01). 누르면 C의 추천 화면 */}
              <button type="button" className="trip-detail__icon trip-detail__icon--text" disabled>
                AI
              </button>
              {/* 공유하기는 소유자에게만 (Figma B-13). D 화면 /trips/:tripId/share는 틀 밖에 따로 연다.
                  공개 중이면 비활성 (TRP-02-02 '공유하기(PUB-01-01, 공개 중이면 비활성)') */}
              {trip.myRole === 'OWNER' && (
                <button
                  type="button"
                  className="trip-detail__icon"
                  aria-label={sharedPublicly ? '공유하기 (공개 중)' : '공유하기'}
                  disabled={sharedPublicly}
                  onClick={() => navigate(`/trips/${trip.tripId}/share`)}
                >
                  <ShareIcon />
                </button>
              )}
              {/* 여행 설정 창 (B-09 소유자·B-10 참여자). 조회 참여자도 열 수 있고 안에서 칸이 비활성 */}
              <button type="button" className="trip-detail__icon" aria-label="여행 설정" onClick={() => setSettingsOpen(true)}>
                <SettingsIcon />
              </button>
            </div>
          </header>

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
            />
          )}

          <TripEditModal
            open={settingsOpen}
            trip={trip}
            onClose={() => setSettingsOpen(false)}
            // 저장한 값으로 위쪽 제목·기간·인원과 날짜 탭을 바로 바꾼다
            onTripChange={(next) => setState({ status: 'done', key, trip: next })}
          />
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
}

// 일정 탭: 왼쪽 시간표 40% + 오른쪽 지도 60% (SCH-01-01, PC 기준 폭 1024px 이상)
function ScheduleTab({ trip, selectedDayNo, onSelectDay }: ScheduleTabProps) {
  return (
    <div className="trip-schedule">
      <div className="trip-schedule__timetable">
        <DayTabs days={trip.days} selectedDayNo={selectedDayNo} onSelect={onSelectDay} />
        <p className="trip-schedule__local-time">
          현지 시간 기준 · {trip.city.nameKo}({formatUtcOffset(trip.city.utcOffset)})
        </p>
        {/* TODO(B): 날씨(SUP-01-01)·이동수단(RTE-01-01)·나의 출발 안내(RTE-04-02)·시간표(SCH-01-01, 공동 후보 결정 후) */}
        <EmptyState message={`${selectedDayNo}일차 시간표 · SCH-01-01 · B 파트 구현 예정`} />
      </div>
      {/*
        C의 공통 지도 (PLC-03-01, 국내 카카오·해외 구글). 여행 도시로 지도 종류를 정한다.
        핀이 0개면 도시 중심을 보여 준다. 고른 일차를 넘겨 그날 핀만 보이게 한다.
        TODO(B, SCH-01-01): 시간표를 만들면 그날 방문 항목을 pins로, 이동 구간을 segments로 넘기고 핀·항목 클릭을 서로 연결
      */}
      <div className="trip-schedule__map">
        <MapView
          provider={trip.city.mapProvider}
          mode="EDIT"
          center={{ lat: trip.city.centerLat, lng: trip.city.centerLng }}
          pins={[]}
          selectedDay={selectedDayNo}
        />
      </div>
    </div>
  );
}

// 공유하기 아이콘 (점 3개를 선으로 이은 모양, Figma B-03)
function ShareIcon() {
  return (
    <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
      <circle cx="12" cy="3.5" r="2" stroke="currentColor" strokeWidth="1.5" />
      <circle cx="4" cy="8" r="2" stroke="currentColor" strokeWidth="1.5" />
      <circle cx="12" cy="12.5" r="2" stroke="currentColor" strokeWidth="1.5" />
      <path d="M5.8 7 10.2 4.5M5.8 9l4.4 2.5" stroke="currentColor" strokeWidth="1.5" />
    </svg>
  );
}

// 여행 설정 아이콘 (톱니바퀴)
function SettingsIcon() {
  return (
    <svg width="16" height="16" viewBox="0 0 16 16" fill="none" aria-hidden="true">
      <circle cx="8" cy="8" r="2.2" stroke="currentColor" strokeWidth="1.5" />
      <path
        d="M8 1.5v2M8 12.5v2M1.5 8h2M12.5 8h2M3.4 3.4l1.4 1.4M11.2 11.2l1.4 1.4M3.4 12.6l1.4-1.4M11.2 4.8l1.4-1.4"
        stroke="currentColor"
        strokeWidth="1.5"
        strokeLinecap="round"
      />
    </svg>
  );
}