/*
 * 장소 상세 (PLC-02-01). 검색창 바로 아래(목록 자리)에 보인다. B 후보·일정 카드, 지도 핀에서도 같은 패널을 연다.
 *
 * 기능정의서 v34 그대로
 * - 위쪽 [이전](목록으로, X 닫기 없음). 장소명 오른쪽에 하트·[후보에 추가](renderActions, 오른쪽 정렬)
 * - 항목: 카테고리, 주소, 전화, 영업시간, 휴무일, 지도 위치·웹사이트 링크(새 탭), 권장 체류시간. 없는 항목은 '정보 없음'
 * - 국내(카카오): 장소 ID로 상세를 조회하는 API가 없어 가진 정보 + [카카오맵에서 확인] 링크.
 *   영업시간은 "정보 없음 · 카카오맵에서 확인"(링크가 있다고 정보를 확보한 것으로 보지 않음)
 * - 해외(구글): 열 때마다 서버가 구글 상세를 조회(캐시 없음). 불러오는 동안 이름·주소는 먼저 보이고 나머지는 빈 줄
 * - 영업시간 "월~금 오전 10:00~오후 10:00 / 토 … / 일 휴무"(12시간제), 권장 체류시간 "권장 체류 90분"(숙소·교통은 표시 안 함)
 * - 출처 "정보 출처: Google"(조회 날짜는 표시하지 않음)
 * - 실패 "장소 정보를 불러오지 못했어요." [다시 시도] / 사라진 장소 "더 이상 확인되지 않는 장소예요." (이름·주소는 계속 표시)
 */
