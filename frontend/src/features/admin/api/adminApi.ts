/*
 * 관리자 회원 조회·이용 제한 서버 호출 (ADM-01-01~04, ACC-07-03 본인 재확인, contracts/admin.yaml).
 * 모든 호출은 shared/api/client.ts를 거친다. 검색어(이메일일 수 있음)·마스킹 이메일·비밀번호는 로그·콘솔에 남기지 않는다.
 */
import { api } from '../../../shared/api/client';
import type { PageResponse } from '../../../shared/api/client';
import type { PublicDay } from '../../community/api/communityApi';
import type { TripRole } from '../../participant/api/participantApi';

export type MemberProvider = 'EMAIL' | 'KAKAO' | 'NAVER' | 'GOOGLE';
export type RestrictionFilter = 'ALL' | 'RESTRICTED' | 'NORMAL';
export type RestrictionReason =
  | 'SPAM'
  | 'IMPERSONATION'
  | 'ABUSE'
  | 'PRIVACY'
  | 'NICKNAME'
  | 'OBSCENE'
  | 'DISRUPTION'
  | 'ETC';
export type ShareStatus = 'NONE' | 'PUBLIC' | 'PRIVATE' | 'ADMIN_HIDDEN';

/** 가입 유형 이름 (Figma A-18 칩, Apple은 제외) */
export const PROVIDER_LABELS: Readonly<Record<MemberProvider, string>> = {
  EMAIL: '이메일',
  KAKAO: '카카오',
  NAVER: '네이버',
  GOOGLE: '구글',
};

/** 이용 제한 사유 이름 (ADM-01-02 사유 8가지) */
export const REASON_LABELS: Readonly<Record<RestrictionReason, string>> = {
  SPAM: '스팸·광고',
  IMPERSONATION: '사칭',
  ABUSE: '욕설·괴롭힘',
  PRIVACY: '개인정보 무단 게시',
  NICKNAME: '부적절한 닉네임',
  OBSCENE: '음란·불쾌한 내용',
  DISRUPTION: '서비스 방해',
  ETC: '기타',
};

/** 여행 공개 상태 이름 (12/6 결정) */
export const SHARE_LABELS: Readonly<Record<ShareStatus, string>> = {
  PUBLIC: '공개',
  NONE: '비공개',
  PRIVATE: '비공개',
  ADMIN_HIDDEN: '관리자 비공개',
};

/** ADM-01-01 회원 목록 한 줄 (이메일 칸 없음) */
export interface AdminMember {
  memberId: number;
  nickname: string;
  provider: MemberProvider;
  joinedAt: string;
  restricted: boolean; // 지금 커뮤니티 이용 제한 중
}

/** ADM-01-04 조치 이력 한 줄 */
export interface ActionLog {
  at: string;
  action: 'RESTRICT' | 'REVOKE'; // 이용 제한 / 관리자 해제
  reasonCode: RestrictionReason | null;
  adminNote: string | null; // 이용 제한 줄만
  revokeReason: string | null; // 관리자 해제 줄만
  startsAt: string | null; // 관리자 해제 줄은 null → "-"
  endsAt: string | null;
  adminNickname: string | null; // 지워진 관리자면 null → "-"
}

/** 회원이 참여한 여행 한 줄 */
export interface AdminMemberTrip {
  tripId: number;
  title: string | null;
  role: TripRole;
  status: 'ACTIVE' | 'TRASHED';
  shareStatus: ShareStatus;
  startDate: string;
  endDate: string;
}

/** ADM-01-01·04 회원 상세 */
export interface AdminMemberDetail {
  memberId: number;
  nickname: string;
  provider: MemberProvider;
  maskedEmail: string | null; // 없으면 "-"
  joinedAt: string;
  restriction: {
    restricted: boolean;
    current: { restrictionId: number; reasonCode: RestrictionReason; startsAt: string; endsAt: string | null } | null;
  };
  actions: ActionLog[];
  trips: AdminMemberTrip[];
}

