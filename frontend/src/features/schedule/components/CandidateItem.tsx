/*
 * 공동 후보 카드 한 장 (PLC-05-02 목록, PLC-05-03 필수 방문, PLC-05-01 삭제 메뉴). Figma B-06
 * - 장소명 앞 별: 필수는 채운 별, 아니면 빈 별. 소유자·편집 참여자는 눌러서 바꾼다(조회 참여자는 표시만)
 * - 장소명, 카테고리, 주소. 일정에 없는 후보(scheduled = false)는 장소명 옆에 작은 회색 글씨 "일정 없음"(횟수 글자 없음)
 *   (기능정의서는 "흐리게"(11/13 결정)인데, 흐린 카드가 누를 수 없는 카드처럼 보여서 11/30 글자 표시로 바꿈. v35에 반영 예정)
 * - 오른쪽 [...] 메뉴: [일정에 추가](SCH-02-01) · [후보에서 삭제] (소유자·편집 참여자만)
 * - 구글 장소는 이름이 저장돼 있지 않아서, 카드가 화면에 보이면 onVisible로 알리고 받아 온 이름을 보여 준다.
 *   받아 오지 못하면 "장소 정보를 불러오지 못했어요." + [다시 시도] (11/30 결정)
 * - 카드 오른쪽 아래 "지은 추가": 추가한 사람 닉네임(서버가 A MemberService로 채움). 없으면(탈퇴) "탈퇴한 회원 추가"
 * - 바뀐 항목 점: 다른 참여자가 이 후보를 추가하거나 별을 바꿨고 내가 알림을 아직 안 읽었으면 오른쪽 위 테두리에 점(COL-06-01)
 */
import { useEffect, useRef, useState } from 'react';
import { Button } from '../../../shared/components/Button';
import { PLACE_CATEGORY_LABEL } from '../../place/api/placeApi';
import type { CandidateResponse } from '../api/scheduleApi';

// 안내 문구 (11/30 결정)
const MSG_PLACE_FAILED = '장소 정보를 불러오지 못했어요.';
const LABEL_UNSCHEDULED = '일정 없음';
const LABEL_WITHDRAWN = '탈퇴한 회원';

/** 구글 장소 정보 받기 상태: 받는 중 / 받음 / 실패. 카카오 장소는 늘 저장값이라 없음 */
export type PlaceLoad = { status: 'loading' } | { status: 'loaded'; place: CandidateResponse } | { status: 'failed' };

export interface CandidateItemProps {
  candidate: CandidateResponse;
  placeLoad: PlaceLoad | undefined; // 구글 장소만. 아직 요청 전이면 undefined
  canEdit: boolean; // 소유자·편집 참여자
  highlighted: boolean; // 지도에서 이 핀을 눌렀거나 카드를 고름
  changed: boolean; // 바뀐 항목 점 (COL-06-01)
  onSelect: () => void; // 카드를 누름 -> 지도 핀 강조
  onVisible: () => void; // 구글 장소 카드가 화면에 보임 -> 장소 정보 요청
  onRetry: () => void; // 받아 오지 못한 카드의 [다시 시도]
  onToggleRequired: () => void;
  onAddToSchedule: () => void; // [...] > [일정에 추가] -> 일차 선택 창 (SCH-02-01)
  onDelete: () => void;
}