import { useEffect, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import {
  PLACE_CATEGORY_LABEL,
  closedDays,
  formatOpeningHours,
  getGooglePlaceDetail,
  getRecommendedStays,
  kakaoPlaceUrl,
} from '../api/placeApi';
import type { PlaceCategory, PlaceDetailInfo, PlaceResponse, RecommendedStay } from '../api/placeApi';
import './PlaceDetail.css';

/** 다른 장소를 보여 줄 때는 부르는 쪽이 key를 바꿔 새로 그린다(예: key={placeKey(place)}) */
export interface PlaceDetailProps {
  /** 검색 결과·후보에서 이미 가진 장소 (이름·주소를 먼저 보여 준다) */
  place: PlaceResponse;
  /** 검색창 자동완성 세션 토큰. 구글 상세 1번으로 세션을 끝낸다(검색에서 열었을 때만) */
  sessionToken?: string | null;
  /** [이전] (넘기지 않으면 버튼 없음) */
  onBack?: () => void;
  /** 장소명 오른쪽 버튼 (하트·[후보에 추가], PLC-01-03) */
  renderActions?: (place: PlaceResponse) => ReactNode;
}

const MSG_FAILED = '장소 정보를 불러오지 못했어요.';
const MSG_GONE = '더 이상 확인되지 않는 장소예요.';
const NO_INFO = '정보 없음';

type DetailState =
  | { status: 'loading' }
  | { status: 'done'; detail: PlaceDetailInfo }
  | { status: 'error'; message: string; retryable: boolean };

// 권장 체류시간은 기준 데이터라 화면에서 한 번만 받는다 (실패하면 다음에 다시)
let staysPromise: Promise<RecommendedStay[]> | null = null;
function loadStays(): Promise<RecommendedStay[]> {
  staysPromise ??= getRecommendedStays().catch((error: unknown) => {
    staysPromise = null;
    throw error;
  });
  return staysPromise;
}

export function PlaceDetail({ place, sessionToken = null, onBack, renderActions }: PlaceDetailProps) {
  const isGoogle = place.provider === 'GOOGLE';
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<DetailState>({ status: 'loading' });
  const [stays, setStays] = useState<RecommendedStay[] | null>(null);
  const [staysFailed, setStaysFailed] = useState(false);
  // 세션 토큰은 처음 열 때 받은 값만 쓴다(첫 조회에만 보냄)
  const sessionTokenRef = useRef(sessionToken);

  // 구글 상세 (카카오는 서버를 부르지 않는다)
  useEffect(() => {
    if (!isGoogle || !place.placeId) return undefined;
    const controller = new AbortController();
    // 세션 토큰은 첫 조회에만 보낸다(다시 시도는 새 요청)
    getGooglePlaceDetail(place.placeId, attempt === 0 ? sessionTokenRef.current : null, controller.signal)
      .then((detail) => {
        if (!controller.signal.aborted) setState({ status: 'done', detail });
      })
      .catch((error: unknown) => {
        if (controller.signal.aborted) return;
        const gone = error instanceof ApiError && error.status === 404;
        setState({ status: 'error', message: gone ? MSG_GONE : MSG_FAILED, retryable: !gone });
      });
    return () => controller.abort();
  }, [isGoogle, place.placeId, attempt]); // [다시 시도]를 누르면 attempt가 바뀌어 다시 부른다

  useEffect(() => {
    let active = true;
    loadStays()
      .then((list) => {
        if (active) setStays(list);
      })
      .catch(() => {
        if (active) setStaysFailed(true);
      });
    return () => {
      active = false;
    };
  }, []);

  const retry = () => {
    setState({ status: 'loading' });
    setAttempt((value) => value + 1);
  };

  const detail = isGoogle && state.status === 'done' ? state.detail : null;
  const loading = isGoogle && state.status === 'loading';
  const name = detail?.placeName ?? place.placeName ?? NO_INFO;
  const address = detail?.address ?? place.address;
  const category: PlaceCategory | null = detail?.category ?? place.category;
  const stayText = stayTextOf(category, stays, staysFailed);

  return (
    <section className="place-detail" aria-label={`${name} 상세`}>
      {onBack && (
        <button type="button" className="place-detail__back" onClick={onBack}>
          ‹ 이전
        </button>
      )}

      <header className="place-detail__head">
        <h3 className="place-detail__name">{name}</h3>
        {renderActions && <div className="place-detail__actions">{renderActions(place)}</div>}
      </header>

      <dl className="place-detail__list">
        <Row label="카테고리" value={category ? PLACE_CATEGORY_LABEL[category] : NO_INFO} />
        <Row label="주소" value={address || NO_INFO} />

        {state.status === 'error' && isGoogle ? (
          <div className="place-detail__error" role="alert">
            <span>{state.message}</span>
            {state.retryable && (
              <Button type="button" variant="secondary" onClick={retry}>
                다시 시도
              </Button>
            )}
          </div>
        ) : loading ? (
          // 불러오는 중: 나머지 항목 자리에 빈 줄
          <div className="place-detail__skeleton" aria-label="장소 정보를 불러오는 중">
            <span />
            <span />
            <span />
          </div>
        ) : isGoogle ? (
          <GoogleRows detail={detail} />
        ) : (
          <KakaoRows place={place} />
        )}

        {stayText && <Row label="권장 체류시간" value={stayText} />}
      </dl>

      <p className="place-detail__source">정보 출처: {isGoogle ? 'Google' : '카카오맵'}</p>
    </section>
  );
}

function Row({ label, value }: { label: string; value: ReactNode }) {
  return (
    <div className="place-detail__row">
      <dt>{label}</dt>
      <dd>{value}</dd>
    </div>
  );
}

function ExternalLink({ href, children }: { href: string; children: ReactNode }) {
  return (
    <a className="place-detail__link" href={href} target="_blank" rel="noopener noreferrer">
      {children}
    </a>
  );
}

// 국내: 가진 정보 + 카카오맵 상세 링크 (영업시간·전화는 키워드 검색 응답에 없거나 공통 형식에 없음)
function KakaoRows({ place }: { place: PlaceResponse }) {
  const url = place.placeId ? kakaoPlaceUrl(place.placeId) : null;
  const checkOnKakao = url ? (
    <>
      {NO_INFO} · <ExternalLink href={url}>카카오맵에서 확인</ExternalLink>
    </>
  ) : (
    NO_INFO
  );
  return (
    <>
      <Row label="전화" value={NO_INFO} />
      <Row label="영업시간" value={checkOnKakao} />
      <Row label="휴무일" value={checkOnKakao} />
      <Row label="웹사이트" value={NO_INFO} />
      <Row label="지도 위치" value={url ? <ExternalLink href={url}>카카오맵에서 확인</ExternalLink> : NO_INFO} />
    </>
  );
}

function GoogleRows({ detail }: { detail: PlaceDetailInfo | null }) {
  const hours = formatOpeningHours(detail?.openingHours ?? null);
  const closed = closedDays(detail?.openingHours ?? null);
  return (
    <>
      <Row label="전화" value={detail?.phone || NO_INFO} />
      <Row label="영업시간" value={hours ?? NO_INFO} />
      <Row label="휴무일" value={closed === null ? NO_INFO : closed.length === 0 ? '없음' : closed.join(', ')} />
      <Row
        label="웹사이트"
        value={detail?.website ? <ExternalLink href={detail.website}>웹사이트</ExternalLink> : NO_INFO}
      />
      <Row
        label="지도 위치"
        value={detail?.providerUrl ? <ExternalLink href={detail.providerUrl}>Google 지도에서 보기</ExternalLink> : NO_INFO}
      />
    </>
  );
}

// "권장 체류 90분". 숙소·교통(값 없음)은 줄을 보이지 않는다. 기준값을 못 받으면 '정보 없음'
function stayTextOf(category: PlaceCategory | null, stays: RecommendedStay[] | null, failed: boolean): string | null {
  if (failed) return NO_INFO;
  if (!stays) return null; // 받는 중
  const found = stays.find((stay) => stay.category === (category ?? 'ETC'));
  return found && found.stayMinutes !== null ? `권장 체류 ${found.stayMinutes}분` : null;
}
