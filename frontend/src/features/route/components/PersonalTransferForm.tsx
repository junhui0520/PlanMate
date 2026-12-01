/*
 * 나의 출발 안내 (RTE-04-01·04-02) + 카카오맵 길찾기 (RTE-05-01).
 * B 일정 화면 1일차 위에 넣는다: <PersonalTransferForm tripId={tripId} />
 * 본인 것만 서버에서 받는다. 다른 참여자 화면에도 이 부품이 있지만 각자 자기 정보만 보인다.
 *
 * 기능정의서 v34 그대로
 * - 카드: "나의 출발 안내" + "나에게만 보여요", "출발 장소 → 인천공항" + [외부 지도에서 길찾기] [설정]
 * - 출발 장소 = 내 정보 집 주소(A). 없으면 "출발 장소 미정"
 * - 설정 창: 출발 장소(우편번호·기본 주소 읽기 전용 + 나머지 주소, 카카오 우편번호 서비스) + 출발 공항(15곳, 가나다순)
 *   버튼 [카카오맵에서 길찾기] [저장] [취소]
 * - 출발 장소는 저장하지 않는다. 창을 닫으면 다음에 다시 집 주소(없으면 빈칸)로 시작
 * - [저장]은 출발 공항만. 저장 중: '저장 중...', 비활성 / 성공: "저장 완료" / 실패: "저장하지 못했어요. 다시 시도해 주세요."
 *
 * 확정 필요(기능정의서에 문구 없음): 공항을 아직 안 골랐을 때 카드 글자 "출발 공항 미정", 설정 창 제목 "출발 설정",
 *   우편번호 서비스를 못 불러왔을 때 문구, 안내를 불러오지 못했을 때(서버 문구 + [다시 시도])
 * TODO(A에 요청): 집 주소가 생기면 서버가 homeAddress를 채운다(지금은 항상 없음 = "출발 장소 미정")
 */
import { useCallback, useEffect, useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Input } from '../../../shared/components/Input';
import { Modal } from '../../../shared/components/Modal';
import { useToast } from '../../../shared/hooks/useToast';
import { PERSONAL_TRANSFER_TEXT, getPersonalTransfer, savePersonalTransfer } from '../api/routeApi';
import type { AirportCode, PersonalTransferInfo } from '../api/routeApi';
import { ExternalRouteButton } from './ExternalRouteButton';
import './PersonalTransferForm.css';

// 확정 필요 문구 (기능정의서에 없음)
const TEXT_AIRPORT_UNSET = '출발 공항 미정';
const TEXT_DIALOG_TITLE = '출발 설정';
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
  const [settingOpen, setSettingOpen] = useState(false);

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

  const { info } = state;
  const origin = info.homeAddress?.address ?? null;

  return (
    <section className="personal-transfer" aria-label={PERSONAL_TRANSFER_TEXT.title}>
      <div className="personal-transfer__head">
        <h3 className="personal-transfer__title">{PERSONAL_TRANSFER_TEXT.title}</h3>
        <span className="personal-transfer__only-me">{PERSONAL_TRANSFER_TEXT.onlyMe}</span>
      </div>
      <p className="personal-transfer__route">
        <span>{origin ?? PERSONAL_TRANSFER_TEXT.originUnset}</span>
        <span aria-hidden="true"> → </span>
        <span>{info.airportName ?? TEXT_AIRPORT_UNSET}</span>
      </p>
      <div className="personal-transfer__actions">
        <ExternalRouteButton
          tripId={tripId}
          originAddress={origin}
          airportCode={info.airportCode}
          label={PERSONAL_TRANSFER_TEXT.openExternal}
          onNeedSetup={() => setSettingOpen(true)}
        />
        <Button variant="secondary" onClick={() => setSettingOpen(true)}>
          설정
        </Button>
      </div>
      {settingOpen && (
        <PersonalTransferDialog
          tripId={tripId}
          info={info}
          onSaved={(next) => setState({ status: 'done', info: next })}
          onClose={() => setSettingOpen(false)}
        />
      )}
    </section>
  );
}

// ===== 설정 창 =====

interface PersonalTransferDialogProps {
  tripId: number;
  info: PersonalTransferInfo;
  onSaved: (info: PersonalTransferInfo) => void;
  onClose: () => void;
}

/** 설정 창. 열 때마다 새로 만들어서 출발 장소는 항상 집 주소(없으면 빈칸)로 시작한다 */
function PersonalTransferDialog({ tripId, info, onSaved, onClose }: PersonalTransferDialogProps) {
  const toast = useToast();
  const [zipCode, setZipCode] = useState(info.homeAddress?.zipCode ?? '');
  const [address, setAddress] = useState(info.homeAddress?.address ?? '');
  const [detail, setDetail] = useState(info.homeAddress?.addressDetail ?? '');
  const [airportCode, setAirportCode] = useState<AirportCode | ''>(info.airportCode ?? '');
  const [saving, setSaving] = useState(false);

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

  const save = async () => {
    if (!airportCode) return;
    setSaving(true);
    try {
      const next = await savePersonalTransfer(tripId, airportCode);
      onSaved(next);
      toast.show({ message: PERSONAL_TRANSFER_TEXT.saved });
      onClose();
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) return;
      toast.show({ message: PERSONAL_TRANSFER_TEXT.saveFailed, type: 'error' });
    } finally {
      setSaving(false);
    }
  };

  return (
    <Modal
      open
      title={TEXT_DIALOG_TITLE}
      footer={
        <>
          <ExternalRouteButton
            tripId={tripId}
            originAddress={address || null}
            airportCode={airportCode || null}
            label={PERSONAL_TRANSFER_TEXT.openKakao}
          />
          <Button variant="secondary" onClick={onClose} disabled={saving}>
            취소
          </Button>
          <Button variant="primary" onClick={() => void save()} disabled={!airportCode} loading={saving} loadingText="저장 중...">
            저장
          </Button>
        </>
      }
    >
      <div className="personal-transfer-dialog">
        <fieldset className="personal-transfer-dialog__group">
          <legend className="personal-transfer-dialog__label">출발 장소</legend>
          <div className="personal-transfer-dialog__address">
            <Input value={zipCode} onValueChange={() => undefined} readOnly placeholder="우편번호" aria-label="우편번호" />
            <Button variant="secondary" onClick={() => void searchAddress()}>
              주소 검색
            </Button>
          </div>
          <Input value={address} onValueChange={() => undefined} readOnly placeholder="기본 주소" aria-label="기본 주소" />
          <Input
            value={detail}
            onValueChange={setDetail}
            maxChars={DETAIL_MAX_CHARS}
            placeholder="나머지 주소"
            aria-label="나머지 주소"
            disabled={!address}
          />
        </fieldset>
        <label className="personal-transfer-dialog__group">
          <span className="personal-transfer-dialog__label">출발 공항</span>
          <select
            className="personal-transfer-dialog__select"
            value={airportCode}
            onChange={(event) => setAirportCode(event.target.value as AirportCode | '')}
          >
            <option value="">공항 선택</option>
            {info.airports.map((airport) => (
              <option key={airport.code} value={airport.code}>
                {airport.name}
              </option>
            ))}
          </select>
        </label>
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
