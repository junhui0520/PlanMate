/*
 * 기간 변경 확인 창 (TRP-03-03).
 * 여행 정보 수정(TRP-03-01)에서 기간을 바꾸고 [저장]했을 때, 일정에 방문 항목이 있으면 먼저 띄운다.
 * [변경]을 눌러야 기간이 저장되고 일정이 모두 비워진다. 방문 항목이 0개면 이 창 없이 바로 저장한다(부르는 쪽).
 */
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';

// 안내 문구 (기능정의서 TRP-03-03 그대로, n = 지금 일정에 있는 방문 항목 수)
const msgPeriodChangeConfirm = (visitCount: number) =>
  `기간을 바꿀까요? 일정에 있는 장소 ${visitCount}개가 모두 일정에서 빠져요. ` +
  '장소는 후보에 남고 메모는 삭제되며, 고정 설정은 풀려요. 후보 탭에서 다시 일정에 넣어 주세요.';

export interface PeriodChangeModalProps {
  open: boolean;
  visitCount: number;
  changing: boolean; // [변경]을 누른 뒤 저장 중: '변경 중...' + 버튼 비활성
  onConfirm: () => void;
  onCancel: () => void;
}

export function PeriodChangeModal({ open, visitCount, changing, onConfirm, onCancel }: PeriodChangeModalProps) {
  return (
    <ConfirmDialog
      open={open}
      message={msgPeriodChangeConfirm(visitCount)}
      confirmLabel="변경"
      confirmLoading={changing}
      confirmLoadingText="변경 중..."
      onConfirm={onConfirm}
      onCancel={onCancel}
    />
  );
}
