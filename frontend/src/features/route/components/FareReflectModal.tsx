/*
 * 교통비 반영 미리보기 창 (RTE-03-02). 교통비 요약(FareInfo)의 [경비에 반영]으로 연다. 약속: contracts/route.yaml /fare-reflect
 *
 * 기능정의서 v35 그대로
 * - 반영 단위 [일차별 합계] [구간별]. 이미 다른 방식으로 반영한 일차는 그 단위를 고를 수 없다(서버가 알려 줌)
 * - 구간별: 반영할 구간 체크박스(처음엔 요금이 확인된 구간 모두 체크). 미확인 구간은 고를 수 없고, 도보는 0원이라 반영할 것이 없다
 * - 금액 옆에 계산 방식: 대중교통 "1인 금액"(인원 곱하기는 D 경비) / 통행료 "전체 금액"
 * - 미확인이 있으면 "미확인 n건은 직접 입력해 주세요", 반영한 구간이 없어졌으면 "연결 구간이 바뀌었어요"
 * - [반영]: 고른 것 중 이미 반영된 일차·구간이 있으면 먼저 묻는다
 *   - 금액이 바뀜: "반영한 교통비와 새 조회 금액이 달라요. 바꿀까요?" [바꾸기] [그대로 두기]
 *   - 금액이 같음: "이미 반영된 교통비가 있어요. 새 금액으로 바꿀까요?" [바꾸기] [취소] (BUD-02-02)
 * - 처리 중 [반영] '반영 중...' 비활성, 성공 "경비에 반영 완료"(3초), 실패는 서버 문구(없으면 "경비에 반영하지 못했어요. 다시 시도해 주세요.")
 * - 금액은 서버가 다시 계산한다(화면은 무엇을 반영할지만 보냄). 열기만 해서는 경비가 바뀌지 않는다
 *
 * - 구간별 경비 이름은 서버가 "1일차 교통비 하카타역→텐진역"으로 만든다(12/07 D와 정함). 장소 이름을 같이 보낸다
 * 디자인2 C-05 모양(12/07): 600×680 큰 창 + [×], 회색 알약 안 [일차별 합계] [구간별], 연파랑 줄 + 보조 파랑 체크박스,
 *   미확인·연결 구간 안내는 주황 안내 상자. 디자인의 [계산 방식] 고르기·[전체 선택]은 넣지 않음(정의서는 금액 옆 표시, 기능 없음)
 * 확정 필요(정의서에 없음): 창 제목, "반영됨" 표시, 미리보기를 못 불러왔을 때 문구, 창 안 구간 이름 "1. 카페 A → 식당 B"
 */
