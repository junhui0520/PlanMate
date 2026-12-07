/*
 * 여행 설정 창 [참여자 관리] 내용 (A-13 소유자 · A-14 편집·조회 참여자). B의 TripEditModal이 이 부품 하나를 넣는다.
 * - 소유자: 초대 링크(COL-01-01·02) + 참여자 목록(COL-03-01, 역할 변경 COL-03-02·내보내기 COL-04-02·이전 요청 COL-05-01)
 *   + 보낸 이전 요청 카드(A-13, 목록 아래)
 * - 편집·조회 참여자: 받은 이전 요청 카드(A-14, 목록 위) + 참여자 목록 (역할 칩)
 * 이전 요청 카드는 대기 중일 때만 보인다. 역할이 바뀌면(이전 수락 등) 목록을 다시 읽는다(key = 내 역할).
 */
import type { TripRole } from '../api/participantApi';
import { useOwnershipTransfer } from '../hooks/useOwnershipTransfer';
import { InviteLinkBox } from './InviteLinkBox';
import { OwnershipTransferCard } from './OwnershipTransferCard';
import { ParticipantList } from './ParticipantList';
import './ParticipantPanel.css';

export interface ParticipantPanelProps {
  tripId: number;
  myRole: TripRole; // 화면 표시용. 실제 권한은 서버가 다시 확인한다
}

export function ParticipantPanel({ tripId, myRole }: ParticipantPanelProps) {
  const { transfer, reload, clear } = useOwnershipTransfer(tripId);

  return (
    <div className="participant-panel">
      {transfer?.direction === 'RECEIVED' && (
        <section className="participant-panel__section">
          <OwnershipTransferCard transfer={transfer} onDone={clear} onFailed={reload} />
        </section>
      )}
      {myRole === 'OWNER' && (
        // 디자인2 A-13: 초대 링크는 연파랑 상자 안에 (이름도 상자 안)
        <section className="participant-panel__section participant-panel__section--invite">
          <h3 className="participant-panel__title">초대 링크</h3>
          <InviteLinkBox tripId={tripId} />
        </section>
      )}
      <section className="participant-panel__section">
        <ParticipantList key={myRole} tripId={tripId} onTransferChanged={reload} />
      </section>
      {transfer?.direction === 'SENT' && (
        <section className="participant-panel__section">
          <OwnershipTransferCard transfer={transfer} onDone={clear} onFailed={reload} />
        </section>
      )}
    </div>
  );
}
