/*
 * 날짜별 시간표 (SCH-01-01). 고른 일차의 방문 일정을 시간순으로 보여 준다.
 * - 목록 순서 = 순서 번호 = 지도 핀 번호 (서버가 방문시간 -> 추가된 순서로 정렬해서 준다)
 * - 빈 날짜: "이 날은 아직 일정이 없어요. 후보에서 장소를 골라 일정에 넣어 보세요." + [후보에서 장소 추가하기]
 *   (소유자·편집 참여자만 버튼, 누르면 후보 탭 검색창에 바로 커서. 11/30 A·C와 정함, v35 반영 요청)
 * - [...] > [삭제]: 메모가 있으면 "메모도 함께 삭제돼요. 삭제할까요?" 확인 후, 없으면 바로 저장(SCH-02-01)
 * - 카드 사이: 다음 장소까지 이동 정보(C SegmentInfo, RTE-02-02). "대중교통 25분(예상) · 3.2km" / "경로 확인 중..."
 *   / "이동시간 미확인" + [다시 조회](소유자·편집 참여자만)
 * - 목록 맨 아래: 정보 출처 "경로 정보: 카카오맵"(확인된 구간이 있을 때만, routeSourceText)
 * TODO(E에 요청): 날씨 정보 출처(SUP-01-01)도 목록 맨 아래에
 */
import { Fragment, useState } from 'react';
import { Button } from '../../../shared/components/Button';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { routeSourceText } from '../../route/api/routeApi';
import type { RouteSegmentInfo } from '../../route/api/routeApi';
import { SegmentInfo } from '../../route/components/SegmentInfo';
import { dayWarnings, visitPlaceCategory, visitPlaceName } from '../api/scheduleApi';
import type { PlaceNameLoad, TimetableDay, VisitItem as Visit } from '../api/scheduleApi';
import { VisitItem } from './VisitItem';
import './Timetable.css';

// 안내 문구 (기능정의서 SCH-01-01·SCH-02-01 그대로)
const MSG_EMPTY_DAY = '이 날은 아직 일정이 없어요. 후보에서 장소를 골라 일정에 넣어 보세요.';
const MSG_DELETE_WITH_MEMO = '메모도 함께 삭제돼요. 삭제할까요?';
const MSG_UNPIN = '고정을 해제할까요?'; // SCH-04-02

export interface TimetableProps {
  day: TimetableDay;
  placeNames: Map<number, PlaceNameLoad>; // 후보 ID -> 구글 장소 이름
  canEdit: boolean;
  highlightedId: number | null; // 강조할 방문 항목 ID (지도 핀과 같은 값)
  onSelect: (visitId: number) => void;
  onDelete: (visit: Visit) => Promise<boolean>;
  onEdit: (visit: Visit) => void; // [...] > [수정] (SCH-04-01)
  onUnpin: (visit: Visit) => Promise<boolean>; // 압정 > "고정을 해제할까요?" (SCH-04-02)
  onAddFromCandidates: () => void;
  /** 구간 [다시 조회] (넘기지 않으면 버튼 없음: 조회 참여자) */
  onRefetchSegment?: (segment: RouteSegmentInfo) => void;
  refetchingVisitId: number | null; // [다시 조회] 요청 중인 구간의 출발 방문 ID
}

export function Timetable({
  day,
  placeNames,
  canEdit,
  highlightedId,
  onSelect,
  onDelete,
  onEdit,
  onUnpin,
  onAddFromCandidates,
  onRefetchSegment,
  refetchingVisitId,
}: TimetableProps) {
  const [confirmTarget, setConfirmTarget] = useState<Visit | null>(null);
  const [deletingId, setDeletingId] = useState<number | null>(null);
  const [unpinTarget, setUnpinTarget] = useState<Visit | null>(null);
  const [unpinning, setUnpinning] = useState(false);

  const unpin = async (visit: Visit) => {
    setUnpinning(true);
    try {
      await onUnpin(visit);
    } finally {
      setUnpinning(false);
      setUnpinTarget(null);
    }
  };

  const remove = async (visit: Visit) => {
    setDeletingId(visit.visitId);
    try {
      await onDelete(visit);
    } finally {
      setDeletingId(null);
      setConfirmTarget(null);
    }
  };

  const sourceText = routeSourceText(day.segments);
  // SCH-04-01 경고 (화면에서 매번 계산, 저장하지 않음)
  const warnings = dayWarnings(
    day.visits.map((v) => ({
      visitId: v.visitId,
      startTime: v.startTime,
      stayMinutes: v.stayMinutes,
      placeName: visitPlaceName(v, placeNames) ?? '',
    })),
    day.segments,
  );

  if (day.visits.length === 0) {
    return (
      <div className="timetable__empty">
        <p>{MSG_EMPTY_DAY}</p>
        {canEdit && (
          <Button variant="secondary" onClick={onAddFromCandidates}>
            후보에서 장소 추가하기
          </Button>
        )}
      </div>
    );
  }

  return (
    <>
      <ol className="timetable">
        {day.visits.map((visit, index) => {
          // 이 방문 -> 다음 방문 구간 (마지막 방문은 없음)
          const segment = day.segments.find((s) => s.fromVisitId === visit.visitId);
          return (
            <Fragment key={visit.visitId}>
              <VisitItem
                visit={visit}
                order={index + 1}
                placeName={visitPlaceName(visit, placeNames)}
                placeCategory={visitPlaceCategory(visit, placeNames)}
                placeFailed={placeNames.get(visit.candidateId)?.status === 'failed'}
                canEdit={canEdit}
                highlighted={highlightedId === visit.visitId}
                deleting={deletingId === visit.visitId}
                warnings={warnings.get(visit.visitId) ?? []}
                onSelect={() => onSelect(visit.visitId)}
                onEdit={() => onEdit(visit)}
                onUnpin={() => setUnpinTarget(visit)}
                onDelete={() => (visit.memo ? setConfirmTarget(visit) : void remove(visit))}
              />
              {segment && (
                <li className="timetable__segment">
                  <SegmentInfo
                    segment={segment}
                    onRefetch={onRefetchSegment ? () => onRefetchSegment(segment) : undefined}
                    refetching={refetchingVisitId === visit.visitId}
                  />
                </li>
              )}
            </Fragment>
          );
        })}
      </ol>
      {sourceText && <p className="timetable__source">{sourceText}</p>}

      <ConfirmDialog
        open={confirmTarget !== null}
        message={MSG_DELETE_WITH_MEMO}
        confirmLabel="삭제"
        confirmLoading={confirmTarget !== null && deletingId === confirmTarget.visitId}
        confirmLoadingText="삭제 중..."
        onConfirm={() => confirmTarget && void remove(confirmTarget)}
        onCancel={() => setConfirmTarget(null)}
      />
      <ConfirmDialog
        open={unpinTarget !== null}
        message={MSG_UNPIN}
        confirmLabel="해제"
        confirmLoading={unpinning}
        confirmLoadingText="해제 중..."
        onConfirm={() => unpinTarget && void unpin(unpinTarget)}
        onCancel={() => setUnpinTarget(null)}
      />
    </>
  );
}