export function CandidateItem({
  candidate,
  placeLoad,
  canEdit,
  highlighted,
  changed,
  onSelect,
  onVisible,
  onRetry,
  onToggleRequired,
  onAddToSchedule,
  onDelete,
}: CandidateItemProps) {
  const ref = useRef<HTMLLIElement>(null);
  const [menuOpen, setMenuOpen] = useState(false);

  // 구글 장소는 받아 온 값으로, 카카오는 저장값 그대로
  const shown = candidate.provider === 'GOOGLE' && placeLoad?.status === 'loaded' ? placeLoad.place : candidate;
  const needsPlace = candidate.provider === 'GOOGLE' && placeLoad === undefined;

  // 구글 장소 카드가 화면에 들어오면 한 번 알린다 (보이는 카드만 요청, 요금 때문에)
  const onVisibleRef = useRef(onVisible);
  useEffect(() => {
    onVisibleRef.current = onVisible;
  });
  useEffect(() => {
    const element = ref.current;
    if (!needsPlace || !element) return;
    const observer = new IntersectionObserver((entries) => {
      if (entries.some((entry) => entry.isIntersecting)) {
        observer.disconnect();
        onVisibleRef.current();
      }
    });
    observer.observe(element);
    return () => observer.disconnect();
  }, [needsPlace]);

  // 지도에서 이 핀을 누르면 카드가 보이게 스크롤
  useEffect(() => {
    if (highlighted) ref.current?.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
  }, [highlighted]);

  // 메뉴 바깥을 누르면 닫기
  useEffect(() => {
    if (!menuOpen) return;
    const close = (event: MouseEvent) => {
      if (!ref.current?.contains(event.target as Node)) setMenuOpen(false);
    };
    document.addEventListener('mousedown', close);
    return () => document.removeEventListener('mousedown', close);
  }, [menuOpen]);

  const classes = [
    'candidate-item',
    highlighted ? 'is-highlighted' : '',
  ]
    .filter(Boolean)
    .join(' ');

  return (
    <li ref={ref} className={classes}>
      {/* COL-06-01 바뀐 항목 점: 다른 참여자가 바꿨고 내가 아직 알림을 안 읽음. 카드 오른쪽 위 테두리에 걸치게 */}
      {changed && <span className="changed-dot" role="img" aria-label="다른 참여자가 바꾼 항목" />}
      <div className="candidate-item__main" onClick={onSelect}>
        <div className="candidate-item__title">
          <Star required={candidate.required} canEdit={canEdit} onToggle={onToggleRequired} />
          {shown.placeName ? (
            <span className="candidate-item__name">{shown.placeName}</span>
          ) : placeLoad?.status === 'failed' ? (
            <span className="candidate-item__failed">
              {MSG_PLACE_FAILED}
              <Button
                variant="text"
                onClick={(event) => {
                  event.stopPropagation();
                  onRetry();
                }}
              >
                다시 시도
              </Button>
            </span>
          ) : (
            <span className="candidate-item__name candidate-item__name--loading" aria-label="장소 정보를 불러오는 중" />
          )}
          {/* 분류: 이름 옆 회색 작은 알약 (디자인2 B-06) */}
          {shown.category && <span className="candidate-item__category">{PLACE_CATEGORY_LABEL[shown.category]}</span>}
          {/* PLC-05-02 배치 상태: 일정에 없는 후보만 글자로 (색·흐림으로 나누지 않음) */}
          {!candidate.scheduled && <span className="candidate-item__unscheduled">{LABEL_UNSCHEDULED}</span>}
        </div>
        {shown.address && <p className="candidate-item__sub">{shown.address}</p>}
      </div>

      {/* 오른쪽: "지은 추가" + [...] (디자인2 B-06) */}
      <p className="candidate-item__added">{candidate.addedByNickname ?? LABEL_WITHDRAWN} 추가</p>
      {canEdit && (
        <div className="candidate-item__menu">
          <button
            type="button"
            className="candidate-item__menu-button"
            aria-label="후보 메뉴"
            aria-expanded={menuOpen}
            onClick={() => setMenuOpen((open) => !open)}
          >
            <DotsIcon />
          </button>
          {menuOpen && (
            <ul className="candidate-item__menu-list" role="menu">
              {/* SCH-02-01 [일정에 추가] -> 일차 선택 창 */}
              <li role="none">
                <button
                  type="button"
                  role="menuitem"
                  onClick={() => {
                    setMenuOpen(false);
                    onAddToSchedule();
                  }}
                >
                  일정에 추가
                </button>
              </li>
              <li role="none">
                <button
                  type="button"
                  role="menuitem"
                  className="candidate-item__menu-danger"
                  onClick={() => {
                    setMenuOpen(false);
                    onDelete();
                  }}
                >
                  후보에서 삭제
                </button>
              </li>
            </ul>
          )}
        </div>
      )}
    </li>
  );
}

// 장소명 앞 별 (PLC-05-03): 채운 별 = 필수 방문. 편집 권한이 있으면 버튼, 없으면 표시만
function Star({ required, canEdit, onToggle }: { required: boolean; canEdit: boolean; onToggle: () => void }) {
  const icon = (
    <svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true">
      <path
        d="M8 1.5 9.9 5.6l4.5.5-3.4 3 1 4.4L8 11.3l-4 2.2 1-4.4-3.4-3 4.5-.5Z"
        fill={required ? 'currentColor' : 'none'}
        stroke="currentColor"
        strokeWidth="1.3"
        strokeLinejoin="round"
      />
    </svg>
  );
  if (!canEdit) {
    return (
      <span className="candidate-item__star" role="img" aria-label={required ? '필수 방문' : '필수 방문 아님'}>
        {icon}
      </span>
    );
  }
  return (
    <button
      type="button"
      className="candidate-item__star"
      aria-pressed={required}
      aria-label={required ? '필수 방문 해제' : '필수 방문으로 표시'}
      onClick={(event) => {
        event.stopPropagation(); // 카드 선택(지도 강조)과 따로
        onToggle();
      }}
    >
      {icon}
    </button>
  );
}

// [...] 아이콘 (점 3개)
function DotsIcon() {
  return (
    <svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true">
      <circle cx="3.5" cy="8" r="1.3" fill="currentColor" />
      <circle cx="8" cy="8" r="1.3" fill="currentColor" />
      <circle cx="12.5" cy="8" r="1.3" fill="currentColor" />
    </svg>
  );
}
