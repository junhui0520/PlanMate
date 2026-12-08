/*
 * 장소 상세 패널 (PLC-02-01). 검색창 바로 아래 목록 자리에 보여 주고, [이전]으로 목록에 돌아간다(11/13 결정).
 * PlaceSearch가 검색 결과 카드를 누르면 이 패널을 연다. B의 후보·일정 카드, 지도 핀에서도 같은 패널을 쓸 수 있다.
 *
 * 기능정의서 v34 그대로
 * - 표시: 장소명·카테고리, 주소, 전화번호, 영업시간, 휴무일, 웹사이트, 권장 체류시간, 제공자 상세 링크, 출처
 *   지도 위치는 글자로 보여 주지 않는다. 상세를 여는 동안 지도에 이 장소 핀 하나만 넘겨 지도가 그 장소로 옮겨 간다(PlaceSearch)
 * - 없는 항목은 "정보 없음"(값을 만들어 넣지 않음). 국내(카카오)는 영업시간·휴무일이 응답에 없어 "정보 없음"
 * - 제공자 상세 링크: 정보 맨 아래 [자세히 보기] 버튼 하나 (12/03 B 요청, "카카오맵에서 확인"을 이 버튼으로 통일).
 *   국내는 카카오맵 장소 페이지, 해외는 구글 지도 장소 페이지. 링크가 없으면 버튼을 그리지 않는다
 * - 휴무일: 매주 쉬는 요일 "일" / "월, 화". 쉬는 요일이 없으면 "없음"(정의서에 없는 문구, 확정 필요)
 * - 링크(웹사이트, [자세히 보기])는 새 탭
 * - 하트·[후보에 추가]는 장소명 오른쪽(오른쪽 정렬, PLC-01-03): 부르는 화면이 actions로 넣는다
 * - 불러오는 중: 이름·주소를 먼저 보여 주고 나머지는 빈 줄(스켈레톤)
 * - 실패: "장소 정보를 불러오지 못했어요." [다시 시도] (이름·주소는 계속 표시) / 사라진 장소: "더 이상 확인되지 않는 장소예요."
 * - 권장 체류시간 "권장 체류 90분"(숙소·교통은 표시 안 함), 출처 "정보 출처: Google"(조회 날짜는 표시하지 않음)
 * - 열 때마다 서버를 부른다(저장·캐시 없음)
 *
 * 모양은 와이어프레임(C 장소 상세)을 따른다: 카드 바깥 위 [← 이전], 테두리 있는 카드 안에 장소명(오른쪽 버튼),
 * 그 아래 "카테고리 · 주소" 한 줄, 항목 표. 대표 사진은 넣지 않는다(정의서: 사진 요청 안 함, 11/05 결정).
 * 와이어프레임에 없는 전화번호·휴무일은 정의서대로 두고, 항목 순서는 영업시간 · 휴무일 · 전화번호 · 권장 체류 · 웹사이트(확정 필요)
 * 웹사이트 칸에는 받은 주소를 그대로 글자로 보여 준다. [자세히 보기] 버튼 모양·자리(항목 아래, 출처 위)는 확정 필요
 * 디자인2 C-03 모양(12/08 하영 결정: 대표 사진만 빼고 디자인대로, 정의서는 v38에서 고침):
 * - 흰 조각(모서리 28·그림자), 장소명 26 Bold + 오른쪽 끝 하트(favorite), 그 아래 "카테고리 · 주소",
 *   그 아래 줄 오른쪽에 버튼([후보에 추가]/[후보에 있음]·[일정에 추가], actions)
 * - 항목은 영업시간 · 휴무일 · 전화번호 · 권장 체류 · 링크(휴무일·전화번호는 디자인에 없지만 하영 결정으로 그대로 둠).
 *   위 구분선 + 이름(13 회색)/값(14) 두 줄
 * - 링크: [웹사이트](받은 주소) [자세히 보기](제공자 장소 페이지), 둘 다 새 탭. 둘 다 없으면 "정보 없음"
 */
