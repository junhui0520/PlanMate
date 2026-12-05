/*
 * 여행 설정 창 [참여자 관리] 내용 (A-13 소유자 · A-14 편집·조회 참여자). B의 TripEditModal이 이 부품 하나를 넣는다.
 * - 소유자: 초대 링크(COL-01-01·02) + 참여자 목록(COL-03-01, 역할 변경 COL-03-02·내보내기 COL-04-02 포함)
 * - 편집·조회 참여자: 참여자 목록만 (역할 칩)
 * 소유권 이전 요청 카드(COL-05)는 3단계에서 붙인다.
 */
import type { TripRole } from '../api/participantApi';
import { InviteLinkBox } from './InviteLinkBox';
import { ParticipantList } from './ParticipantList';
import './ParticipantPanel.css';

export interface ParticipantPanelProps {
  tripId: number;
  myRole: TripRole; // 화면 표시용. 실제 권한은 서버가 다시 확인한다
}

export function ParticipantPanel({ tripId, myRole }: ParticipantPanelProps) {
  return (
    <div className="participant-panel">
      {myRole === 'OWNER' && (
        <section className="participant-panel__section">
          <h3 className="participant-panel__title">초대 링크</h3>
          <InviteLinkBox tripId={tripId} />
        </section>
      )}
      <section className="participant-panel__section">
        <ParticipantList tripId={tripId} />
      </section>
    </div>
  );
}