import { useCallback, useEffect, useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { Loading } from '../../../shared/components/Loading';
import { Modal } from '../../../shared/components/Modal';
import { useToast } from '../../../shared/hooks/useToast';
import {
  FARE_REFLECT_TEXT,
  FARE_TEXT_UNKNOWN,
  fareBasisText,
  formatFare,
  getFarePreview,
  reflectFare,
  reflectedAmountChanged,
} from '../api/routeApi';
import type { FarePreview, FareReflectUnit, FareReflected } from '../api/routeApi';
import './FareReflectModal.css';

export interface FareReflectModalProps {
  open: boolean;
  tripId: number;
  dayNo: number;
  /** 방문 ID -> 장소 이름 (구간 이름 "카페 A → 식당 B"). 없으면 순서 번호만 */
  visitNames: Map<number, string>;
  onClose: () => void;
}

type LoadState = { status: 'loading' } | { status: 'error'; message: string } | { status: 'done'; preview: FarePreview };

// 확인 창: 금액이 바뀐 반영이 있음 / 같은 금액으로 이미 반영됨
type AskState = null | 'changed' | 'same';

const segmentKey = (from: number, to: number) => `${from}-${to}`;

function amountText(amount: number | null, currency: string | null): string {
  return amount === null || currency === null ? FARE_TEXT_UNKNOWN : formatFare(Number(amount), currency);
}

export function FareReflectModal({ open, tripId, dayNo, visitNames, onClose }: FareReflectModalProps) {
  const toast = useToast();
  const [state, setState] = useState<LoadState>({ status: 'loading' });
  const [unit, setUnit] = useState<FareReflectUnit>('DAY');
  const [picked, setPicked] = useState<Set<string>>(new Set());
  const [ask, setAsk] = useState<AskState>(null);
  const [submitting, setSubmitting] = useState(false);

  // 처음 상태가 'loading'이라 여기서는 결과만 넣는다([다시 시도]는 retry가 'loading'으로 바꾼 뒤 부름)
  const load = useCallback(async () => {
    try {
      const preview = await getFarePreview(tripId, dayNo);
      setState({ status: 'done', preview });
      setUnit(preview.dayUnitAvailable || !preview.segmentUnitAvailable ? 'DAY' : 'SEGMENT');
      setPicked(
        new Set(
          preview.segments.filter((s) => s.kind === 'FARE').map((s) => segmentKey(s.fromVisitId, s.toVisitId)),
        ),
      );
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) return; // 로그인 화면으로 (공통 처리)
      const message = error instanceof ApiError && error.message ? error.message : FARE_REFLECT_TEXT.loadFailed;
      setState({ status: 'error', message });
    }
  }, [tripId, dayNo]);

  useEffect(() => {
    if (open) void load();
  }, [open, load]);

  const retry = () => {
    setState({ status: 'loading' });
    void load();
  };

  const close = () => {
    if (submitting) return;
    setAsk(null);
    setState({ status: 'loading' }); // 다시 열면 그때 교통비로 새로 받는다
    onClose();
  };

  const preview = state.status === 'done' ? state.preview : null;

  // 지금 단위에서 반영할 것 (일차별 = 통화별 합계 전부, 구간별 = 체크한 확인된 구간)
  const selection: { amount: number | null; currency: string | null; reflected: FareReflected | null }[] = !preview
    ? []
    : unit === 'DAY'
      ? preview.dayTotals
      : preview.segments.filter(
          (s) => s.kind === 'FARE' && picked.has(segmentKey(s.fromVisitId, s.toVisitId)),
        );
  const unitAvailable = preview ? (unit === 'DAY' ? preview.dayUnitAvailable : preview.segmentUnitAvailable) : false;
  const canReflect = unitAvailable && selection.length > 0;

  const submit = async (updateReflected: boolean) => {
    if (!preview) return;
    setAsk(null);
    // 이미 반영된 것만 골랐는데 [그대로 두기]면 보낼 것이 없다
    if (!updateReflected && selection.every((s) => s.reflected !== null)) return;
    setSubmitting(true);
    try {
      const result = await reflectFare(tripId, {
        dayNo,
        unit,
        segments:
          unit === 'SEGMENT'
            ? preview.segments
                .filter((s) => s.kind === 'FARE' && picked.has(segmentKey(s.fromVisitId, s.toVisitId)))
                .map((s) => ({
                  fromVisitId: s.fromVisitId,
                  toVisitId: s.toVisitId,
                  fromName: visitNames.get(s.fromVisitId), // 경비 이름용 (구글 장소 이름은 서버에 없음)
                  toName: visitNames.get(s.toVisitId),
                }))
            : undefined,
        updateReflected,
      });
      setSubmitting(false);
      if (result.created + result.updated > 0) toast.show({ message: FARE_REFLECT_TEXT.success });
      close();
    } catch (error) {
      setSubmitting(false);
      if (error instanceof ApiError && error.status === 401) return;
      const message = error instanceof ApiError && error.message ? error.message : FARE_REFLECT_TEXT.failed;
      toast.show({ message, type: 'error' });
    }
  };

  // [반영]: 이미 반영된 것이 섞여 있으면 먼저 묻는다
  const onReflect = () => {
    const reflected = selection.filter((s) => s.reflected !== null);
    if (reflected.length === 0) {
      void submit(false);
      return;
    }
    const changed = reflected.some((s) => s.reflected && reflectedAmountChanged(s.reflected, s.amount, s.currency));
    setAsk(changed ? 'changed' : 'same');
  };

  const togglePick = (key: string) => {
    setPicked((before) => {
      const next = new Set(before);
      if (next.has(key)) next.delete(key);
      else next.add(key);
      return next;
    });
  };

  const segmentName = (index: number, from: number, to: number) => {
    const fromName = visitNames.get(from);
    const toName = visitNames.get(to);
    return fromName && toName ? `${index + 1}. ${fromName} → ${toName}` : `${index + 1} → ${index + 2}`;
  };

  return (
    <>
      <Modal
        open={open}
        title={FARE_REFLECT_TEXT.title}
        size="lg"
        onClose={close}
        footer={
          <>
            <Button variant="secondary" onClick={close} disabled={submitting}>
              {FARE_REFLECT_TEXT.cancel}
            </Button>
            <Button
              variant="primary"
              onClick={onReflect}
              disabled={!canReflect}
              loading={submitting}
              loadingText={FARE_REFLECT_TEXT.reflecting}
            >
              {FARE_REFLECT_TEXT.reflect}
            </Button>
          </>
        }
      >
        {state.status === 'loading' && <Loading count={3} variant="line" />}
        {state.status === 'error' && (
          <div className="fare-reflect__error" role="alert">
            <p>{state.message}</p>
            <Button variant="text" onClick={retry}>
              다시 시도
            </Button>
          </div>
        )}
        {preview && (
          <div className="fare-reflect">
            <p className="fare-reflect__day">{dayNo}일차</p>
            <div className="fare-reflect__field">
              <span className="fare-reflect__label">반영 단위</span>
              <div className="fare-reflect__units" role="radiogroup" aria-label="반영 단위">
                {(['DAY', 'SEGMENT'] as const).map((value) => {
                  const available = value === 'DAY' ? preview.dayUnitAvailable : preview.segmentUnitAvailable;
                  return (
                    <label
                      key={value}
                      className={`fare-reflect__unit${unit === value ? ' fare-reflect__unit--on' : ''}`}
                      aria-disabled={!available || undefined}
                    >
                      <input
                        type="radio"
                        className="fare-reflect__radio"
                        name="fare-reflect-unit"
                        value={value}
                        checked={unit === value}
                        disabled={!available || submitting}
                        onChange={() => setUnit(value)}
                      />
                      {value === 'DAY' ? FARE_REFLECT_TEXT.unitDay : FARE_REFLECT_TEXT.unitSegment}
                    </label>
                  );
                })}
              </div>
            </div>

            {unit === 'DAY' && (
              <ul className="fare-reflect__list">
                {preview.dayTotals.length === 0 && <li className="fare-reflect__empty">{FARE_REFLECT_TEXT.nothing}</li>}
                {preview.dayTotals.map((total) => (
                  <li key={total.currency} className="fare-reflect__row">
                    <span className="fare-reflect__name">교통비</span>
                    <span className="fare-reflect__amount">
                      {formatFare(Number(total.amount), total.currency)}
                      {fareBasisText(total.fareBasis) && (
                        <span className="fare-reflect__basis"> · {fareBasisText(total.fareBasis)}</span>
                      )}
                    </span>
                    {total.reflected && <span className="fare-reflect__badge">{FARE_REFLECT_TEXT.reflectedBadge}</span>}
                  </li>
                ))}
              </ul>
            )}

            {unit === 'SEGMENT' && <p className="fare-reflect__label">반영할 구간</p>}
            {unit === 'SEGMENT' && (
              <ul className="fare-reflect__list">
                {preview.segments.map((segment, index) => {
                  const key = segmentKey(segment.fromVisitId, segment.toVisitId);
                  const selectable = segment.kind === 'FARE';
                  return (
                    <li key={key} className={`fare-reflect__row${selectable ? '' : ' fare-reflect__row--off'}`}>
                      <label className="fare-reflect__check">
                        <input
                          type="checkbox"
                          className="fare-reflect__checkbox"
                          checked={selectable && picked.has(key)}
                          disabled={!selectable || submitting}
                          onChange={() => togglePick(key)}
                        />
                        <span className="fare-reflect__name">
                          {segmentName(index, segment.fromVisitId, segment.toVisitId)}
                        </span>
                      </label>
                      <span className="fare-reflect__amount">
                        {segment.kind === 'FREE' ? FARE_REFLECT_TEXT.free : amountText(segment.amount, segment.currency)}
                        {segment.kind === 'FARE' && fareBasisText(segment.fareBasis) && (
                          <span className="fare-reflect__basis"> · {fareBasisText(segment.fareBasis)}</span>
                        )}
                      </span>
                      {segment.reflected && (
                        <span className="fare-reflect__badge">{FARE_REFLECT_TEXT.reflectedBadge}</span>
                      )}
                    </li>
                  );
                })}
              </ul>
            )}

            {preview.unknownCount > 0 && (
              <p className="fare-reflect__note fare-reflect__note--caution">
                {FARE_REFLECT_TEXT.unknown(preview.unknownCount)}
              </p>
            )}
            {preview.changedLinks.length > 0 && (
              <div className="fare-reflect__changed">
                <p className="fare-reflect__changed-title">{FARE_REFLECT_TEXT.changed}</p>
                <ul className="fare-reflect__changed-list">
                  {preview.changedLinks.map((link) => (
                    <li key={link.itemId}>{formatFare(Number(link.amount), link.currency)}</li>
                  ))}
                </ul>
              </div>
            )}
          </div>
        )}
      </Modal>

      <ConfirmDialog
        open={ask !== null}
        message={ask === 'changed' ? FARE_REFLECT_TEXT.amountChanged : FARE_REFLECT_TEXT.alreadyReflected}
        confirmLabel={FARE_REFLECT_TEXT.amountChangedConfirm}
        cancelLabel={ask === 'changed' ? FARE_REFLECT_TEXT.amountChangedKeep : FARE_REFLECT_TEXT.cancel}
        onConfirm={() => void submit(true)}
        // [그대로 두기]: 바뀐 금액은 그대로 두고 새 일차·구간만 반영 / [취소]: 아무것도 하지 않음
        onCancel={() => (ask === 'changed' ? void submit(false) : setAsk(null))}
      />
    </>
  );
}