import { useEffect, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Loading } from '../../../shared/components/Loading';
import { PLACE_CATEGORY_LABEL, PLACE_SOURCE_LABEL, getPlaceDetail, placeKey } from '../api/placeApi';
import type { PlaceDetailResponse, PlaceResponse } from '../api/placeApi';
import './PlaceDetail.css';

export interface PlaceDetailProps {
  tripId: number;
  /** 누른 장소 (검색 결과·후보·일정·지도 핀). 상세의 지도 이동·즐겨찾기·후보 추가도 이 provider + placeId를 쓴다 */
  place: PlaceResponse;
  /** 검색 화면에서 열 때 그 검색 세션의 토큰(구글 자동완성 세션 마무리). 그 밖에는 넘기지 않음 */
  sessionToken?: string | null;
  /** 장소명 오른쪽 끝 하트 (PLC-01-03). 사라진 장소면 보여 주지 않는다 */
  favorite?: ReactNode;
  /** "카테고리 · 주소" 아래 줄 오른쪽 버튼 ([후보에 추가]·[일정에 추가], PLC-01-03). 사라진 장소면 보여 주지 않는다 */
  actions?: ReactNode;
  /** [이전]: 목록으로 돌아가기 */
  onBack: () => void;
}

// 기능정의서 '예외·오류 안내 문구' 그대로
const MSG_FAILED = '장소 정보를 불러오지 못했어요.';
const MSG_GONE = '더 이상 확인되지 않는 장소예요.';
const NO_CLOSED_DAY = '없음'; // 쉬는 요일이 없을 때 (정의서에 없는 문구, 확정 필요)
const NO_INFO = '정보 없음';
const MORE_LABEL = '자세히 보기'; // 제공자 상세 링크 (12/03 B 요청, 정의서 반영 전)
const WEBSITE_LABEL = '웹사이트'; // 웹사이트 링크 (디자인2 C-03 [웹사이트])

// 받아 온 결과. forKey(장소 키 + 다시 시도 횟수)가 지금 요청과 다르면 아직 불러오는 중으로 본다
// (부르는 화면이 다른 장소로 바꿔 끼워도 앞 장소의 값이 보이지 않게)
type Loaded = { forKey: string } & (
  | { status: 'done'; detail: PlaceDetailResponse }
  | { status: 'error'; message: string; retryable: boolean }
);

// 여행에 들어갈 수 없게 됨(404)은 B가 정한 서버 문구 그대로, 다시 해도 같으니 [다시 시도] 없음
function failureOf(error: unknown): { message: string; retryable: boolean } {
  if (error instanceof ApiError && error.status === 404 && error.message) {
    return { message: error.message, retryable: false };
  }
  return { message: MSG_FAILED, retryable: true };
}

function ExternalLink({ href, children }: { href: string; children: ReactNode }) {
  return (
    <a className="place-detail__link" href={href} target="_blank" rel="noopener noreferrer">
      {children}
    </a>
  );
}

