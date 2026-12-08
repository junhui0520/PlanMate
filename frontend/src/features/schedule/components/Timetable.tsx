/*
 * 날짜별 시간표 (SCH-01-01). 고른 일차의 방문 일정을 시간순으로 보여 준다.
 * - 목록 순서 = 순서 번호 = 지도 핀 번호 (서버가 방문시간 -> 추가된 순서로 정렬해서 준다)
 * - 빈 날짜: "이 날은 아직 일정이 없어요. 후보에서 장소를 골라 일정에 넣어 보세요." + [후보에서 장소 추가하기]
 *   (소유자·편집 참여자만 버튼, 누르면 후보 탭 검색창에 바로 커서. 11/30 A·C와 정함, v35 반영 요청)
 * - [...] > [삭제]: 항상 확인 창 후 저장(SCH-02-01). 메모가 있으면 "메모도 함께 삭제돼요. 삭제할까요?",
 *   없으면 "일정에서 삭제할까요?" (12/02 B 결정: 메모가 없어도 잘못 눌러 지우지 않게, 정의서 v35 반영 요청)
 * - 카드 사이: 다음 장소까지 이동 정보(C SegmentInfo, RTE-02-02). "대중교통 25분(예상) · 3.2km · 1,500원" / "경로 확인 중..."
 *   / "이동시간 미확인" + [다시 조회](소유자·편집 참여자만). 교통비(RTE-03-01)는 C가 "· 요금 미확인"·도보 "· 0원"까지 붙임
 * - 목록 맨 아래: 그날 교통비 요약(C FareInfo, RTE-03-01) "교통비 3,000원 · 미확인 2건 제외"(통화별 한 줄, 구간 없는 날은 없음)
 *   그 아래 정보 출처 "경로 정보: 카카오맵"(확인된 구간이 있을 때만, routeSourceText)
 * - 드래그 순서 변경 (SCH-03-01, 같은 날 안에서만): 옮긴 항목의 방문시간만 바꾼다
 *   - 새 방문시간 = 바로 앞 항목의 종료시각 / 맨 앞이면 = 바로 뒤 항목 방문시간 - 옮긴 항목 체류시간(최소 00:00)
 *   - 다른 항목 시간은 그대로(겹치면 경고). 계산한 방문시간이 23:55를 넘으면 옮기지 않고 안내
 * - 메모 (SCH-05-01): 메모 영역은 한 번에 하나만. 작성 중에 다른 카드 메모를 열면 "작성 중인 메모를 버릴까요?"
 *   맨 끝에 날씨 정보 출처 "날씨 정보: Open-Meteo" (SUP-01-01, D WEATHER_SOURCE_TEXT)
 */
import { Fragment, useState } from 'react';
import type { DragEvent } from 'react';
import { useToast } from '../../../shared/hooks/useToast';
import { Button } from '../../../shared/components/Button';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { routeSourceText } from '../../route/api/routeApi';
import { WEATHER_SOURCE_TEXT } from '../../weather/api/weatherApi';
import type { RouteSegmentInfo } from '../../route/api/routeApi';
import { FareInfo } from '../../route/components/FareInfo';
import { SegmentInfo } from '../../route/components/SegmentInfo';
import { dayWarnings, toMinutes, visitPlaceName } from '../api/scheduleApi';
import type { PlaceNameLoad, TimetableDay, VisitItem as Visit } from '../api/scheduleApi';
import { MemoPanel } from './MemoPanel';
import { VisitItem } from './VisitItem';
import './Timetable.css';

// 안내 문구 (기능정의서 SCH-01-01·SCH-02-01 그대로)
const MSG_EMPTY_DAY = '이 날은 아직 일정이 없어요. 후보에서 장소를 골라 일정에 넣어 보세요.';
const MSG_DELETE_WITH_MEMO = '메모도 함께 삭제돼요. 삭제할까요?';
const MSG_DELETE_VISIT = '일정에서 삭제할까요?';
const MSG_UNPIN = '고정을 해제할까요?'; // SCH-04-02
const MSG_DRAG_MIDNIGHT = '이 위치로 옮기면 자정을 넘겨요. 시간을 먼저 조정해 주세요.'; // SCH-03-01
const MSG_DISCARD_MEMO = '작성 중인 메모를 버릴까요?'; // SCH-05-01

