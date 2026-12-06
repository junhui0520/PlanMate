/*
 * 나의 출발 안내 (RTE-04-01·04-02) + 카카오맵 길찾기 (RTE-05-01).
 * B 일정 화면 1일차 위에 넣는다: <PersonalTransferForm tripId={tripId} />
 * 본인 것만 서버에서 받는다. 다른 참여자 화면에도 이 부품이 있지만 각자 자기 정보만 보인다.
 *
 * 12/03 와이어프레임(B 하영)대로
 * - 카드: "나의 출발 안내" + "공항까지 가는 경로 확인하러 가기"(Figma 12/04) + [확인하기] -> 나의 출발 안내 창
 * - 창: 제목 "나의 출발 안내" + 닫기(X), "나에게만 보여요"
 *   출발 장소: 우편번호 + [주소 검색], 기본 주소(읽기 전용), 나머지 주소 (선택 입력 가능)
 *   "입력한 주소는 저장하지 않고 카카오맵으로만 넘겨요."
 *   출발 공항: 15곳 버튼(가나다순, "인천"처럼 짧은 이름), 하나만 고름
 *   [길찾기] 버튼 하나. [취소]·[저장] 없음
 * - 아무것도 저장하지 않는다(출발 장소·공항 모두). 창을 닫으면 다음에 다시 집 주소로 시작
 * - 출발 장소 처음 값 = 내 정보 집 주소(A, 가입 때 필수). 주소가 없는 옛 회원은 기본 주소 칸에 "출발 장소 미정"(회색)
 * - [길찾기]는 기능정의서대로 안내 창 "선택한 지도 서비스에 출발·도착 위치가 전달돼요." [열기] [취소]를 거쳐 새 탭으로 연다.
 *   카카오맵에 보이는 출발 이름은 주소가 아니라 "집"(서버)
 *
 * 확정 필요(기능정의서에 문구 없음): 카드·창의 와이어프레임 문구, 우편번호 서비스를 못 불러왔을 때 문구,
 *   안내를 불러오지 못했을 때(서버 문구 + [다시 시도])
 */
import { useCallback, useEffect, useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Input } from '../../../shared/components/Input';
import { Modal } from '../../../shared/components/Modal';
import { useToast } from '../../../shared/hooks/useToast';
import { PERSONAL_TRANSFER_TEXT, airportShortName, getPersonalTransfer } from '../api/routeApi';
import type { AirportCode, PersonalTransferInfo } from '../api/routeApi';
import { ExternalRouteButton } from './ExternalRouteButton';
import './PersonalTransferForm.css';

// 확정 필요 문구 (기능정의서에 없음)
const TEXT_POSTCODE_FAILED = '주소 검색을 열지 못했어요. 잠시 후 다시 시도해 주세요.';
const TEXT_LOAD_FAILED = '나의 출발 안내를 불러오지 못했어요.';
// 나머지 주소 최대 글자 수 (MEMBER.ADDRESS_DETAIL 200자와 같게)
const DETAIL_MAX_CHARS = 200;

type LoadState =
  | { status: 'loading' }
  | { status: 'error'; message: string }
  | { status: 'done'; info: PersonalTransferInfo };

export interface PersonalTransferFormProps {
  tripId: number;
}

export function PersonalTransferForm({ tripId }: PersonalTransferFormProps) {
  const [state, setState] = useState<LoadState>({ status: 'loading' });
  const [dialogOpen, setDialogOpen] = useState(false);

  // 처음 상태가 'loading'이라 여기서는 결과만 넣는다([다시 시도]는 retry가 'loading'으로 바꾼 뒤 부름)
  const load = useCallback(async () => {
    try {
      setState({ status: 'done', info: await getPersonalTransfer(tripId) });
    } catch (error) {
      const message = error instanceof ApiError && error.message ? error.message : TEXT_LOAD_FAILED;
      setState({ status: 'error', message });
    }
  }, [tripId]);

  useEffect(() => {
    void load();
  }, [load]);

  const retry = () => {
    setState({ status: 'loading' });
    void load();
  };

  if (state.status === 'loading') {
    return null; // 카드 자리를 잠깐 비워 둔다(시간표가 먼저 보이게)
  }
  if (state.status === 'error') {
    return (
      <section className="personal-transfer" aria-label={PERSONAL_TRANSFER_TEXT.title}>
        <p className="personal-transfer__error">{state.message}</p>
        <Button variant="text" onClick={retry}>
          다시 시도
        </Button>
      </section>
    );
  }

  return (
    <section className="personal-transfer" aria-label={PERSONAL_TRANSFER_TEXT.title}>
      <div className="personal-transfer__text">
        <h3 className="personal-transfer__title">{PERSONAL_TRANSFER_TEXT.title}</h3>
        <p className="personal-transfer__guide">{PERSONAL_TRANSFER_TEXT.cardGuide}</p>
      </div>
      <Button variant="text" className="personal-transfer__open" onClick={() => setDialogOpen(true)}>
        {PERSONAL_TRANSFER_TEXT.open}
      </Button>
      {dialogOpen && (
        <PersonalTransferDialog tripId={tripId} info={state.info} onClose={() => setDialogOpen(false)} />
      )}
    </section>
  );
}

