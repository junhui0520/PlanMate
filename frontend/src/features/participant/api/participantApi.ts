/*
 * 초대·참여자 서버 호출 (COL-01~03, contracts/participant.yaml). 모든 호출은 shared/api/client.ts를 거친다.
 * 초대 토큰은 API 주소에 넣지 않고 요청 본문으로만 보낸다(토큰이 들어가는 주소는 화면 /invite/{토큰} 하나뿐).
 * 토큰·초대 링크는 로그·콘솔에 남기지 않는다.
 */
import { api } from '../../../shared/api/client';

export type TripRole = 'OWNER' | 'EDITOR' | 'VIEWER';

/** COL-01-01 초대 링크 (소유자에게만). 기본 역할은 항상 조회 참여자 */
export interface InviteLink {
  inviteId: number;
  inviteUrl: string | null; // 화면 주소 + /invite/{토큰}. 서버가 풀지 못하면(다른 키로 만든 링크) null → [링크 폐기]만
  expiresAt: string; // "2026-12-11T14:05:00"
  expired: boolean; // true면 [초대 링크 만들기]를 보여 준다
}

/** COL-02-01 초대받은 여행 정보. 로그인 전에는 tripTitle만 채워진다 */
export interface InviteInfo {
  tripTitle: string;
  cityName: string | null;
  ownerNickname: string | null;
  role: 'VIEWER' | null;
  joined: boolean; // 이미 참여 중
  tripId: number | null; // 이미 참여 중이면 여행 ID
}

/** COL-02-02 참여 결과 */
export interface InviteJoinResult {
  tripId: number;
  joined: boolean; // 이번에 새로 참여했으면 true
}

/** COL-03-01 참여자 한 명 */
export interface ParticipantItem {
  memberId: number;
  nickname: string;
  displayName: string; // 같은 닉네임이 있을 때만 "지은 (2)"
  role: TripRole;
  me: boolean;
}

/** COL-03-01 참여자 목록 (소유자 → 편집 → 조회, 같은 역할 안에서는 참여 순) */
export interface ParticipantList {
  count: number;
  participants: ParticipantItem[];
}

/** COL-01-01 지금 링크 (소유자). 없으면 null */
export function fetchInviteLink(tripId: number): Promise<InviteLink | null> {
  return api.get<InviteLink | null>(`/api/trips/${tripId}/invite`);
}

/** COL-01-01 링크 만들기 (유효한 링크가 있으면 그 링크를 돌려준다) */
export function issueInviteLink(tripId: number): Promise<InviteLink> {
  return api.post<InviteLink>(`/api/trips/${tripId}/invite`);
}

/** COL-01-02 링크 폐기 */
export function revokeInviteLink(tripId: number, inviteId: number): Promise<void> {
  return api.delete<void>(`/api/trips/${tripId}/invite/${inviteId}`);
}

/** COL-02-01 초대 정보 (비회원도) */
export function previewInvite(token: string): Promise<InviteInfo> {
  return api.post<InviteInfo>('/api/invites/preview', { token });
}

/** COL-02-02 여행 참여 (로그인 필요) */
export function joinInvite(token: string): Promise<InviteJoinResult> {
  return api.post<InviteJoinResult>('/api/invites/join', { token });
}

/** COL-03-01 참여자 목록 */
export function fetchParticipants(tripId: number): Promise<ParticipantList> {
  return api.get<ParticipantList>(`/api/trips/${tripId}/participants`);
}

/** COL-03-02 역할 변경 (소유자, 편집 ↔ 조회) → 바뀐 참여자 목록 */
export function changeParticipantRole(
  tripId: number,
  memberId: number,
  role: Exclude<TripRole, 'OWNER'>,
): Promise<ParticipantList> {
  return api.patch<ParticipantList>(`/api/trips/${tripId}/participants/${memberId}/role`, { role });
}

/** COL-04-02 내보내기 (소유자) → 바뀐 참여자 목록 */
export function kickParticipant(tripId: number, memberId: number): Promise<ParticipantList> {
  return api.delete<ParticipantList>(`/api/trips/${tripId}/participants/${memberId}`);
}

/** COL-04-01 여행 나가기 (편집·조회 참여자 본인) */
export function leaveTrip(tripId: number): Promise<void> {
  return api.delete<void>(`/api/trips/${tripId}/participants/me`);
}

/** COL-05 지금 대기 중인 소유권 이전 요청 (요청자·대상자에게만) */
export interface OwnershipTransfer {
  requestId: number;
  fromMemberId: number | null;
  fromNickname: string | null; // A-14 "지은 → 나"
  toMemberId: number | null;
  toNickname: string | null; // A-13 "대상 민수"
  expiresAt: string; // "2026-12-07T14:05:00" (요청 + 48시간)
  direction: 'SENT' | 'RECEIVED'; // SENT = 내가 보냄(A-13 [취소]), RECEIVED = 내가 받음(A-14 [거절] [수락])
}

/** 지금 대기 요청. 없거나 내 요청이 아니면 null */
export function fetchOwnershipTransfer(tripId: number): Promise<OwnershipTransfer | null> {
  return api.get<OwnershipTransfer | null>(`/api/trips/${tripId}/ownership-transfer`);
}

/** COL-05-01 소유권 이전 요청 (소유자, 대상은 지금 편집 참여자) */
export function requestOwnershipTransfer(tripId: number, targetMemberId: number): Promise<OwnershipTransfer> {
  return api.post<OwnershipTransfer>(`/api/trips/${tripId}/ownership-transfer`, { targetMemberId });
}

/** COL-05-02 수락 (요청 대상자) */
export function acceptOwnershipTransfer(requestId: number): Promise<void> {
  return api.post<void>(`/api/ownership-transfers/${requestId}/accept`);
}

/** COL-05-03 거절 (요청 대상자) */
export function rejectOwnershipTransfer(requestId: number): Promise<void> {
  return api.post<void>(`/api/ownership-transfers/${requestId}/reject`);
}

/** COL-05-03 요청 취소 (요청한 소유자, ACC-06-01 [요청 취소]도 같음) */
export function cancelOwnershipTransfer(requestId: number): Promise<void> {
  return api.post<void>(`/api/ownership-transfers/${requestId}/cancel`);
}

/** 역할 이름 (COL-03-01 "소유자/편집/조회") */
export const ROLE_LABELS: Readonly<Record<TripRole, string>> = {
  OWNER: '소유자',
  EDITOR: '편집',
  VIEWER: '조회',
};
