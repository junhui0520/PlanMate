/*
 * [여행 나가기] 버튼 (COL-04-01, 여행 설정 창 [일반] > 여행 나가기). B의 TripEditModal이 버튼 자리에 이 부품 하나를 넣는다.
 * - 편집·조회 참여자: 확인 창 "나가면 이 여행을 볼 수 없어요. 작성한 공동 내용은 남아요." → [나가기] → 내 여행 목록(/trips)
 * - 소유자: 버튼은 누를 수 있고, 서버를 부르지 않고 "소유자는 먼저 소유권을 이전하거나 여행을 삭제해 주세요." 안내
 *   (서버도 같은 코드 OWNER_CANNOT_LEAVE로 막는다, 12/5 결정)
 * 성공 안내는 없다. 실패하면 서버 문구 그대로.
 */
import { useState } from 'react';
import { useNavigate } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { useToast } from '../../../shared/hooks/useToast';
import { leaveTrip } from '../api/participantApi';
import type { TripRole } from '../api/participantApi';

// 안내 문구 (기능정의서 COL-04-01)
const MSG_LEAVE_CONFIRM = '나가면 이 여행을 볼 수 없어요. 작성한 공동 내용은 남아요.';
const MSG_OWNER_CANNOT_LEAVE = '소유자는 먼저 소유권을 이전하거나 여행을 삭제해 주세요.';
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';

export interface LeaveTripButtonProps {
  tripId: number;
  myRole: TripRole; // 여는 시점의 내 역할 (화면 판단용, 실제 권한은 서버가 다시 확인)
}

export function LeaveTripButton({ tripId, myRole }: LeaveTripButtonProps) {
  const navigate = useNavigate();
  const toast = useToast();
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [leaving, setLeaving] = useState(false);

  const open = () => {
    if (myRole === 'OWNER') {
      toast.show({ message: MSG_OWNER_CANNOT_LEAVE, type: 'error' });
      return;
    }
    setConfirmOpen(true);
  };

  // 확인 창 [나가기]: 성공하면 내 여행 목록으로
  const confirm = async () => {
    setLeaving(true);
    try {
      await leaveTrip(tripId);
      navigate('/trips', { replace: true });
    } catch (error) {
      setLeaving(false);
      setConfirmOpen(false);
      if (error instanceof ApiError && error.status === 401) return; // 로그인 화면으로 보내는 건 useAuth가 한다
      const message = error instanceof ApiError && error.status !== 0 && error.message ? error.message : MSG_REQUEST_FAILED;
      toast.show({ message, type: 'error' });
    }
  };

  return (
    <>
      <Button variant="secondary" onClick={open}>
        여행 나가기
      </Button>
      <ConfirmDialog
        open={confirmOpen}
        message={MSG_LEAVE_CONFIRM}
        confirmLabel="나가기"
        confirmLoading={leaving}
        onConfirm={() => void confirm()}
        onCancel={() => setConfirmOpen(false)}
      />
    </>
  );
}