// ===== 나의 출발 안내 창 =====

interface PersonalTransferDialogProps {
  tripId: number;
  info: PersonalTransferInfo;
  onClose: () => void;
}

/** 열 때마다 새로 만들어서 출발 장소는 항상 집 주소(없으면 "출발 장소 미정")로 시작한다. 아무것도 저장하지 않는다 */
function PersonalTransferDialog({ tripId, info, onClose }: PersonalTransferDialogProps) {
  const toast = useToast();
  const [zipCode, setZipCode] = useState(info.homeAddress?.zipCode ?? '');
  const [address, setAddress] = useState(info.homeAddress?.address ?? '');
  const [detail, setDetail] = useState(info.homeAddress?.addressDetail ?? '');
  const [airportCode, setAirportCode] = useState<AirportCode | null>(info.airportCode);

  const searchAddress = async () => {
    try {
      const Postcode = await loadKakaoPostcode();
      new Postcode({
        oncomplete: (data) => {
          // 사용자가 고른 주소 종류(도로명 R / 지번 J)대로. 비어 있으면 기본 주소
          const picked = data.userSelectedType === 'J' ? data.jibunAddress : data.roadAddress;
          setZipCode(data.zonecode);
          setAddress(picked || data.address);
          setDetail('');
        },
      }).open();
    } catch {
      toast.show({ message: TEXT_POSTCODE_FAILED, type: 'error' });
    }
  };

  return (
    <Modal
      open
      footer={
        <ExternalRouteButton
          tripId={tripId}
          originAddress={address || null}
          airportCode={airportCode}
          label={PERSONAL_TRANSFER_TEXT.route}
          variant="primary"
        />
      }
    >
      <div className="personal-transfer-dialog">
        {/* 제목 줄·닫기는 공통 창 모양 (디자인2) */}
        <div className="pm-modal__head">
          <h2 className="pm-modal__title">{PERSONAL_TRANSFER_TEXT.title}</h2>
          <button type="button" className="pm-modal__close" onClick={onClose} aria-label="닫기">
            <span aria-hidden="true">×</span>
          </button>
        </div>
        <p className="personal-transfer-dialog__only-me">{PERSONAL_TRANSFER_TEXT.onlyMe}</p>
        <fieldset className="personal-transfer-dialog__group">
          <legend className="personal-transfer-dialog__label">출발 장소</legend>
          <div className="personal-transfer-dialog__address">
            <Input value={zipCode} onValueChange={() => undefined} readOnly placeholder="우편번호" aria-label="우편번호" />
            <Button variant="secondary" onClick={() => void searchAddress()}>
              주소 검색
            </Button>
          </div>
          <Input
            value={address}
            onValueChange={() => undefined}
            readOnly
            placeholder={PERSONAL_TRANSFER_TEXT.originUnset}
            aria-label="기본 주소"
          />
          <Input
            value={detail}
            onValueChange={setDetail}
            maxChars={DETAIL_MAX_CHARS}
            placeholder={PERSONAL_TRANSFER_TEXT.detailPlaceholder}
            aria-label="나머지 주소"
            disabled={!address}
          />
          <p className="personal-transfer-dialog__note">{PERSONAL_TRANSFER_TEXT.noSave}</p>
        </fieldset>
        <fieldset className="personal-transfer-dialog__group">
          <legend className="personal-transfer-dialog__label">출발 공항</legend>
          <div className="personal-transfer-dialog__airports">
            {info.airports.map((airport) => (
              <button
                key={airport.code}
                type="button"
                className={`personal-transfer-dialog__airport${
                  airportCode === airport.code ? ' personal-transfer-dialog__airport--selected' : ''
                }`}
                aria-pressed={airportCode === airport.code}
                aria-label={airport.name}
                onClick={() => setAirportCode(airport.code)}
              >
                {airportShortName(airport.name)}
              </button>
            ))}
          </div>
        </fieldset>
      </div>
    </Modal>
  );
}

// ===== 카카오 우편번호 서비스 (키 필요 없음, 공식 가이드 postcode.map.kakao.com/guide) =====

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
