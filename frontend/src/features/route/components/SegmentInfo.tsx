/*
 * 구간 이동 정보 (RTE-02-02). B 시간표 카드 사이 연결 영역(SCH-01-01)·D 공개 미리보기·공개 상세(요금 제외)에 넣는다.
 *
 * 기능정의서 v34 그대로
 * - 기본 한 줄: "대중교통 25분(예상) · 3.2km" / "자동차 15분 · 6.0km" / "이동시간 미확인" / "경로 확인 중..."
 * - 미확인: 0분으로 표시하지 않고 "이동시간 미확인" + [다시 조회]
 * - 누르면 상세 펼침: 대중교통 노선 요약(예: "버스 76 → 지하철 신분당선 · 환승 1회")
 * - 거리: 1km 이상 "3.2km", 1km 미만 "850m"
 * - 출처는 이 부품이 아니라 시간표 목록 맨 아래에 한 번만 표시(routeSourceText)
 *
 * 아직 없는 것: 누를 때 지도의 해당 경로선 강조(MapView에 구간 강조 속성이 필요), 도보 구간 상세(서버가 노선 요약만 줌)
 */
import { useId, useState } from 'react';
import { Button } from '../../../shared/components/Button';
import { SEGMENT_TEXT_UNKNOWN, isConfirmed, segmentLineText } from '../api/routeApi';
import type { RouteSegmentInfo } from '../api/routeApi';
import './SegmentInfo.css';

export interface SegmentInfoProps {
  segment: RouteSegmentInfo;
  /**
   * [다시 조회]를 눌렀을 때 (미확인 구간). 넘기지 않으면 버튼이 없다
   * (보기 참여자·공개 화면은 넘기지 않음. 소유자·편집 참여자만 다시 조회할 수 있음)
   */
  onRefetch?: () => void;
  /** 다시 조회 요청을 보내는 중이면 true (버튼을 잠근다) */
  refetching?: boolean;
}

export function SegmentInfo({ segment, onRefetch, refetching = false }: SegmentInfoProps) {
  const detailId = useId();
  const [open, setOpen] = useState(false);
  const text = segmentLineText(segment);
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
    </div>
  );
}