/** 회원이 참여한 여행의 일정 (조회만) */
export interface AdminTripSchedule {
  tripId: number;
  title: string | null;
  mapProvider: 'KAKAO' | 'GOOGLE';
  days: PublicDay[];
}

export interface AdminMemberSearch {
  keyword?: string;
  provider?: MemberProvider;
  restriction: RestrictionFilter;
  page: number; // 0부터
}

/** ADM-01-01 회원 목록: GET /api/admin/members */
export function searchAdminMembers(search: AdminMemberSearch): Promise<PageResponse<AdminMember>> {
  return api.get<PageResponse<AdminMember>>('/api/admin/members', {
    keyword: search.keyword,
    provider: search.provider,
    restriction: search.restriction,
    page: search.page,
  });
}

/** ADM-01-01·04 회원 상세 (열 때마다 서버가 열람 기록을 남김): GET /api/admin/members/{memberId} */
export function getAdminMemberDetail(memberId: number): Promise<AdminMemberDetail> {
  return api.get<AdminMemberDetail>(`/api/admin/members/${memberId}`);
}

/** ADM-01-01 여행 일정 (조회만): GET /api/admin/members/{memberId}/trips/{tripId}/schedule */
export function getAdminTripSchedule(memberId: number, tripId: number): Promise<AdminTripSchedule> {
  return api.get<AdminTripSchedule>(`/api/admin/members/${memberId}/trips/${tripId}/schedule`);
}

// ===== ADM-01-02·03 이용 제한 설정·해제, ACC-07-03 본인 재확인

/** 이용 제한 사유 순서 (Figma A-20 칩 순서. '기타'는 따로 쓰는 칸 없이 ETC만, 설명은 관리자 메모) */
export const RESTRICTION_REASONS: readonly RestrictionReason[] = [
  'SPAM',
  'IMPERSONATION',
  'ABUSE',
  'PRIVACY',
  'NICKNAME',
  'OBSCENE',
  'DISRUPTION',
  'ETC',
];
/** 제한 기간 1/3/7/30일 (A-P20) */
export const RESTRICTION_DAYS = [1, 3, 7, 30] as const;
export type RestrictionDays = (typeof RESTRICTION_DAYS)[number];
/** 관리자 메모 10~1,000자, 해제 사유 5~500자 (앞뒤 공백을 지운 뒤, A-P20) */
export const ADMIN_NOTE_MIN = 10;
export const ADMIN_NOTE_MAX = 1000;
export const REVOKE_REASON_MIN = 5;
export const REVOKE_REASON_MAX = 500;
/** 재확인 비밀번호 최대 길이 (서버와 같음) */
export const REAUTH_PASSWORD_MAX = 64;
/** 5분 안의 본인 재확인이 없을 때 조치 API가 보내는 코드 (ACC-07-03) */
export const ADMIN_REAUTH_REQUIRED = 'ADMIN_REAUTH_REQUIRED';

export interface RestrictionInput {
  reasonCode: RestrictionReason;
  adminNote: string;
  days: RestrictionDays;
}

/** ACC-07-03 본인 재확인: POST /api/admin/reauth (성공하면 5분 동안 운영 조치 가능) */
export function reauthAdmin(password: string): Promise<null> {
  return api.post<null>('/api/admin/reauth', { password });
}

/** ADM-01-02 이용 제한 설정: POST /api/admin/members/{memberId}/restrictions */
export function restrictMember(memberId: number, input: RestrictionInput): Promise<null> {
  return api.post<null>(`/api/admin/members/${memberId}/restrictions`, input);
}

/** ADM-01-03 이용 제한 해제: POST /api/admin/members/{memberId}/restrictions/{restrictionId}/revoke */
export function revokeRestriction(memberId: number, restrictionId: number, revokeReason: string): Promise<null> {
  return api.post<null>(`/api/admin/members/${memberId}/restrictions/${restrictionId}/revoke`, { revokeReason });
}
