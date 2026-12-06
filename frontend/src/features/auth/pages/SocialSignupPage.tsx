import { useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { Navigate, useNavigate } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Input } from '../../../shared/components/Input';
import { Loading } from '../../../shared/components/Loading';
import { useToast } from '../../../shared/hooks/useToast';
import { isBlank, isReservedNickname, isValidNickname, NICKNAME_MAX_CHARS, sliceChars } from '../../../shared/utils/validation';
import { EMPTY_HOME_ADDRESS, hasHomeAddress, toHomeAddressRequest } from '../../member/api/memberApi';
import type { HomeAddressFormValue } from '../../member/api/memberApi';
import { HomeAddressForm } from '../../member/components/HomeAddressForm';
import { takeInviteReturnPath } from '../../participant/pendingInvite';
import { fetchSocialSignup, socialSignup } from '../api/authApi';
import type { SocialSignupInfo } from '../api/authApi';
import { applyLogin, getDefaultPath, resolveReturnTo, useAuth } from '../hooks/useAuth';

// ACC-03-02 문구 (닉네임 규칙 문구는 이메일 가입·backend SignupRequest와 같음)
const MSG_NICKNAME_REQUIRED = '사용할 닉네임을 입력해 주세요.';
const MSG_NICKNAME = '닉네임은 한글·영문·숫자·밑줄로 2~12자 입력해 주세요.';
const MSG_NICKNAME_RESERVED = '사용할 수 없는 닉네임이에요.';
const MSG_SIGNUP_EXPIRED = '가입 확인 시간이 지났어요. 로그인을 다시 진행해 주세요.';
const MSG_INVALID_INPUT = '입력값을 확인해 주세요.';
const MSG_SIGNUP_FAILED = '가입을 완료하지 못했어요. 다시 시도해 주세요.';
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';
const MSG_RESTORED = '탈퇴 전 정보와 여행을 복원했어요.'; // A-U02 탈퇴 후 2주 안 재가입 (12/7 결정)
// ACC-05-02 집 주소 (필수, 12/4 결정). 안내는 Figma A-03 글자
const MSG_HOME_ADDRESS_REQUIRED = '집 주소를 입력해 주세요.';
const MSG_HOME_ADDRESS_NOT_LOCATED = '주소의 위치를 찾지 못했어요. 다시 입력해 주세요.'; // 서버 message가 없을 때만
const HINT_HOME_ADDRESS = '입력한 주소는 출발 안내의 출발 장소로 자동으로 채워져요.';

// 최초 가입 400 fieldErrors 중 닉네임 칸 아래에 보여 줄 것 (contracts/auth.yaml '필드 오류')
const NICKNAME_FIELDS: readonly string[] = ['nickname', 'nicknameAllowed'];
// 집 주소 묶음 아래에 보여 줄 것 (ACC-05-02)
const HOME_ADDRESS_FIELDS: readonly string[] = [
  'homeAddress',
  'homeAddress.zipCode',
  'homeAddress.address',
  'homeAddress.addressDetail',
];

// A-F02 닉네임 검사. 빈 값은 ACC-03-02 문구
function nicknameError(value: string): string | undefined {
  if (isBlank(value)) return MSG_NICKNAME_REQUIRED;
  if (!isValidNickname(value)) return MSG_NICKNAME;
  if (isReservedNickname(value)) return MSG_NICKNAME_RESERVED;
  return undefined;
}

// ACC-05-02 우편번호·기본 주소가 모두 있어야 한다 (나머지 주소는 선택)
function homeAddressError(value: HomeAddressFormValue): string | undefined {
  return hasHomeAddress(value) ? undefined : MSG_HOME_ADDRESS_REQUIRED;
}

function isCode(error: unknown, code: string): error is ApiError {
  return error instanceof ApiError && error.code === code;
}

/**
 * A-03 소셜 최초 가입 화면 (/signup/social, ACC-03-02). 소셜 인증을 처음 마친 사람만 온다(기존 계정은 바로 로그인).
 * - 들어오면 가입 대기 정보를 받는다. 없거나 만료면 "가입 확인 시간이 지났어요. …" → 로그인 화면.
 * - 제공자 닉네임을 12자까지 미리 채우고, 규칙 밖이면 처음부터 칸 아래에 오류를 보여 준다(수정 요청).
 * - 집 주소(ACC-05-02)는 필수, 나머지 주소만 선택 (Figma A-03의 집 주소 묶음).
 * - 가입하면 바로 로그인되고 허용된 returnTo 또는 기본 주소로 간다(가입 입력 화면 종료, 성공 안내 없음).
 */
