/*
 * ACC-05-01 닉네임·프로필 사진 수정 (Figma A-06 557:8571). 내 정보(MyPage)의 첫 두 줄.
 * - 프로필 사진: 원형 56, 없으면 기본 사람 아이콘 + [사진 변경]. 고르면 바로 올리고 저장해 화면에 반영(성공 문구 없음, Figma에 없음)
 *   흐름: checkImageFile로 먼저 막기 → uploadImage(file, 'profile') → PATCH profileImageUrl. 옛 사진은 서버가 지운다.
 * - 닉네임: 보기(값 + [수정]) / 수정(현재 값이 채워진 한 줄 입력·0/12 + [취소][저장], 12/4 결정)
 *   검사는 가입 화면과 같다(칸을 떠날 때·저장 때, 오류가 보이는 동안은 입력할 때마다). 오류는 칸 아래.
 *   성공하면 "닉네임 변경 완료" + 로그인 상태의 닉네임도 갱신(GNB·관리자 화면에 바로 반영).
 * - 닉네임 수정 중에 사진을 바꾸면 사진만 갱신하고 입력 중인 닉네임은 그대로 둔다.
 * 401은 공통(client.ts)이 로그인 화면으로 보낸다. 사진 주소·파일 이름은 로그·콘솔에 남기지 않는다.
 */
import { useRef, useState } from 'react';
import type { ChangeEvent, FormEvent } from 'react';
import { ApiError, toImageSrc } from '../../../shared/api/client';
import { checkImageFile, IMAGE_ACCEPT, uploadImage } from '../../../shared/api/imageApi';
import { Button } from '../../../shared/components/Button';
import { Input } from '../../../shared/components/Input';
import { useToast } from '../../../shared/hooks/useToast';
import { isReservedNickname, isValidNickname } from '../../../shared/utils/validation';
import { applyLogin, useAuth } from '../../auth/hooks/useAuth';
import { updateProfile } from '../api/memberApi';
import type { MyInfo } from '../api/memberApi';
import './ProfileForm.css';

// ACC-05-01 문구 (기능정의서 v34, contracts/member.yaml)
const MSG_NICKNAME = '닉네임은 한글·영문·숫자·밑줄로 2~12자 입력해 주세요.';
const MSG_NICKNAME_RESERVED = '사용할 수 없는 닉네임이에요.';
const MSG_NICKNAME_SAVED = '닉네임 변경 완료';
const MSG_REQUEST_FAILED = '요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.';
// 닉네임 최대 글자 수 (A-F02, 가입 화면과 같음)
const NICKNAME_MAX_CHARS = 12;

// 서버 필드 오류 중 닉네임 칸에 보여 줄 것 (contracts/member.yaml '필드 오류')
const NICKNAME_FIELDS = new Set(['nickname', 'nicknameAllowed']);

// ACC-05-01 닉네임 검사 (가입 화면과 같은 순서: 형식 → 예약어)
function nicknameError(value: string): string | undefined {
  if (!isValidNickname(value)) return MSG_NICKNAME;
  if (isReservedNickname(value)) return MSG_NICKNAME_RESERVED;
  return undefined;
}

// 실패 토스트 문구: 서버 문구 그대로, 네트워크(status 0)·문구 없음이면 공통 문구
function failMessage(error: unknown): string {
  if (error instanceof ApiError && error.status !== 0 && error.message) return error.message;
  return MSG_REQUEST_FAILED;
}

function isUnauthorized(error: unknown): boolean {
  return error instanceof ApiError && error.status === 401;
}

