/*
 * A-06·07 내 정보 (/mypage). 디자인2 A-06 순서:
 * 머리(프로필 사진·닉네임·이메일) → 닉네임 (ACC-05-01, ProfileForm) → 이메일·가입 방식 → 비밀번호 변경(이메일 회원만, ACC-04-01)
 * → 집 주소(ACC-05-02) → 맨 아래 [회원 탈퇴](ACC-06-01). 커뮤니티 이용 제한 칸은 두지 않는다(ACC-05-01).
 * 내 정보와 집 주소는 따로 불러온다. 한쪽이 실패해도 다른 쪽은 보여 주고, 실패한 쪽만 문구 + [다시 시도].
 * 내 정보가 실패하면 가입 방식을 몰라 이메일·비밀번호 줄을 정할 수 없어서, 사진~비밀번호 대신 실패 줄 하나만 둔다(12/4 결정).
 *
 * 집 주소 상태 (Figma A-06·07, 12/4 결정)
 * - 등록 전: 빈 칸 + [주소 검색]만. 주소를 고르거나 나머지 주소를 입력하면 입력 중
 * - 등록 후 보기: 세 칸 모두 읽기 전용 + [수정]
 * - 입력 중: [주소 검색]·나머지 주소 편집 + [취소][저장]. [취소]는 처음 상태로(등록 전이면 빈 칸, 등록 후면 보기)
 * - 삭제 없음(필수로 결정). 401은 공통(client.ts)이 로그인 화면으로 보낸다.
 * 이메일·사진 주소·주소 값은 로그·콘솔에 남기지 않는다.
 */
import { useEffect, useState } from 'react';
import type { ReactNode } from 'react';
import { Link } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Loading } from '../../../shared/components/Loading';
import { useToast } from '../../../shared/hooks/useToast';
import type { MemberProvider } from '../../auth/api/authApi';
import {
  fetchHomeAddress,
  fetchMyInfo,
  hasHomeAddress,
  saveHomeAddress,
  toHomeAddressFormValue,
  toHomeAddressRequest,
} from '../api/memberApi';
import type { HomeAddress, HomeAddressFormValue, MyInfo } from '../api/memberApi';
import { HomeAddressForm } from '../components/HomeAddressForm';
import { ProfileForm } from '../components/ProfileForm';
import './MyPage.css';

// ACC-05-02 문구 (Figma A-06·07, contracts/member.yaml)
const HINT_HOME_ADDRESS = '출발 안내에 자동으로 채워져요. 나만 볼 수 있어요.';
const MSG_SAVED = '저장 완료';
const MSG_SAVE_FAILED = '저장하지 못했어요. 다시 시도해 주세요.';
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';

// ACC-05-01 가입 방식 글자 칩 (Figma A-06 회색 칩, 12/4 결정: 로고 없이 글자만)
const PROVIDER_CHIP: Readonly<Record<MemberProvider, string>> = {
  EMAIL: '이메일',
  KAKAO: '카카오',
  NAVER: '네이버',
  GOOGLE: '구글',
};

type HomeLoadState =
  | { status: 'loading' }
  | { status: 'error'; message: string }
  | { status: 'ready'; saved: HomeAddress | null };

type InfoLoadState = { status: 'loading' } | { status: 'error'; message: string } | { status: 'ready'; info: MyInfo };

// 불러오기 실패 문구: 서버 문구, 네트워크·문구 없음이면 공통 문구
function loadErrorMessage(error: unknown): string {
  if (error instanceof ApiError && error.status !== 0 && error.message) return error.message;
  return MSG_REQUEST_FAILED;
}

// 저장할 값이 처음 값과 같은지 (나머지 주소는 trim 뒤 비면 null로 비교)
function isSameAddress(saved: HomeAddress | null, draft: HomeAddressFormValue): boolean {
  const next = toHomeAddressRequest(draft);
  const base = toHomeAddressRequest(toHomeAddressFormValue(saved));
  return next.zipCode === base.zipCode && next.address === base.address && next.addressDetail === base.addressDetail;
}

// 불러오기 실패 줄: 칸 이름 왼쪽(폭 120), 문구 + [다시 시도]
function LoadErrorRow({ label, message, onRetry }: { label: string; message: string; onRetry: () => void }) {
  return (
    <div className="pm-mypage__row">
      <span className="pm-field__label">{label}</span>
      <div className="pm-mypage__load-error">
        <p className="pm-mypage__error-text">{message}</p>
        <Button variant="text" onClick={onRetry}>
          다시 시도
        </Button>
      </div>
    </div>
  );
}

