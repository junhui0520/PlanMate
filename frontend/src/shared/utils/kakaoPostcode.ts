/*
 * 카카오 우편번호 서비스 스크립트 불러오기 (키 필요 없음, 공식 가이드 postcode.map.kakao.com/guide).
 * A 집 주소(ACC-05-02 HomeAddressForm)·C 나의 출발(RTE-04-01 PersonalTransferForm)이 같이 쓴다.
 */

const POSTCODE_SCRIPT_URL = 'https://t1.kakaocdn.net/mapjsapi/bundle/postcode/prod/postcode.v2.js';
const POSTCODE_SCRIPT_ID = 'pm-kakao-postcode';

/** oncomplete로 받는 값 중 쓰는 칸 (값이 없으면 빈 문자열) */
interface KakaoPostcodeData {
  zonecode: string; // 우편번호 5자리
  address: string; // 기본 주소
  roadAddress: string;
  jibunAddress: string;
  userSelectedType: 'R' | 'J';
}

interface KakaoPostcodeInstance {
  open(): void;
}

export type KakaoPostcodeConstructor = new (options: { oncomplete: (data: KakaoPostcodeData) => void }) => KakaoPostcodeInstance;

// window.kakao는 지도 SDK 타입으로 이미 선언돼 있어서(place/hooks/useMapScript) 여기서는 따로 읽는다
export function currentPostcode(): KakaoPostcodeConstructor | undefined {
  return (window as unknown as { kakao?: { Postcode?: KakaoPostcodeConstructor } }).kakao?.Postcode;
}

let postcodeLoading: Promise<KakaoPostcodeConstructor> | null = null;

// window.kakao.Postcode가 이미 있으면(다른 화면에서 불러옴 등) 다시 넣지 않는다
export function loadKakaoPostcode(): Promise<KakaoPostcodeConstructor> {
  const loaded = currentPostcode();
  if (loaded) return Promise.resolve(loaded);
  if (postcodeLoading) return postcodeLoading;
  postcodeLoading = new Promise<KakaoPostcodeConstructor>((resolve, reject) => {
    document.getElementById(POSTCODE_SCRIPT_ID)?.remove(); // 앞에서 실패한 스크립트는 지우고 다시
    const script = document.createElement('script');
    script.id = POSTCODE_SCRIPT_ID;
    script.src = POSTCODE_SCRIPT_URL;
    script.async = true;
    script.onload = () => {
      const Postcode = currentPostcode();
      if (Postcode) resolve(Postcode);
      else reject(new Error('KAKAO_POSTCODE_LOAD_FAILED'));
    };
    script.onerror = () => reject(new Error('KAKAO_POSTCODE_LOAD_FAILED'));
    document.head.appendChild(script);
  }).catch((error: unknown) => {
    postcodeLoading = null; // 다음에 다시 시도할 수 있게
    throw error;
  });
  return postcodeLoading;
}
