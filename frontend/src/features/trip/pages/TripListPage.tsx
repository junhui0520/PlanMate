/*
 * B-01 내 여행 목록 화면 (TRP-02-01). 주소: /trips
 * - 탭 [전체] [다가오는 여행] [지난 여행], 처음엔 [전체]
 * - 검색: Enter로 지금 탭 안에서 검색, X로 검색 해제
 * - 10개씩, 목록 끝까지 내리면 다음 10개 (무한 스크롤)
 * - 제목 아래 "진행 중인 여행 n개 · 최대 3개까지 만들 수 있어요", [+ 새 여행 만들기] -> 개수 확인 후 /trips/new (TRP-01-01), [휴지통] -> /trips/trash
 * - 디자인2 B-01: 카드 3열, 여행이 3개 미만이면 목록 끝에 점선 빈칸 [새 여행 만들기] (12/07 하영 결정)
 * 탭·검색어는 주소(?tab=UPCOMING&q=도쿄)에 남겨, 여행 화면에서 뒤로 와도 그대로 보이게 한다.
 */
import { useEffect, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { useNavigate, useSearchParams } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Input } from '../../../shared/components/Input';
import { Loading } from '../../../shared/components/Loading';
import { Modal } from '../../../shared/components/Modal';
import { useToast } from '../../../shared/hooks/useToast';
import { sliceChars } from '../../../shared/utils/validation';
import { checkTripCreatable, TRIP_SEARCH_MAX } from '../api/tripApi';
import type { TripTab } from '../api/tripApi';
import { TripCard } from '../components/TripCard';
import { useTripList } from '../hooks/useTripList';
import './TripListPage.css';

// 최대 여행 수 (TRP-01-01, 구독 기능 전까지 3). 409를 받으면 "3/3"으로 표시
const MAX_TRIP_COUNT = 3;

// 안내 문구 (기능정의서 TRP-02-01·TRP-01-01 그대로)
const MSG_LOAD_FAILED = '목록을 불러오지 못했어요.';
const MSG_EMPTY = '아직 여행이 없어요. 새 여행을 만들어 보세요.';
const MSG_LIMIT =
  '참여 중인 여행을 포함해 여행은 최대 3개까지 가질 수 있어요. 기존 여행을 삭제하거나 나가면 더 만들 수 있어요.';

const TABS: { value: TripTab; label: string }[] = [
  { value: 'ALL', label: '전체' },
  { value: 'UPCOMING', label: '다가오는 여행' },
  { value: 'PAST', label: '지난 여행' },
];

// 주소의 tab 값. 모르는 값이면 전체
function readTab(value: string | null): TripTab {
  return value === 'UPCOMING' || value === 'PAST' ? value : 'ALL';
}

