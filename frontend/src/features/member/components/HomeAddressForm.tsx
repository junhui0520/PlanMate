/*
 * ACC-05-02 집 주소 입력 묶음. 가입(A-02, ACC-01-04)·소셜 가입(A-03, ACC-03-02)·내 정보(A-06·07)가 같이 쓴다.
 * - 우편번호(읽기 전용) + [주소 검색] / 기본 주소(읽기 전용) / 나머지 주소(선택, 200자)
 * - [주소 검색]은 카카오 우편번호 서비스 팝업 창. 고르면 우편번호·기본 주소를 채우고 나머지 주소를 비운 뒤 그 칸으로 포커스(Figma A-07)
 * - 값은 부르는 화면이 들고 있다(제어형). 주소 값은 로그·콘솔에 남기지 않는다.
 */
import { useEffect, useId, useRef } from 'react';
import type { FocusEvent, ReactNode } from 'react';
import { Button } from '../../../shared/components/Button';
import { Input } from '../../../shared/components/Input';
import { useToast } from '../../../shared/hooks/useToast';
import type { HomeAddressFormValue } from '../api/memberApi';
import './HomeAddressForm.css';

const MSG_POSTCODE_FAILED = '주소 검색을 열지 못했어요. 잠시 후 다시 시도해 주세요.'; // C 출발 안내와 같은 문구
const DETAIL_PLACEHOLDER = '나머지 주소 (선택 입력 가능)'; // Figma A-02·03·06·07
// 나머지 주소 최대 글자 수 (MEMBER.ADDRESS_DETAIL 200자, contracts/member.yaml)
const DETAIL_MAX_CHARS = 200;

export interface HomeAddressFormProps {
  value: HomeAddressFormValue;
  onChange: (next: HomeAddressFormValue) => void;
  label: string;
  requiredMark?: boolean; // 칸 이름 옆 빨간 * (가입 화면)
  hint?: string; // 안내 문구 (묶음 아래)
  error?: string; // 묶음 아래 오류 한 줄
  disabled?: boolean;
  editable?: boolean; // false면 [주소 검색]을 숨기고 세 칸 모두 읽기 전용 (내 정보 보기 상태). 기본 true
  onBlur?: () => void; // 포커스가 묶음 밖의 다른 요소로 옮겨 갈 때 (가입 화면 빈 칸 경고)
  layout?: 'stack' | 'row'; // stack: 칸 이름이 위(가입), row: 칸 이름이 왼쪽(내 정보 A-06·07)
  zipPlaceholder?: string; // 화면마다 Figma 글자 (내 정보는 비움)
  addressPlaceholder?: string;
  actions?: ReactNode; // 안내 문구 아래 오른쪽 끝 버튼 (내 정보 [수정]·[취소][저장])
}

