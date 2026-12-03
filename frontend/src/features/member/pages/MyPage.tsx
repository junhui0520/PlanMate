/*
 * A-06·07 내 정보 (/mypage). 지금은 집 주소(ACC-05-02)만 있다. 프로필(ACC-05-01)은 다음 작업.
 * 집 주소 상태 (Figma A-06·07, 12/4 결정)
 * - 등록 전: 빈 칸 + [주소 검색]만. 주소를 고르거나 나머지 주소를 입력하면 입력 중
 * - 등록 후 보기: 세 칸 모두 읽기 전용 + [수정]
 * - 입력 중: [주소 검색]·나머지 주소 편집 + [취소][저장]. [취소]는 처음 상태로(등록 전이면 빈 칸, 등록 후면 보기)
 * - 삭제 없음(필수로 결정). 401은 공통(client.ts)이 로그인 화면으로 보낸다.
 * 주소 값은 로그·콘솔에 남기지 않는다.
 */
import { useEffect, useState } from 'react';
import type { ReactNode } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Loading } from '../../../shared/components/Loading';
import { useToast } from '../../../shared/hooks/useToast';
import { fetchHomeAddress, hasHomeAddress, saveHomeAddress, toHomeAddressFormValue, toHomeAddressRequest } from '../api/memberApi';
import type { HomeAddress, HomeAddressFormValue } from '../api/memberApi';
import { HomeAddressForm } from '../components/HomeAddressForm';
import './MyPage.css';

// ACC-05-02 문구 (Figma A-06·07, contracts/member.yaml)
const HINT_HOME_ADDRESS = '출발 안내에 자동으로 채워져요. 나만 볼 수 있어요.';
const MSG_SAVED = '저장 완료';
const MSG_SAVE_FAILED = '저장하지 못했어요. 다시 시도해 주세요.';
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';

type LoadState =
  | { status: 'loading' }
  | { status: 'error'; message: string }
  | { status: 'ready'; saved: HomeAddress | null };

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

export function MyPage() {
  const toast = useToast();
  const [state, setState] = useState<LoadState>({ status: 'loading' });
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

  const renderBody = () => {
    if (state.status === 'loading') return <Loading variant="line" count={3} />;
    if (state.status === 'error') {
      return (
        <div className="pm-mypage__row">
          <span className="pm-field__label">집 주소</span>
          <div className="pm-mypage__load-error">
            <p className="pm-mypage__error-text">{state.message}</p>
            <Button variant="text" onClick={retry}>
              다시 시도
            </Button>
          </div>
        </div>
      );
    }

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
        layout="row"
        label="집 주소"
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
      <div className="pm-mypage__section">{renderBody()}</div>
    </section>
  );
}