export function TripListPage() {
  const navigate = useNavigate();
  const toast = useToast();
  const [searchParams, setSearchParams] = useSearchParams();
  const tab = readTab(searchParams.get('tab'));
  const q = sliceChars((searchParams.get('q') ?? '').trim(), TRIP_SEARCH_MAX); // 주소를 손으로 고쳐도 50자까지

  const list = useTripList(tab, q);
  const [moreFailed, setMoreFailed] = useState(false); // 다음 10개 실패: [다시 시도]를 누를 때까지 자동으로 안 부름
  const sentinelRef = useRef<HTMLDivElement>(null);

  // '내 여행' 옆 "n/3" (못 불러오면 표시하지 않음)
  const [tripCount, setTripCount] = useState<number | null>(null);
  const [checking, setChecking] = useState(false); // [새 여행 만들기] 개수 확인 중
  const [limitOpen, setLimitOpen] = useState(false);

  // 처음 들어올 때 개수 확인: 200이면 activeTripCount, 409(이미 3개)면 3
  useEffect(() => {
    let ignore = false;
    checkTripCreatable()
      .then((res) => {
        if (!ignore) setTripCount(res.activeTripCount);
      })
      .catch((error: unknown) => {
        if (!ignore && error instanceof ApiError && error.code === 'TRIP_LIMIT_EXCEEDED') {
          setTripCount(MAX_TRIP_COUNT);
        }
      });
    return () => {
      ignore = true;
    };
  }, []);

  // 첫 10개 실패: 화면 아래 가운데 상태 창 + [다시 시도] (Figma B-01 상태 창, 닫을 때까지 유지)
  const { failed, retry } = list;
  useEffect(() => {
    if (failed) {
      toast.show({ message: MSG_LOAD_FAILED, type: 'error', action: { label: '다시 시도', onClick: retry } });
    }
  }, [failed, retry, toast]);

  // 목록 아래 끝(보이지 않는 줄)이 화면에 들어오면 다음 10개
  const { loadMore } = list;
  useEffect(() => {
    const target = sentinelRef.current;
    if (!target || moreFailed) return;
    const observer = new IntersectionObserver((entries) => {
      if (!entries[0].isIntersecting) return;
      loadMore().catch(() => {
        setMoreFailed(true);
        toast.show({
          message: MSG_LOAD_FAILED,
          type: 'error',
          action: { label: '다시 시도', onClick: () => setMoreFailed(false) },
        });
      });
    });
    observer.observe(target);
    return () => observer.disconnect();
  }, [loadMore, moreFailed, toast]);

  // 탭·검색어 바꾸기 (기본값인 전체·빈 검색어는 주소에 남기지 않음)
  const applyParams = (nextTab: TripTab, nextQ: string) => {
    toast.close(); // 이전 조건의 실패 안내는 닫음
    setMoreFailed(false);
    const params: Record<string, string> = {};
    if (nextTab !== 'ALL') params.tab = nextTab;
    if (nextQ) params.q = nextQ;
    setSearchParams(params);
  };

  // [새 여행 만들기]: 개수 확인 -> 3개 미만이면 생성 화면, 3개면 안내 창만 (TRP-01-01 1~2)
  const startCreate = async () => {
    setChecking(true);
    try {
      await checkTripCreatable();
      navigate('/trips/new');
    } catch (error) {
      if (error instanceof ApiError && error.code === 'TRIP_LIMIT_EXCEEDED') {
        setTripCount(MAX_TRIP_COUNT);
        setLimitOpen(true);
      } else if (error instanceof ApiError && error.status !== 401 && error.message) {
        // 401은 client.ts가 로그인 화면으로 보낸다. 그 밖의 실패는 서버 문구를 그대로 안내
        toast.show({ message: error.message, type: 'error' });
      }
    } finally {
      setChecking(false);
    }
  };

  const createButton = (
    <Button onClick={startCreate} loading={checking} loadingText="확인 중...">
      + 새 여행 만들기
    </Button>
  );

  // 점선 빈칸: 개수를 알고 3개 미만일 때, 검색 중이 아니고 [지난 여행] 탭이 아닐 때 목록 끝에 (12/07 결정)
  const showCreateSlot = tripCount !== null && tripCount < MAX_TRIP_COUNT && !q && tab !== 'PAST' && !list.hasNext;

  return (
    <section className="trip-list">
      <div className="trip-list__header">
        <div className="trip-list__heading">
          <h1 className="trip-list__title">내 여행</h1>
          {/* 기능정의서의 "n/3" 대신 디자인2 문장 (12/07 하영 결정). 개수를 못 불러오면 표시하지 않음 */}
          {tripCount !== null && (
            <p className="trip-list__count">
              진행 중인 여행 {tripCount}개 · 최대 {MAX_TRIP_COUNT}개까지 만들 수 있어요
            </p>
          )}
        </div>
        {/* [휴지통]은 [새 여행 만들기] 오른쪽, 글자 폭에 맞춤 (디자인2) */}
        <div className="trip-list__actions">
          {createButton}
          <Button variant="secondary" className="trip-list__trash" onClick={() => navigate('/trips/trash')}>
            휴지통
          </Button>
        </div>
      </div>

      <div className="trip-list__toolbar">
        <div className="trip-list__tabs" role="tablist" aria-label="여행 구분">
          {TABS.map((t) => (
            <button
              key={t.value}
              type="button"
              role="tab"
              aria-selected={tab === t.value}
              className={tab === t.value ? 'trip-list__tab is-active' : 'trip-list__tab'}
              onClick={() => applyParams(t.value, q)}
            >
              {t.label}
            </button>
          ))}
        </div>
        {/* 주소의 검색어가 바뀌면(뒤로가기 등) 입력칸도 그 값으로 다시 채움 */}
        <SearchBox key={q} applied={q} onSearch={(next) => applyParams(tab, next)} />
      </div>

      {/* 검색 중이면 지금 탭 안의 결과 개수 */}
      {q && !list.loading && !list.failed && <p className="trip-list__result">검색 결과 {list.total}개</p>}

      {/* 불러오는 중: 목록 자리에 빈 카드 3개(스켈레톤), 스피너 없음 */}
      {list.loading && <Loading count={3} />}

      {!list.loading && !list.failed && list.items.length === 0 && (
        q ? (
          <EmptyState message={`'${q}'와 일치하는 여행이 없어요.`} />
        ) : (
          <EmptyState message={MSG_EMPTY} action={createButton} />
        )
      )}

      {list.items.length > 0 && (
        <>
          <ul className="trip-list__items">
            {list.items.map((trip) => (
              <li key={trip.tripId}>
                <TripCard trip={trip} />
              </li>
            ))}
            {showCreateSlot && tripCount !== null && (
              <li>
                <button type="button" className="trip-list__slot" onClick={startCreate} disabled={checking}>
                  <span className="trip-list__slot-plus" aria-hidden="true">
                    +
                  </span>
                  <span className="trip-list__slot-title">새 여행 만들기</span>
                  <span className="trip-list__slot-sub">{MAX_TRIP_COUNT - tripCount}개 더 만들 수 있어요</span>
                </button>
              </li>
            )}
          </ul>
          {/* 다음 10개 불러오는 중: 목록 아래 빈 카드 3개 */}
          {list.loadingMore && <Loading count={3} />}
          {list.hasNext && <div ref={sentinelRef} className="trip-list__sentinel" />}
        </>
      )}

      <Modal
        open={limitOpen}
        size="sm"
        footer={
          <>
            <Button variant="secondary" disabled>
              구독 알아보기(준비 중)
            </Button>
            <Button onClick={() => setLimitOpen(false)}>확인</Button>
          </>
        }
      >
        {MSG_LIMIT}
      </Modal>
    </section>
  );
}