export function MyPage() {
  const toast = useToast();

  // ===== 내 정보 (ACC-05-01) =====
  const [info, setInfo] = useState<InfoLoadState>({ status: 'loading' });
  const [infoKey, setInfoKey] = useState(0);

  useEffect(() => {
    let active = true;
    fetchMyInfo().then(
      (result) => {
        if (active) setInfo({ status: 'ready', info: result });
      },
      (error: unknown) => {
        if (active) setInfo({ status: 'error', message: loadErrorMessage(error) });
      },
    );
    return () => {
      active = false;
    };
  }, [infoKey]);

  const retryInfo = () => {
    setInfo({ status: 'loading' });
    setInfoKey((key) => key + 1);
  };

  // ===== 집 주소 (ACC-05-02) =====
  const [state, setState] = useState<HomeLoadState>({ status: 'loading' });
  const [draft, setDraft] = useState<HomeAddressFormValue>(toHomeAddressFormValue(null));
  const [editing, setEditing] = useState(false);
  const [saving, setSaving] = useState(false);

  // [다시 시도]마다 올려서 다시 불러온다
  const [loadKey, setLoadKey] = useState(0);

  // 처음 상태가 'loading'이라 여기서는 결과만 넣는다([다시 시도]는 'loading'으로 바꾼 뒤 loadKey를 올림)
  useEffect(() => {
    let active = true;
    fetchHomeAddress().then(
      (saved) => {
        if (!active) return;
        setState({ status: 'ready', saved });
        setDraft(toHomeAddressFormValue(saved));
        setEditing(false);
      },
      (error: unknown) => {
        if (!active) return;
        setState({ status: 'error', message: loadErrorMessage(error) });
      },
    );
    return () => {
      active = false;
    };
  }, [loadKey]);

  const retry = () => {
    setState({ status: 'loading' });
    setLoadKey((key) => key + 1);
  };

  const renderInfo = () => {
    if (info.status === 'loading') return <Loading variant="line" count={4} />;
    if (info.status === 'error') return <LoadErrorRow label="프로필 사진" message={info.message} onRetry={retryInfo} />;

    const current = info.info;
    const emailMember = current.provider === 'EMAIL';
    return (
      <>
        <ProfileForm info={current} onUpdated={(next) => setInfo({ status: 'ready', info: next })} />
        {/* 이메일 회원: 이메일 + 칩, 소셜 회원: 이메일 없이 가입 방식 칩만 (칸 이름은 둘 다 "이메일", 12/4 결정) */}
        <div className="pm-mypage__row">
          <span className="pm-field__label">이메일</span>
          <div className="pm-mypage__email">
            {emailMember && current.email && <span className="pm-mypage__value">{current.email}</span>}
            <span className="pm-mypage__chip">{PROVIDER_CHIP[current.provider]}</span>
          </div>
        </div>
        {/* ACC-04-01 비밀번호 변경: 이메일 가입 회원만. 디자인2 A-06: 가린 점 + 오른쪽 끝 버튼 */}
        {emailMember && (
          <div className="pm-mypage__row">
            <span className="pm-field__label">비밀번호</span>
            <div className="pm-mypage__password">
              <span className="pm-mypage__value" aria-hidden="true">
                ••••••••
              </span>
              <Link to="/mypage/password" className="pm-btn pm-btn--secondary">
                비밀번호 변경
              </Link>
            </div>
          </div>
        )}
      </>
    );
  };

  const renderHomeAddress = () => {
    if (state.status === 'loading') return <Loading variant="line" count={3} />;
    if (state.status === 'error') return <LoadErrorRow label="집 주소" message={state.message} onRetry={retry} />;

    const { saved } = state;
    const registered = saved !== null;
    // 등록 후 보기 상태만 읽기 전용
    const viewing = registered && !editing;

    const handleChange = (next: HomeAddressFormValue) => {
      setDraft(next);
      setEditing(true); // 등록 전에 주소를 고르거나 나머지 주소를 입력하면 입력 중
    };

    const handleCancel = () => {
      setDraft(toHomeAddressFormValue(saved));
      setEditing(false);
    };

    const canSave = hasHomeAddress(draft) && !isSameAddress(saved, draft) && !saving;

    const handleSave = async () => {
      if (!canSave) return;
      setSaving(true);
      try {
        const result = await saveHomeAddress(toHomeAddressRequest(draft));
        setState({ status: 'ready', saved: result });
        setDraft(toHomeAddressFormValue(result));
        setEditing(false);
        toast.show({ message: MSG_SAVED, type: 'success' });
      } catch (error) {
        // 실패하면 입력값은 그대로 둔다
        if (error instanceof ApiError && error.status === 401) return; // 공통이 로그인 화면으로
        if (error instanceof ApiError && error.code === 'HOME_ADDRESS_NOT_LOCATED' && error.message) {
          toast.show({ message: error.message, type: 'error' });
        } else {
          toast.show({ message: MSG_SAVE_FAILED, type: 'error' });
        }
      } finally {
        setSaving(false);
      }
    };

    let actions: ReactNode = null; // 등록 전(입력 전)은 버튼 없음
    if (viewing) {
      actions = (
        <Button variant="secondary" onClick={() => setEditing(true)}>
          수정
        </Button>
      );
    } else if (editing) {
      actions = (
        <>
          <Button variant="secondary" onClick={handleCancel} disabled={saving}>
            취소
          </Button>
          <Button onClick={() => void handleSave()} disabled={!canSave} loading={saving} loadingText="저장 중...">
            저장
          </Button>
        </>
      );
    }

    return (
      <HomeAddressForm
        label="집 주소"
        requiredMark
        value={draft}
        onChange={handleChange}
        editable={!viewing}
        disabled={saving}
        hint={HINT_HOME_ADDRESS}
        actions={actions}
      />
    );
  };

  return (
    <section className="pm-mypage">
      <h1 className="pm-mypage__title">내 정보</h1>
      {/* 디자인2 A-06: 흰 조각 안에 머리(사진·닉네임) + 줄마다 위 구분선 */}
      <div className="pm-mypage__list">
        {renderInfo()}
        {renderHomeAddress()}
      </div>
      {/* ACC-06-01 조각 아래 오른쪽 [회원 탈퇴] (디자인2 A-06: 파랑 글자) */}
      <div className="pm-mypage__footer">
        <Link to="/mypage/withdrawal" className="pm-btn pm-btn--text pm-mypage__withdraw">
          회원 탈퇴
        </Link>
      </div>
    </section>
  );
}
