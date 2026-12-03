/*
 * 구간 이동 정보 (RTE-02-02). B 시간표 카드 사이 연결 영역(SCH-01-01)·D 공개 미리보기·공개 상세(요금 제외)에 넣는다.
 *
 * 기능정의서 v34 그대로
 * - 기본 한 줄: "대중교통 25분(예상) · 3.2km" / "자동차 15분 · 6.0km" / "이동시간 미확인" / "경로 확인 중..."
 * - 미확인: 0분으로 표시하지 않고 "이동시간 미확인" + [다시 조회]
 * - 미확인 이유(RTE-02-01 오류 문구, 서버 unknownReason): 한도 초과 "경로 조회 요청이 많아요. 잠시 후 다시 조회해 주세요.",
 *   경로 없음 "이 구간은 경로 정보가 없어요."를 "이동시간 미확인" 자리에 보인다. [다시 조회]는 이유와 상관없이 그대로 둔다
 *   (경로 없음도 대중교통은 출발 시각에 따라 경로가 생길 수 있어서)
 * - [다시 조회]가 없는 화면(onRefetch 없음: 조회 참여자·공개 화면)은 경로 없음만 문구를 바꾸고
 *   한도 초과·조회 실패는 "이동시간 미확인" (12/03 준희님 확정, v35 반영 예정)
 * - 누르면 상세 펼침: 대중교통 노선 요약(예: "버스 76 → 지하철 신분당선 · 환승 1회")
 * - 거리: 1km 이상 "3.2km", 1km 미만 "850m"
 * - 출처는 이 부품이 아니라 시간표 목록 맨 아래에 한 번만 표시(routeSourceText)
 * - 교통비(RTE-03-01, showFare): 구간 글자 옆에 " · 1,500원" / " · ¥210" / 도보 " · 0원" / " · 요금 미확인".
 *   이동시간이 확인된 구간에만 붙는다. 공개 화면(D)은 요금을 받지 않으므로 showFare를 넘기지 않는다(R11)
 *
 * 구글 도보 경고 (12/01 B와 정함, v35 반영 요청)
 * - 구글 Routes의 도보 경로는 베타라 인도·보행로가 빠질 수 있고, 도보 경로를 보여 줄 때 경고를 꼭 함께 보여 줘야 한다(구글 문서).
 * - 해외(구글) 도보 구간이 확인됐을 때 한 줄 아래 작은 글씨로 GOOGLE_WALK_WARNING을 보여 준다.
 *
 * 아직 없는 것: 누를 때 지도의 해당 경로선 강조(MapView에 구간 강조 속성이 필요), 도보 구간 상세(서버가 노선 요약만 줌)
 */
import { useId, useState } from 'react';
import { Button } from '../../../shared/components/Button';
import { SEGMENT_TEXT_UNKNOWN, isConfirmed, segmentFareText, segmentLineText } from '../api/routeApi';
import type { RouteSegmentInfo } from '../api/routeApi';
import './SegmentInfo.css';

/** 구글 도보 경로 경고 (12/01 B와 정한 문구, 기능정의서 v35 반영 요청) */
export const GOOGLE_WALK_WARNING = '도보 경로는 인도·보행로 정보가 빠져 있을 수 있어요.';

// 구글 도보 경고를 보여 줄 구간인지: 해외(구글) 도보 구간이고 경로가 확인됐을 때
// (부품 파일이라 함수는 내보내지 않는다: oxlint react/only-export-components)
function needsGoogleWalkWarning(segment: RouteSegmentInfo): boolean {
  return segment.provider === 'GOOGLE' && segment.travelMode === 'WALK' && isConfirmed(segment);
}

export interface SegmentInfoProps {
  segment: RouteSegmentInfo;
  /**
   * [다시 조회]를 눌렀을 때 (미확인 구간). 넘기지 않으면 버튼이 없다
   * (보기 참여자·공개 화면은 넘기지 않음. 소유자·편집 참여자만 다시 조회할 수 있음)
   */
  onRefetch?: () => void;
  /** 다시 조회 요청을 보내는 중이면 true (버튼을 잠근다) */
  refetching?: boolean;
  /** 구간 옆에 교통비를 보일지 (RTE-03-01, B 시간표만 true). 기본 false */
  showFare?: boolean;
}

export function SegmentInfo({ segment, onRefetch, refetching = false, showFare = false }: SegmentInfoProps) {
  const detailId = useId();
  const [open, setOpen] = useState(false);
  const fare = showFare ? segmentFareText(segment) : null;
  const line = segmentLineText(segment, Boolean(onRefetch));
  const text = fare ? `${line} · ${fare}` : line;
  const status = segment.status === 'CHECKING' ? 'checking' : isConfirmed(segment) ? 'confirmed' : 'unknown';
  const detail = status === 'confirmed' ? segment.transitSummary : null;

  return (
    <div className={`segment-info segment-info--${status}`}>
      {detail ? (
        <button
          type="button"
          className="segment-info__line segment-info__toggle"
          aria-expanded={open}
          aria-controls={detailId}
          onClick={() => setOpen((value) => !value)}
        >
          <span>{text}</span>
          <span className="segment-info__chevron" aria-hidden="true">
            {open ? '▴' : '▾'}
          </span>
        </button>
      ) : (
        <span className="segment-info__line" role={status === 'checking' ? 'status' : undefined}>
          {text}
        </span>
      )}
      {status === 'unknown' && onRefetch && (
        <Button
          type="button"
          variant="text"
          className="segment-info__refetch"
          onClick={onRefetch}
          disabled={refetching}
          aria-label={`${SEGMENT_TEXT_UNKNOWN} 다시 조회`}
        >
          다시 조회
        </Button>
      )}
      {detail && open && (
        <p id={detailId} className="segment-info__detail">
          {detail}
        </p>
      )}
      {needsGoogleWalkWarning(segment) && <p className="segment-info__notice">{GOOGLE_WALK_WARNING}</p>}
    </div>
  );
}
