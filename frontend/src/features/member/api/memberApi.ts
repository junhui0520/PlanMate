/*
 * 내 정보 서버 호출 (contracts/member.yaml). 모든 호출은 shared/api/client.ts를 거친다.
 * 지금은 집 주소(ACC-05-02)만 있다. 집 주소는 본인만 보며, 값을 로그·콘솔에 남기지 않는다.
 */
import { api } from '../../../shared/api/client';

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