interface SearchBoxProps {
  applied: string; // 지금 목록에 적용된 검색어
  onSearch: (q: string) => void; // 빈 값이면 검색 해제
}

// 검색 칸: Enter로 검색(공백만이면 검색하지 않음), X로 지우고 검색 해제
function SearchBox({ applied, onSearch }: SearchBoxProps) {
  const [value, setValue] = useState(applied);

  const submit = (event: FormEvent) => {
    event.preventDefault();
    onSearch(value.trim());
  };

  const clear = () => {
    setValue('');
    onSearch('');
  };

  return (
    <form className="trip-list__search" role="search" onSubmit={submit}>
      <Input
        value={value}
        onValueChange={setValue}
        maxChars={TRIP_SEARCH_MAX}
        placeholder="여행 제목·도시로 찾기"
        aria-label="여행 검색"
        className="trip-list__search-input"
      />
      {/* 비어 있으면 돋보기(누르면 검색), 글자가 있으면 X(지우고 검색 해제) (디자인 1-4) */}
      {value === '' ? (
        <button type="submit" className="trip-list__search-clear" aria-label="검색">
          <SearchIcon />
        </button>
      ) : (
        <button type="button" className="trip-list__search-clear" aria-label="검색어 지우기" onClick={clear}>
          ×
        </button>
      )}
    </form>
  );
}

function SearchIcon() {
  return (
    <svg
      width="18"
      height="18"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      aria-hidden="true"
    >
      <circle cx="11" cy="11" r="7" />
      <line x1="16.5" y1="16.5" x2="21" y2="21" />
    </svg>
  );
}