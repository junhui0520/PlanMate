/*
 * 관리자 회원 조회·이용 제한·신고 검토 서버 호출 (ADM-01-01~04, ADM-02-01~04, ACC-07-03 본인 재확인, contracts/admin.yaml).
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

// ===== ADM-02-01~04 신고 검토 (contracts/admin.yaml)

export type ReportTargetType = 'POST' | 'COMMENT';
export type ReportReason = 'SPAM' | 'ABUSE' | 'PRIVACY' | 'NICKNAME' | 'ETC';
export type ReportStatus = 'RECEIVED' | 'DONE';
export type ReportDecision = 'HIDE' | 'DELETE' | 'DISMISS' | 'GONE' | 'UNHIDE';

/** 신고 사유 이름 (D 신고 창 PUB-09-01과 같은 말, '기타(직접 입력)'의 괄호는 뺌) */
export const REPORT_REASONS: readonly ReportReason[] = ['SPAM', 'ABUSE', 'PRIVACY', 'NICKNAME', 'ETC'];
export const REPORT_REASON_LABELS: Readonly<Record<ReportReason, string>> = {
  SPAM: '스팸·광고',
  ABUSE: '욕설·괴롭힘',
  PRIVACY: '개인정보 노출',
  NICKNAME: '부적절한 닉네임',
  ETC: '기타',
};
/** 신고 대상 이름 (Figma A-22·23 "공개 게시물"·"공개 댓글") */
export const REPORT_TARGET_TYPES: readonly ReportTargetType[] = ['POST', 'COMMENT'];
export const TARGET_LABELS: Readonly<Record<ReportTargetType, string>> = { POST: '공개 게시물', COMMENT: '공개 댓글' };
/** 처리 결과 이름 (Figma A-23 선택 버튼·A-24 "결과: 게시물 관리자 비공개") */
export const DECISION_LABELS: Readonly<Record<ReportDecision, string>> = {
  HIDE: '게시물 관리자 비공개',
  DELETE: '댓글 삭제',
  DISMISS: '기각',
  GONE: '대상 없음으로 종료',
  UNHIDE: '관리자 비공개 해제',
};
/** 처리·해제 사유 5~500자 (앞뒤 공백을 지운 뒤, A-P21·A-P22) */
export const REPORT_REASON_MIN = 5;
export const REPORT_REASON_MAX = 500;

/** ADM-02-01 신고 목록 한 줄 (신고자 정보 없음) */
export interface ReportListItem {
  reportId: number;
  targetType: ReportTargetType;
  targetDeleted: boolean; // 대상이 지워졌으면 "삭제된 대상"
  reason: ReportReason;
  status: ReportStatus;
  createdAt: string; // 접수 시각
}

/** 게시물 지금 내용 (관리자용, 공개 여부와 관계없이) */
export interface ReportPostPreview {
  postId: number;
  title: string;
  intro: string | null;
  imageUrl: string | null; // toImageSrc로 바꿔 쓴다
  authorId: number | null;
  authorNickname: string; // 탈퇴면 "탈퇴한 회원"
  isPublic: boolean; // 소유자가 정한 공개 여부
  adminHidden: boolean;
  updatedAt: string | null; // 처리 요청의 expectedUpdatedAt으로 그대로 보낸다
}

/** 댓글 지금 내용 */
export interface ReportCommentPreview {
  commentId: number;
  content: string;
  postId: number;
  postTitle: string | null;
  authorId: number | null;
  authorNickname: string;
  createdAt: string;
  edited: boolean; // "(수정됨)"
}

/** ADM-02-02 신고 상세 (ReportDetailResponse 그대로) */
export interface ReportDetail {
  reportId: number;
  targetType: ReportTargetType;
  reason: ReportReason;
  detail: string | null; // 기타일 때만
  status: ReportStatus;
  createdAt: string;
  reporter: { memberId: number | null; nickname: string }; // memberId 없으면 "회원 ID -"
  targetDeleted: boolean;
  changedAfterReport: boolean;
  post: ReportPostPreview | null;
  comment: ReportCommentPreview | null;
  action: { decision: ReportDecision; reason: string | null; adminNickname: string | null; at: string } | null;
  unhide: { reason: string | null; adminNickname: string | null; at: string } | null;
  canUnhide: boolean;
}

export interface ReportSearch {
  status: ReportStatus;
  targetType?: ReportTargetType;
  reason?: ReportReason;
  page: number; // 0부터
}

export interface ReportProcessInput {
  decision: Exclude<ReportDecision, 'UNHIDE'>;
  reason: string;
  expectedUpdatedAt: string | null; // 게시물 신고일 때 상세의 post.updatedAt 그대로
}

/** ADM-02-01 신고 목록: GET /api/admin/reports */
export function getAdminReports(search: ReportSearch): Promise<PageResponse<ReportListItem>> {
  return api.get<PageResponse<ReportListItem>>('/api/admin/reports', {
    status: search.status,
    targetType: search.targetType,
    reason: search.reason,
    page: search.page,
  });
}

/** ADM-02-02 신고 상세: GET /api/admin/reports/{reportId} */
export function getAdminReport(reportId: number): Promise<ReportDetail> {
  return api.get<ReportDetail>(`/api/admin/reports/${reportId}`);
}

/** ADM-02-03 신고 처리 (본인 재확인 필요): POST /api/admin/reports/{reportId}/process */
export function processReport(reportId: number, input: ReportProcessInput): Promise<null> {
  return api.post<null>(`/api/admin/reports/${reportId}/process`, input);
}

/** ADM-02-04 게시물 관리자 비공개 해제 (본인 재확인 필요): POST /api/admin/posts/{postId}/unhide */
export function unhidePost(postId: number, reason: string): Promise<null> {
  return api.post<null>(`/api/admin/posts/${postId}/unhide`, { reason });
}