// Figma 아이콘/사람 (28×28). 선 색은 글자 색을 따른다(CSS에서 variables.css 값)
function PersonIcon() {
  return (
    <svg width="28" height="28" viewBox="0 0 28 28" fill="none" aria-hidden="true" focusable="false">
      <path
        d="M19.8333 9.33333C19.8333 12.555 17.2217 15.1667 14 15.1667C10.7783 15.1667 8.16667 12.555 8.16667 9.33333C8.16667 6.11167 10.7783 3.5 14 3.5C17.2217 3.5 19.8333 6.11167 19.8333 9.33333Z"
        stroke="currentColor"
        strokeWidth="2"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
      <path
        d="M23.3333 24.5C23.3333 22.0246 22.35 19.6507 20.5997 17.9003C18.8493 16.15 16.4754 15.1667 14 15.1667C11.5246 15.1667 9.15068 16.15 7.40034 17.9003C5.65 19.6507 4.66667 22.0246 4.66667 24.5"
        stroke="currentColor"
        strokeWidth="2"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

export interface ProfileFormProps {
  info: MyInfo;
  onUpdated: (next: MyInfo) => void; // 저장 성공 뒤 최신 내 정보 (부르는 화면이 들고 있다)
}

export function ProfileForm({ info, onUpdated }: ProfileFormProps) {
  const toast = useToast();
  const { member } = useAuth();
  const fileRef = useRef<HTMLInputElement>(null);

  // ===== 프로필 사진 =====
  const [uploading, setUploading] = useState(false);
  // 불러오지 못한 사진 주소 (그 주소면 기본 사람 아이콘을 보여 준다)
  const [brokenSrc, setBrokenSrc] = useState<string | null>(null);
  const imageSrc = toImageSrc(info.profileImageUrl);
  const showImage = imageSrc !== null && imageSrc !== brokenSrc;

  const handlePickPhoto = () => {
    if (uploading) return;
    fileRef.current?.click();
  };

  const handleFileChange = async (event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    event.target.value = ''; // 같은 파일을 다시 골라도 change가 오게
    if (!file || uploading) return;
    // 화면에서 먼저 막기 (형식·크기). 걸리면 서버를 부르지 않는다
    const invalid = checkImageFile(file);
    if (invalid) {
      toast.show({ message: invalid, type: 'error' });
      return;
    }
    setUploading(true);
    try {
      const imageUrl = await uploadImage(file, 'profile');
      const next = await updateProfile({ profileImageUrl: imageUrl });
      onUpdated(next); // 사진만 바뀐다. 입력 중인 닉네임(draft)은 그대로
    } catch (error) {
      if (!isUnauthorized(error)) toast.show({ message: failMessage(error), type: 'error' });
    } finally {
      setUploading(false);
    }
  };

  // ===== 닉네임 =====
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState('');
  const [error, setError] = useState<string | undefined>(undefined);
  const [saving, setSaving] = useState(false);

  const startEdit = () => {
    setDraft(info.nickname);
    setError(undefined);
    setEditing(true);
  };

  // [취소]: 원래 값으로 되돌리고 보기 상태로
  const cancelEdit = () => {
    setDraft(info.nickname);
    setError(undefined);
    setEditing(false);
  };

  const handleChange = (value: string) => {
    setDraft(value);
    if (error) setError(nicknameError(value));
  };

  const handleBlur = () => {
    setError(nicknameError(draft));
  };

  // ACC-05-01 같은 값은 변경 없음 → [저장] 비활성
  const canSave = draft !== info.nickname && !saving;

  const handleSave = async (event?: FormEvent<HTMLFormElement>) => {
    event?.preventDefault();
    if (!canSave) return;
    // 저장 때 다시 검사 (Enter로 들어오는 경우 포함)
    const invalid = nicknameError(draft);
    setError(invalid);
    if (invalid) return;

    setSaving(true);
    try {
      const next = await updateProfile({ nickname: draft });
      onUpdated(next);
      setEditing(false);
      setError(undefined);
      // 로그인 상태의 닉네임도 갱신 (새로 고침 없이 GNB·관리자 화면에 반영)
      if (member) applyLogin({ ...member, nickname: next.nickname });
      toast.show({ message: MSG_NICKNAME_SAVED, type: 'success' });
    } catch (saveError) {
      // 실패하면 입력값은 그대로 둔다
      if (isUnauthorized(saveError)) return;
      const fieldMessage =
        saveError instanceof ApiError
          ? saveError.fieldErrors.find((fieldError) => NICKNAME_FIELDS.has(fieldError.field))?.message
          : undefined;
      if (fieldMessage) {
        setError(fieldMessage); // 서버 필드 오류는 칸 아래
      } else {
        toast.show({ message: failMessage(saveError), type: 'error' });
      }
    } finally {
      setSaving(false);
    }
  };

  return (
    <>
      <div className="pm-profile__row">
        <span className="pm-field__label">프로필 사진</span>
        <div className="pm-profile__photo">
          <div className="pm-profile__avatar">
            {showImage ? (
              <img src={imageSrc} alt="프로필 사진" onError={() => setBrokenSrc(imageSrc)} />
            ) : (
              <PersonIcon />
            )}
          </div>
          <Button variant="secondary" onClick={handlePickPhoto} loading={uploading}>
            사진 변경
          </Button>
          <input
            ref={fileRef}
            type="file"
            accept={IMAGE_ACCEPT}
            hidden
            onChange={(event) => void handleFileChange(event)}
            aria-label="프로필 사진 파일"
          />
        </div>
      </div>

      {editing ? (
        <form className="pm-profile__row pm-profile__row--top" onSubmit={(event) => void handleSave(event)} noValidate>
          <label className="pm-field__label pm-profile__label-top" htmlFor="pm-profile-nickname">
            닉네임
          </label>
          <div className="pm-profile__edit">
            <Input
              id="pm-profile-nickname"
              value={draft}
              onValueChange={handleChange}
              onBlur={handleBlur}
              maxChars={NICKNAME_MAX_CHARS}
              showCount
              overflow="block"
              error={error}
              disabled={saving}
              autoComplete="nickname"
              autoFocus
            />
            <div className="pm-profile__actions">
              <Button variant="secondary" onClick={cancelEdit} disabled={saving}>
                취소
              </Button>
              <Button type="submit" disabled={!canSave} loading={saving} loadingText="저장 중...">
                저장
              </Button>
            </div>
          </div>
        </form>
      ) : (
        <div className="pm-profile__row">
          <span className="pm-field__label">닉네임</span>
          <div className="pm-profile__view">
            <span className="pm-profile__value">{info.nickname}</span>
            <Button variant="text" onClick={startEdit}>
              수정
            </Button>
          </div>
        </div>
      )}
    </>
  );
}