export function HomeAddressForm({
  value,
  onChange,
  label,
  requiredMark = false,
  hint,
  error,
  disabled = false,
  editable = true,
  onBlur,
  layout = 'stack',
  zipPlaceholder,
  addressPlaceholder,
  actions,
}: HomeAddressFormProps) {
  const toast = useToast();
  const baseId = useId();
  const labelId = `${baseId}-label`;
  const errorId = `${baseId}-error`;
  const hintId = `${baseId}-hint`;
  const detailRef = useRef<HTMLInputElement>(null);
  // 팝업에서 고른 값은 최신 onChange로 넘긴다 (팝업을 연 뒤 화면이 다시 그려져도)
  const onChangeRef = useRef(onChange);
  useEffect(() => {
    onChangeRef.current = onChange;
  }, [onChange]);

  // 처음 그릴 때 우편번호 스크립트를 미리 불러 둔다 (누를 때 바로 open()해야 팝업이 막히지 않음). 실패는 누를 때 안내
  useEffect(() => {
    loadKakaoPostcode().catch(() => undefined);
  }, []);

  const openPostcode = (Postcode: KakaoPostcodeConstructor) => {
    new Postcode({
      oncomplete: (data) => {
        // 사용자가 고른 주소 종류(도로명 R / 지번 J)대로. 비어 있으면 기본 주소 (C 출발 안내와 같음)
        const picked = data.userSelectedType === 'J' ? data.jibunAddress : data.roadAddress;
        onChangeRef.current({ zipCode: data.zonecode, address: picked || data.address, addressDetail: '' });
        detailRef.current?.focus();
      },
    }).open();
  };

  // [주소 검색]: 불러와 있으면 바로 열고, 아직이면 불러온 뒤 연다(이때 팝업이 막히면 다시 누르면 열림)
  const handleSearch = () => {
    const loaded = currentPostcode();
    if (loaded) {
      openPostcode(loaded);
      return;
    }
    loadKakaoPostcode().then(openPostcode, () => {
      toast.show({ message: MSG_POSTCODE_FAILED, type: 'error' });
    });
  };

  // 묶음 밖의 다른 요소로 포커스가 옮겨 갈 때만. 팝업 창으로 나갈 때(relatedTarget 없음)는 부르지 않는다
  const handleBlur = (event: FocusEvent<HTMLDivElement>) => {
    const next = event.relatedTarget;
    if (next instanceof Node && !event.currentTarget.contains(next)) onBlur?.();
  };

  const classes = [
    'pm-home-address',
    `pm-home-address--${layout}`,
    error ? 'pm-home-address--error' : null,
  ]
    .filter(Boolean)
    .join(' ');
  const describedBy = [error ? errorId : null, hint ? hintId : null].filter(Boolean).join(' ') || undefined;

  return (
    <div
      className={classes}
      role="group"
      aria-labelledby={labelId}
      aria-describedby={describedBy}
      aria-invalid={error ? true : undefined}
      onBlur={handleBlur}
    >
      <span id={labelId} className="pm-field__label pm-home-address__label">
        {label}
        {requiredMark && (
          <span className="pm-field__required" aria-hidden="true">
            *
          </span>
        )}
      </span>
      <div className="pm-home-address__body">
        <div className="pm-home-address__zip-row">
          <Input
            value={value.zipCode}
            onValueChange={() => undefined}
            readOnly
            className="pm-home-address__readonly"
            placeholder={editable ? zipPlaceholder : undefined}
            aria-label="우편번호"
            aria-required={requiredMark || undefined}
            disabled={disabled}
          />
          {editable && (
            <Button variant="secondary" onClick={handleSearch} disabled={disabled}>
              주소 검색
            </Button>
          )}
        </div>
        <Input
          value={value.address}
          onValueChange={() => undefined}
          readOnly
          className="pm-home-address__readonly"
          placeholder={editable ? addressPlaceholder : undefined}
          aria-label="기본 주소"
          aria-required={requiredMark || undefined}
          disabled={disabled}
        />
        <Input
          ref={detailRef}
          value={value.addressDetail}
          onValueChange={(addressDetail) => onChange({ ...value, addressDetail })}
          readOnly={!editable}
          className={editable ? undefined : 'pm-home-address__readonly'}
          placeholder={editable ? DETAIL_PLACEHOLDER : undefined}
          maxChars={DETAIL_MAX_CHARS}
          aria-label="나머지 주소"
          disabled={disabled}
        />
        {error && (
          <p id={errorId} className="pm-field__error">
            {error}
          </p>
        )}
        {hint && (
          <p id={hintId} className="pm-field__hint">
            {hint}
          </p>
        )}
        {actions && <div className="pm-home-address__actions">{actions}</div>}
      </div>
    </div>
  );
}

// ===== 카카오 우편번호 서비스 (키 필요 없음, 공식 가이드 postcode.map.kakao.com/guide) =====
// TODO(공통): C PersonalTransferForm과 같은 코드 — 나중에 shared로 합치기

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

type KakaoPostcodeConstructor = new (options: { oncomplete: (data: KakaoPostcodeData) => void }) => KakaoPostcodeInstance;

// window.kakao는 지도 SDK 타입으로 이미 선언돼 있어서(place/hooks/useMapScript) 여기서는 따로 읽는다
function currentPostcode(): KakaoPostcodeConstructor | undefined {
  return (window as unknown as { kakao?: { Postcode?: KakaoPostcodeConstructor } }).kakao?.Postcode;
}

let postcodeLoading: Promise<KakaoPostcodeConstructor> | null = null;

// window.kakao.Postcode가 이미 있으면(C 화면에서 불러옴 등) 다시 넣지 않는다
function loadKakaoPostcode(): Promise<KakaoPostcodeConstructor> {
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