export function PlaceDetail({ tripId, place, sessionToken = null, favorite, actions, onBack }: PlaceDetailProps) {
  const backRef = useRef<HTMLButtonElement>(null);
  const [loaded, setLoaded] = useState<Loaded | null>(null);
  const [reloadKey, setReloadKey] = useState(0);
  // 세션 토큰은 처음 한 번만 보낸다(세션은 상세 1번으로 끝남. [다시 시도]는 토큰 없이)
  const tokenRef = useRef(sessionToken);
  const placeRef = useRef(place);
  const requestKey = `${placeKey(place)}#${reloadKey}`;
  const state = loaded && loaded.forKey === requestKey ? loaded : ({ status: 'loading' } as const);

  useEffect(() => {
    placeRef.current = place;
  }, [place]);

  // 열리면 [이전]에 커서를 둔다(키보드로 목록에서 넘어온 사람이 바로 이어서 쓸 수 있게)
  useEffect(() => {
    backRef.current?.focus();
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    const token = tokenRef.current;
    tokenRef.current = null;
    getPlaceDetail(tripId, placeRef.current, token, controller.signal)
      .then((detail) => {
        if (!controller.signal.aborted) setLoaded({ forKey: requestKey, status: 'done', detail });
      })
      .catch((error: unknown) => {
        if (controller.signal.aborted) return;
        if (error instanceof ApiError && error.status === 401) return; // 로그인 화면으로 (공통 처리)
        setLoaded({ forKey: requestKey, status: 'error', ...failureOf(error) });
      });
    return () => controller.abort();
  }, [tripId, requestKey]);

  // [다시 시도]: 요청 키가 바뀌어 다시 '불러오는 중'이 된다
  const retry = () => setReloadKey((k) => k + 1);

  const detail = state.status === 'done' ? state.detail : null;
  const gone = detail?.status === 'GONE';
  const shown = detail?.place ?? place; // 카카오에서 다시 찾지 못하면 누른 장소 값 그대로
  const name = shown.placeName ?? place.placeName;
  const category = shown.category ?? place.category;
  const address = shown.address ?? place.address;
  // 장소명 아래 한 줄: "관광명소 · 주소" (카테고리를 모르면 주소만, 주소가 없으면 "정보 없음")
  const summary = [category ? PLACE_CATEGORY_LABEL[category] : null, address ?? NO_INFO]
    .filter((part) => part !== null)
    .join(' · ');

  return (
    <section className="place-detail" aria-label="장소 상세" aria-busy={state.status === 'loading'}>
      <div className="place-detail__top">
        <Button ref={backRef} type="button" variant="text" className="place-detail__back" onClick={onBack}>
          ← 이전
        </Button>
      </div>

      <div className="place-detail__card">
        <div className="place-detail__head">
          <h3 className="place-detail__name">{name ?? NO_INFO}</h3>
          {favorite && !gone && <div className="place-detail__favorite">{favorite}</div>}
        </div>
        <p className="place-detail__summary">{summary}</p>
        {actions && !gone && <div className="place-detail__actions">{actions}</div>}

        {detail && !gone && (
          <dl className="place-detail__rows">
            <div className="place-detail__row">
              <dt>영업시간</dt>
              <dd>{detail.openingHours ?? NO_INFO}</dd>
            </div>
            <div className="place-detail__row">
              <dt>휴무일</dt>
              <dd>
                {detail.closedDays === null
                  ? NO_INFO
                  : detail.closedDays.length === 0
                    ? NO_CLOSED_DAY
                    : detail.closedDays.join(', ')}
              </dd>
            </div>
            <div className="place-detail__row">
              <dt>전화번호</dt>
              <dd>{detail.phone ?? NO_INFO}</dd>
            </div>
            {detail.recommendedStayMinutes !== null && (
              <div className="place-detail__row">
                <dt>권장 체류</dt>
                <dd>권장 체류 {detail.recommendedStayMinutes}분</dd>
              </div>
            )}
            {/* 링크: [웹사이트] [자세히 보기](국내 카카오맵, 해외 구글 지도 장소 페이지), 둘 다 새 탭 */}
            <div className="place-detail__row">
              <dt>링크</dt>
              <dd className="place-detail__links">
                {detail.websiteUrl && <ExternalLink href={detail.websiteUrl}>{WEBSITE_LABEL}</ExternalLink>}
                {detail.providerUrl && <ExternalLink href={detail.providerUrl}>{MORE_LABEL}</ExternalLink>}
                {!detail.websiteUrl && !detail.providerUrl && NO_INFO}
              </dd>
            </div>
          </dl>
        )}

        {state.status === 'loading' && <Loading variant="line" count={3} />}

        {state.status === 'error' && (
          <EmptyState
            message={state.message}
            action={
              state.retryable ? (
                <Button type="button" variant="secondary" onClick={retry}>
                  다시 시도
                </Button>
              ) : undefined
            }
          />
        )}

        {gone && <EmptyState message={MSG_GONE} />}

        {detail && !gone && <p className="place-detail__source">정보 출처: {PLACE_SOURCE_LABEL[detail.source]}</p>}
      </div>
    </section>
  );
}
