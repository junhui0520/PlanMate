/*
 * 내 정보 서버 호출 (contracts/member.yaml). 모든 호출은 shared/api/client.ts를 거친다.
 * ACC-05-01 닉네임·프로필 사진, ACC-05-02 집 주소. 이메일·사진 주소·집 주소 값은 로그·콘솔에 남기지 않는다.
 */
import { api } from '../../../shared/api/client';
import type { RestrictionReason } from '../../admin/api/adminApi';
import type { MemberProvider } from '../../auth/api/authApi';

/** ACC-05-01 내 정보 (MyInfoResponse). 이메일은 이메일 가입 회원만, 소셜 회원은 null. 사진이 없으면 null */
export interface MyInfo {
  nickname: string;
  profileImageUrl: string | null; // "/api/members/me/profile-image?v=..." (12/07 DB 저장). <img src>에는 toImageSrc
  provider: MemberProvider;
  email: string | null;
}

/** ACC-05-01 닉네임 수정값 (ProfileUpdateRequest) */
export interface ProfileUpdateRequest {
  nickname: string;
}

/** ACC-05-01 내 정보 */
export function fetchMyInfo(): Promise<MyInfo> {
  return api.get<MyInfo>('/api/members/me');
}

/** ACC-05-01 닉네임 수정. 저장된 최신 내 정보를 돌려준다(서버 message는 비어 있음) */
export function updateProfile(request: ProfileUpdateRequest): Promise<MyInfo> {
  return api.patch<MyInfo>('/api/members/me/profile', request);
}

/**
 * ACC-05-01 프로필 사진 올리기·바꾸기: PUT /api/members/me/profile-image (multipart, 파일 칸 image).
 * 서버 DB에 저장하고 새 주소(?v=가 바뀜)가 담긴 최신 내 정보를 돌려준다. 성공 문구 없음
 */
export function uploadProfileImage(file: File): Promise<MyInfo> {
  const form = new FormData();
  form.append('image', file);
  return api.put<MyInfo>('/api/members/me/profile-image', form);
}

/** ACC-05-02 집 주소 (HomeAddressResponse). 나머지 주소가 없으면 null */
export interface HomeAddress {
  zipCode: string;
  address: string;
  addressDetail: string | null;
}

/** ACC-05-02 집 주소 입력 (HomeAddressRequest). 내 정보 PUT과 가입(homeAddress)이 같이 쓴다 */
export interface HomeAddressRequest {
  zipCode: string;
  address: string;
  addressDetail: string | null;
}

/** 화면 입력칸 값 (나머지 주소는 빈 문자열로 들고 있다) */
export interface HomeAddressFormValue {
  zipCode: string;
  address: string;
  addressDetail: string;
}

export const EMPTY_HOME_ADDRESS: HomeAddressFormValue = { zipCode: '', address: '', addressDetail: '' };

/** 서버 값 → 입력칸 값 (없으면 빈 칸) */
export function toHomeAddressFormValue(value: HomeAddress | null): HomeAddressFormValue {
  if (!value) return EMPTY_HOME_ADDRESS;
  return { zipCode: value.zipCode, address: value.address, addressDetail: value.addressDetail ?? '' };
}

/** 입력칸 값 → 요청 본문. ACC-05-02 나머지 주소는 앞뒤 공백을 지우고 비면 null */
export function toHomeAddressRequest(value: HomeAddressFormValue): HomeAddressRequest {
  const detail = value.addressDetail.trim();
  return { zipCode: value.zipCode, address: value.address, addressDetail: detail === '' ? null : detail };
}

/** ACC-05-02 우편번호·기본 주소가 모두 있는지 (필수 판정) */
export function hasHomeAddress(value: HomeAddressFormValue): boolean {
  return value.zipCode.trim() !== '' && value.address.trim() !== '';
}

/** ACC-05-02 내 집 주소. 없으면(옛 회원) null */
export function fetchHomeAddress(): Promise<HomeAddress | null> {
  return api.get<HomeAddress | null>('/api/members/me/home-address');
}

/** ACC-05-02 집 주소 등록·수정(삭제 없음). 저장한 값을 돌려준다 */
export function saveHomeAddress(request: HomeAddressRequest): Promise<HomeAddress> {
  return api.put<HomeAddress>('/api/members/me/home-address', request);
}

// ===== ACC-06-01·03 회원 탈퇴 =====

/** '이전 대기 중' 카드의 요청 ([요청 취소] = participantApi.cancelOwnershipTransfer(requestId)) */
export interface WithdrawalPendingTransfer {
  requestId: number;
  toNickname: string | null;
  expiresAt: string;
}

/** 내가 소유한 여행 한 개 (A-09 카드) */
export interface WithdrawalTrip {
  tripId: number;
  title: string;
  status: 'ACTIVE' | 'TRASHED'; // 활성 / 휴지통
  participantCount: number; // 나를 뺀 여행 참여자 수. 0이면 "여행 참여자 없음"
  pendingTransfer: WithdrawalPendingTransfer | null;
}

/** ACC-06-01 탈퇴 영향 (활성 먼저, 그다음 휴지통) */
export interface WithdrawalImpact {
  trips: WithdrawalTrip[];
}

/** ACC-06-01 내가 소유한 여행과 처리 상태: GET /api/members/me/withdrawal */
export function getWithdrawalImpact(): Promise<WithdrawalImpact> {
  return api.get<WithdrawalImpact>('/api/members/me/withdrawal');
}

/**
 * ACC-06-03 탈퇴 확정: POST /api/members/me/withdrawal.
 * 성공하면 서버가 이 기기를 포함한 모든 로그인을 끝낸다(화면은 로그인 상태를 비우고 메인으로).
 */
export function withdraw(confirmText: string, deleteTripIds: number[]): Promise<void> {
  return api.post<void>('/api/members/me/withdrawal', { confirmText, deleteTripIds });
}

// ===== ADM-01-04 커뮤니티 이용 제한 안내 띠

/** 내 지금 커뮤니티 이용 제한 (MyRestrictionResponse). 관리자 메모는 오지 않는다 */
export interface MyRestriction {
  restrictionId: number; // [1:1 문의하기]로 넘길 제한 ID
  reasonCode: RestrictionReason;
  startsAt: string; // 서버 시각 = KST
  endsAt: string | null;
}

/** ADM-01-04 내 지금 이용 제한, 없으면 null: GET /api/members/me/restriction (로그인했을 때만 부른다) */
export function getMyRestriction(): Promise<MyRestriction | null> {
  return api.get<MyRestriction | null>('/api/members/me/restriction');
}
