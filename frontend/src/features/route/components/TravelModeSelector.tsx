/*
 * 여행 기본 이동수단 선택 (RTE-01-01). B 일정 화면 위쪽에 넣는다:
 *   <TravelModeSelector tripId={trip.tripId} travelMode={trip.travelMode} canEdit={canEdit} onChanged={...} />
 *
 * 기능정의서 v34 그대로
 * - 버튼 두 개 [대중교통+도보] [자동차], 선택된 쪽 표시. 조회 참여자는 바꿀 수 없음(버튼 잠김)
 * - 바꿀 때 확인 창: "이동수단을 바꾸면 모든 구간의 경로를 다시 조회해요. 이전 AI 추천은 다시 받아야 해요."
 * - [확인] -> 바로 저장 -> 참여자에게 전파(서버, TRIP_INFO) -> 모든 구간 다시 조회('경로 확인 중...')
 * - 바꾸는 중: 두 버튼 비활성 + 누른 버튼 글자 '바꾸는 중...'
 * - 성공: "이동수단 변경 완료" / 실패: "이동수단을 바꾸지 못했어요. 다시 시도해 주세요." / 권한 없음: "편집 권한이 없어요."(서버 문구)
 *
 * 저장한 사람 자신에게는 전파가 오지 않아서, 성공하면 onChanged로 부르는 쪽(B)이 여행·시간표를 다시 받는다.
 * TODO(V02 결과 뒤): 도시에서 지원하지 않는 방식은 누를 수 없게 + 안내("이 도시에서는 자동차 경로를 지원하지 않아요.")
 */
import { useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { useToast } from '../../../shared/hooks/useToast';
import type { TravelMode } from '../../trip/api/tripApi';
import { TRAVEL_MODE_TEXT, changeTravelMode } from '../api/routeApi';
import './TravelModeSelector.css';

export interface TravelModeSelectorProps {
  tripId: number;
  /** 여행 상세(B)의 지금 이동수단 */
  travelMode: TravelMode;
  /** 소유자·편집 참여자만 true (조회 참여자는 보기만) */
  canEdit: boolean;
  /** 바꾸기에 성공했을 때. 부르는 쪽이 여행 상세·시간표를 다시 받는다 */
  onChanged: (travelMode: TravelMode) => void;
}

export function TravelModeSelector({ tripId, travelMode, canEdit, onChanged }: TravelModeSelectorProps) {
  const toast = useToast();
  const [target, setTarget] = useState<TravelMode | null>(null); // 확인 창에서 고른 방식
  const [changing, setChanging] = useState<TravelMode | null>(null); // 저장 중인 방식

  const confirm = async () => {
    if (!target) return;
    const next = target;
    setTarget(null);
    setChanging(next);
    try {
      const saved = await changeTravelMode(tripId, next);
      toast.show({ message: TRAVEL_MODE_TEXT.changed });
      onChanged(saved);
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) return; // 로그인 화면 이동은 공통 처리
      const message =
        error instanceof ApiError && error.code === 'EDIT_PERMISSION_DENIED' && error.message
          ? error.message
          : TRAVEL_MODE_TEXT.changeFailed;
      toast.show({ message, type: 'error' });
    } finally {
      setChanging(null);
    }
  };

  return (
    <div className="travel-mode" role="group" aria-label="이동수단">
      {/* 디자인2 B-03: 앞에 "이동수단" 글자 + 회색 알약 안 두 버튼 (읽어 주기는 group 이름으로 충분해서 숨김) */}
      <span className="travel-mode__label" aria-hidden="true">
        이동수단
      </span>
      <div className="travel-mode__pills">
        {TRAVEL_MODE_TEXT.options.map((option) => {
          const selected = option.mode === travelMode;
          return (
            <button
              key={option.mode}
              type="button"
              className={`travel-mode__option${selected ? ' travel-mode__option--selected' : ''}`}
              aria-pressed={selected}
              disabled={!canEdit || changing !== null}
              onClick={() => {
                if (!selected) setTarget(option.mode);
              }}
            >
              {changing === option.mode ? TRAVEL_MODE_TEXT.changing : option.label}
            </button>
          );
        })}
      </div>
      <ConfirmDialog
        open={target !== null}
        message={TRAVEL_MODE_TEXT.confirm}
        onConfirm={() => void confirm()}
        onCancel={() => setTarget(null)}
      />
    </div>
  );
}