export interface TimetableProps {
  day: TimetableDay;
  placeNames: Map<number, PlaceNameLoad>; // 후보 ID -> 구글 장소 이름
  canEdit: boolean;
  highlightedId: number | null; // 강조할 방문 항목 ID (지도 핀과 같은 값)
  changedVisitIds: Set<number>; // 바뀐 항목 점을 찍을 방문 ID (COL-06-01)
  onSelect: (visitId: number) => void; // 카드 이름·시간 -> 지도 핀 강조
  onOpenDetail: (visitId: number) => void; // [상세정보] -> 장소 상세 (PLC-02-01)
  onDelete: (visit: Visit) => Promise<boolean>;
  onEdit: (visit: Visit) => void; // [...] > [수정] (SCH-04-01)
  onUnpin: (visit: Visit) => Promise<boolean>; // 압정 > "고정을 해제할까요?" (SCH-04-02)
  onMove: (visit: Visit, startTime: string) => Promise<boolean>; // 드래그로 순서 변경 (SCH-03-01)
  onSaveMemo: (visit: Visit, content: string) => Promise<boolean>; // 메모 [완료] (SCH-05-01)
  onDeleteMemo: (visit: Visit) => Promise<boolean>; // 메모 [삭제]
  saving: boolean; // 일정 저장 중 (메모 버튼 "저장 중...")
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
  changedVisitIds,
  onSelect,
  onOpenDetail,
  onDelete,
  onEdit,
  onUnpin,
  onMove,
  onSaveMemo,
  onDeleteMemo,
  saving,
  onAddFromCandidates,
  onRefetchSegment,
  refetchingVisitId,
}: TimetableProps) {
  const [confirmTarget, setConfirmTarget] = useState<Visit | null>(null);
  const [deletingId, setDeletingId] = useState<number | null>(null);
  const toast = useToast();
  const [unpinTarget, setUnpinTarget] = useState<Visit | null>(null);
  // SCH-03-01 드래그: 끄는 항목, 놓일 자리(0 = 맨 앞 ... n = 맨 뒤)
  const [dragId, setDragId] = useState<number | null>(null);
  const [dropIndex, setDropIndex] = useState<number | null>(null);
  // SCH-05-01 열린 메모(한 번에 하나), 입력칸에 바뀐 글이 있는지, 버릴지 묻는 중인 다음 메모
  const [memoId, setMemoId] = useState<number | null>(null);
  const [memoDirty, setMemoDirty] = useState(false);
  const [pendingMemoId, setPendingMemoId] = useState<number | null | undefined>(undefined);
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

  // ===== SCH-03-01 드래그 =====
  const dragOver = (e: DragEvent<HTMLLIElement>, index: number) => {
    if (dragId === null) return;
    e.preventDefault(); // 놓을 수 있는 자리
    const rect = e.currentTarget.getBoundingClientRect();
    setDropIndex(e.clientY < rect.top + rect.height / 2 ? index : index + 1);
  };
  const endDrag = () => {
    setDragId(null);
    setDropIndex(null);
  };
  const drop = (e: DragEvent) => {
    e.preventDefault();
    const visit = day.visits.find((v) => v.visitId === dragId);
    const insertAt = dropIndex;
    endDrag();
    if (!visit || insertAt === null) return;
    const from = day.visits.indexOf(visit);
    const position = insertAt > from ? insertAt - 1 : insertAt; // 옮긴 항목을 뺀 목록에서의 자리
    if (position === from) return; // 제자리
    const others = day.visits.filter((v) => v !== visit);
    const prev = others[position - 1];
    const next = others[position];
    const start = prev
      ? toMinutes(prev.startTime) + prev.stayMinutes // 바로 앞 항목의 종료시각
      : Math.max(toMinutes(next.startTime) - visit.stayMinutes, 0); // 맨 앞: 바로 뒤 방문시간 - 체류시간
    if (start > toMinutes('23:55')) {
      toast.show({ message: MSG_DRAG_MIDNIGHT, type: 'error' });
      return;
    }
    const hhmm = `${String(Math.floor(start / 60)).padStart(2, '0')}:${String(start % 60).padStart(2, '0')}`;
    if (hhmm !== visit.startTime) void onMove(visit, hhmm);
  };

  // ===== SCH-05-01 메모 영역 열고 닫기 (한 번에 하나) =====
  const openMemo = (visitId: number | null) => {
    setMemoDirty(false);
    setMemoId(visitId);
  };
  const toggleMemo = (visitId: number) => {
    const next = memoId === visitId ? null : visitId;
    if (memoDirty) setPendingMemoId(next); // 작성 중이면 버릴지 먼저 묻기
    else openMemo(next);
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
                placeFailed={placeNames.get(visit.candidateId)?.status === 'failed'}
                canEdit={canEdit}
                highlighted={highlightedId === visit.visitId}
                changed={changedVisitIds.has(visit.visitId)}
                deleting={deletingId === visit.visitId}
                warnings={warnings.get(visit.visitId) ?? []}
                onSelect={() => onSelect(visit.visitId)}
                onOpenDetail={() => onOpenDetail(visit.visitId)}
                onEdit={() => onEdit(visit)}
                onUnpin={() => setUnpinTarget(visit)}
                onDelete={() => setConfirmTarget(visit)}
                dragging={dragId === visit.visitId}
                dropLine={
                  dragId === null || dropIndex === null
                    ? null
                    : dropIndex === index
                      ? 'before'
                      : dropIndex === index + 1 && index === day.visits.length - 1
                        ? 'after'
                        : null
                }
                onDragStart={(e) => {
                  e.dataTransfer.effectAllowed = 'move';
                  setDragId(visit.visitId);
                }}
                onDragEnd={endDrag}
                onDragOver={(e) => dragOver(e, index)}
                onDrop={drop}
                memoOpen={memoId === visit.visitId}
                onToggleMemo={() => toggleMemo(visit.visitId)}
                memoPanel={
                  <MemoPanel
                    memo={visit.memo}
                    canEdit={canEdit}
                    saving={saving}
                    onSave={(content) => onSaveMemo(visit, content)}
                    onDelete={() => onDeleteMemo(visit)}
                    onClose={() => openMemo(null)}
                    onDirtyChange={setMemoDirty}
                  />
                }
              />
              {segment && (
                <li className="timetable__segment">
                  <SegmentInfo
                    segment={segment}
                    showFare // 교통비 (RTE-03-01)
                    onRefetch={onRefetchSegment ? () => onRefetchSegment(segment) : undefined}
                    refetching={refetchingVisitId === visit.visitId}
                  />
                </li>
              )}
            </Fragment>
          );
        })}
      </ol>
      {/* RTE-03-01 그날 교통비 요약 (12/02 C와 정함: 목록 맨 아래, 정보 출처 줄 바로 위)
          RTE-03-02 [경비에 반영]은 소유자·편집 참여자만 (12/07 C 추가) */}
      <FareInfo
        segments={day.segments}
        reflect={canEdit ? { dayNo: day.dayNo, visits: day.visits, placeNames } : undefined}
      />
      {sourceText && <p className="timetable__source">{sourceText}</p>}
      <p className="timetable__source">{WEATHER_SOURCE_TEXT}</p>

      <ConfirmDialog
        open={confirmTarget !== null}
        message={confirmTarget?.memo ? MSG_DELETE_WITH_MEMO : MSG_DELETE_VISIT}
        confirmLabel="삭제"
        confirmLoading={confirmTarget !== null && deletingId === confirmTarget.visitId}
        confirmLoadingText="삭제 중..."
        onConfirm={() => confirmTarget && void remove(confirmTarget)}
        onCancel={() => setConfirmTarget(null)}
      />
      <ConfirmDialog
        open={pendingMemoId !== undefined}
        message={MSG_DISCARD_MEMO}
        onConfirm={() => {
          openMemo(pendingMemoId ?? null);
          setPendingMemoId(undefined);
        }}
        onCancel={() => setPendingMemoId(undefined)}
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