export function SocialSignupPage() {
  const { status, member } = useAuth();
  const navigate = useNavigate();
  const toast = useToast();
  const [info, setInfo] = useState<SocialSignupInfo | null>(null);
  const [nickname, setNickname] = useState('');
  const [nicknameMessage, setNicknameMessage] = useState<string | undefined>(undefined);
  const [homeAddress, setHomeAddress] = useState<HomeAddressFormValue>(EMPTY_HOME_ADDRESS);
  const [homeAddressMessage, setHomeAddressMessage] = useState<string | undefined>(undefined);
  const [termsAgreed, setTermsAgreed] = useState(false);
  const [privacyAgreed, setPrivacyAgreed] = useState(false);
  // 가입 성공 뒤에도 true로 둔다(아래 '이미 로그인' 이동이 returnTo 이동보다 먼저 일어나지 않게, 4.2-28)
  const [submitting, setSubmitting] = useState(false);

  // 비로그인일 때만 가입 대기 정보를 받는다 (이미 로그인이면 받지 않고 기본 주소로)
  const shouldLoad = status === 'ready' && member === null;
  useEffect(() => {
    if (!shouldLoad) return;
    let active = true;
    fetchSocialSignup().then(
      (result) => {
        if (!active) return;
        if (!result) {
          toast.show({ message: MSG_SIGNUP_EXPIRED, type: 'error' });
          navigate('/login', { replace: true });
          return;
        }
        const suggested = sliceChars(result.suggestedNickname ?? '', NICKNAME_MAX_CHARS);
        setInfo(result);
        setNickname(suggested);
        // 미리 채운 제공자 닉네임이 규칙 밖이면 처음부터 칸 아래에 (ACC-03-02 "수정 요청")
        setNicknameMessage(suggested === '' ? undefined : nicknameError(suggested));
      },
      () => {
        if (!active) return;
        toast.show({ message: MSG_REQUEST_FAILED, type: 'error' });
        navigate('/login', { replace: true });
      },
    );
    return () => {
      active = false;
    };
  }, [shouldLoad, navigate, toast]);

  const loadingCard = (
    <div className="pm-auth">
      <div className="pm-auth__card pm-auth__card--social">
        <Loading variant="line" />
      </div>
    </div>
  );

  if (status === 'loading') return loadingCard;
  // 로그인 상태로 오면 기본 주소로 (결정 8, D3)
  if (member && !submitting) {
    return <Navigate to={getDefaultPath(member)} replace />;
  }
  if (!info) return loadingCard;

  // ===== 닉네임 (A-F02, ACC-03-02) =====
  // 입력 중 빈 값이 되면 바로 빈 칸 문구, 오류가 보이는 동안은 입력마다 다시 검사.
  // 처음 빈 칸으로 열면(제안 닉네임 없음) 칸을 건드리기 전까지는 문구를 보이지 않는다
  const handleNicknameChange = (value: string) => {
    setNickname(value);
    if (value === '') {
      setNicknameMessage(MSG_NICKNAME_REQUIRED);
    } else if (nicknameMessage) {
      setNicknameMessage(nicknameError(value));
    }
  };

  // 칸을 떠날 때 검사 (빈 값이면 빈 칸 문구, 값이 있으면 규칙 검사)
  const handleNicknameBlur = () => {
    setNicknameMessage(nicknameError(nickname));
  };

  // ===== 집 주소 (ACC-05-02): 포커스가 묶음 밖으로 나갈 때·가입 때 검사, 오류가 보이는 동안은 바뀔 때마다 다시 검사 =====
  const handleHomeAddressChange = (next: HomeAddressFormValue) => {
    setHomeAddress(next);
    if (homeAddressMessage) setHomeAddressMessage(homeAddressError(next));
  };

  const handleHomeAddressBlur = () => {
    setHomeAddressMessage(homeAddressError(homeAddress));
  };

  const canSubmit =
    nicknameError(nickname) === undefined &&
    homeAddressError(homeAddress) === undefined &&
    termsAgreed &&
    privacyAgreed &&
    !submitting;

  // 서버 필드 오류: 닉네임·집 주소 것은 칸 아래, 칸이 없는 오류가 있거나 목록이 비면 true
  const applyServerFieldErrors = (error: ApiError): boolean => {
    let unmapped = error.fieldErrors.length === 0;
    let message: string | undefined;
    let addressMessage: string | undefined;
    for (const fieldError of error.fieldErrors) {
      if (NICKNAME_FIELDS.includes(fieldError.field)) {
        message ??= fieldError.message;
      } else if (HOME_ADDRESS_FIELDS.includes(fieldError.field)) {
        addressMessage ??= fieldError.message;
      } else {
        unmapped = true;
      }
    }
    if (message) setNicknameMessage(message);
    if (addressMessage) setHomeAddressMessage(addressMessage);
    return unmapped;
  };

  const handleSubmit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (submitting) return;
    // 가입 때 다시 검사 (버튼이 막혀 있어도 Enter 등으로 들어오는 경우 대비)
    const currentError = nicknameError(nickname);
    const addressError = homeAddressError(homeAddress);
    setNicknameMessage(currentError);
    setHomeAddressMessage(addressError);
    if (currentError || addressError || !termsAgreed || !privacyAgreed) return;

    setSubmitting(true);
    try {
      const result = await socialSignup({
        nickname,
        requiredAgreed: true,
        homeAddress: toHomeAddressRequest(homeAddress),
      });
      if (!result.member) {
        setSubmitting(false);
        toast.show({ message: MSG_SIGNUP_FAILED, type: 'error' });
        return;
      }
      applyLogin(result.member);
      // A-U02 탈퇴 후 2주 안 재가입이면 복원 안내(성공 3초) 뒤 지금처럼 이동
      if (result.restored) toast.show({ message: MSG_RESTORED, type: 'success' });
      // 초대 화면에서 온 가입이면 그 초대 화면으로 먼저 (COL-02-01, sessionStorage)
      navigate(takeInviteReturnPath() ?? resolveReturnTo(result.returnTo, result.member), { replace: true });
    } catch (error) {
      setSubmitting(false);
      if (isCode(error, 'SOCIAL_SIGNUP_EXPIRED')) {
        toast.show({ message: MSG_SIGNUP_EXPIRED, type: 'error' });
        navigate('/login', { replace: true });
      } else if (isCode(error, 'INVALID_INPUT')) {
        if (applyServerFieldErrors(error)) toast.show({ message: MSG_INVALID_INPUT, type: 'error' });
      } else if (isCode(error, 'HOME_ADDRESS_NOT_LOCATED')) {
        // ACC-05-02 위치 확인 실패: 묶음 아래에 서버 문구 그대로
        setHomeAddressMessage(error.message || MSG_HOME_ADDRESS_NOT_LOCATED);
      } else if (isCode(error, 'ACCOUNT_UNAVAILABLE')) {
        toast.show({ message: error.message, type: 'error' });
      } else {
        toast.show({ message: MSG_SIGNUP_FAILED, type: 'error' }); // 500·네트워크(status 0)
      }
    }
  };

  return (
    <div className="pm-auth">
      <form className="pm-auth__card pm-auth__card--social" onSubmit={handleSubmit} noValidate>
        <h1 className="pm-auth__title">가입 정보 입력</h1>
        <p className="pm-auth__notice">이메일로 가입한 계정과는 별도 계정이에요.</p>
        <Input
          label="닉네임"
          placeholder="닉네임"
          autoComplete="nickname"
          value={nickname}
          onValueChange={handleNicknameChange}
          onBlur={handleNicknameBlur}
          maxChars={NICKNAME_MAX_CHARS}
          showCount
          overflow="block"
          error={nicknameMessage}
          disabled={submitting}
        />
        {/* 집 주소 (ACC-05-02, 필수. 나머지 주소만 선택) */}
        <HomeAddressForm
          label="집 주소"
          requiredMark
          value={homeAddress}
          onChange={handleHomeAddressChange}
          onBlur={handleHomeAddressBlur}
          error={homeAddressMessage}
          hint={HINT_HOME_ADDRESS}
          zipPlaceholder="우편번호"
          addressPlaceholder="기본 주소 ([주소 검색]으로 채움)"
          disabled={submitting}
        />
        {/* 필수 동의 (ACC-03-02, 이메일 가입과 같은 글자). TODO(A-U01): 약관 [보기] 내용 확정 뒤 추가 */}
        <div className="pm-auth__agree">
          <label className="pm-auth__check">
            <input
              type="checkbox"
              checked={termsAgreed}
              onChange={(event) => setTermsAgreed(event.target.checked)}
              disabled={submitting}
            />
            [필수] 이용약관
          </label>
          <label className="pm-auth__check">
            <input
              type="checkbox"
              checked={privacyAgreed}
              onChange={(event) => setPrivacyAgreed(event.target.checked)}
              disabled={submitting}
            />
            [필수] 개인정보 수집·이용
          </label>
        </div>
        <Button
          type="submit"
          className="pm-auth__wide"
          disabled={!canSubmit}
          loading={submitting}
          loadingText="가입 중..."
        >
          가입 완료
        </Button>
      </form>
    </div>
  );
}
