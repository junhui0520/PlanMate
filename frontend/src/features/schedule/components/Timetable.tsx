/*
 * 날짜별 시간표 (SCH-01-01). 고른 일차의 방문 일정을 시간순으로 보여 준다.
 * - 목록 순서 = 순서 번호 = 지도 핀 번호 (서버가 방문시간 -> 추가된 순서로 정렬해서 준다)
 * - 빈 날짜: "이 날은 아직 일정이 없어요. 후보에서 장소를 골라 일정에 넣어 보세요." + [후보에서 장소 추가하기]
 *   (소유자·편집 참여자만 버튼, 누르면 후보 탭 검색창에 바로 커서. 11/30 A·C와 정함, v35 반영 요청)
 * - [...] > [삭제]: 메모가 있으면 "메모도 함께 삭제돼요. 삭제할까요?" 확인 후, 없으면 바로 저장(SCH-02-01)
 * TODO(B, C RouteService 합친 뒤): 카드 사이 구간 이동 정보(C SegmentInfo) + 목록 맨 아래 출처(routeSourceText)
 */
import { useState } from 'react';
import { Button } from '../../../shared/components/Button';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { visitPlaceCategory, visitPlaceName } from '../api/scheduleApi';
import type { PlaceNameLoad, TimetableDay, VisitItem as Visit } from '../api/scheduleApi';
import { VisitItem } from './VisitItem';
import './Timetable.css';

// 안내 문구 (기능정의서 SCH-01-01·SCH-02-01 그대로)
const MSG_EMPTY_DAY = '이 날은 아직 일정이 없어요. 후보에서 장소를 골라 일정에 넣어 보세요.';
const MSG_DELETE_WITH_MEMO = '메모도 함께 삭제돼요. 삭제할까요?';

export interface TimetableProps {
  day: TimetableDay;
  placeNames: Map<number, PlaceNameLoad>; // 후보 ID -> 구글 장소 이름
  canEdit: boolean;
  highlightedId: number | null; // 강조할 방문 항목 ID (지도 핀과 같은 값)
  onSelect: (visitId: number) => void;
  onDelete: (visit: Visit) => Promise<boolean>;
  onAddFromCandidates: () => void;
}

export function Timetable({ day, placeNames, canEdit, highlightedId, onSelect, onDelete, onAddFromCandidates }: TimetableProps) {
  const [confirmTarget, setConfirmTarget] = useState<Visit | null>(null);
  const [deletingId, setDeletingId] = useState<number | null>(null);

  const remove = async (visit: Visit) => {
    setDeletingId(visit.visitId);
    try {
      await onDelete(visit);
    } finally {
      setDeletingId(null);
      setConfirmTarget(null);
    }
  };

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
        {day.visits.map((visit, index) => (
          <VisitItem
            key={visit.visitId}
            visit={visit}
            order={index + 1}
            placeName={visitPlaceName(visit, placeNames)}
            placeCategory={visitPlaceCategory(visit, placeNames)}
            placeFailed={placeNames.get(visit.candidateId)?.status === 'failed'}
            canEdit={canEdit}
            highlighted={highlightedId === visit.visitId}
            deleting={deletingId === visit.visitId}
            onSelect={() => onSelect(visit.visitId)}
            onDelete={() => (visit.memo ? setConfirmTarget(visit) : void remove(visit))}
          />
        ))}
      </ol>

      <ConfirmDialog
        open={confirmTarget !== null}
        message={MSG_DELETE_WITH_MEMO}
        confirmLabel="삭제"
        confirmLoading={confirmTarget !== null && deletingId === confirmTarget.visitId}
        confirmLoadingText="삭제 중..."
        onConfirm={() => confirmTarget && void remove(confirmTarget)}
        onCancel={() => setConfirmTarget(null)}
      />
    </>
  );
}
