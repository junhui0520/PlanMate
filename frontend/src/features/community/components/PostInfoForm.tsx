// PUB-01-01·PUB-02-05 공개 정보 입력 칸 (와이어프레임 D-07). 공유하기 창과 제목·소개 수정 창이 함께 쓴다.
// - 공개용 제목: 한 줄, "커뮤니티에 보일 제목", 0/40 (40자에서 더 입력되지 않음)
// - 소개: 여러 줄(처음 4줄, 최대 10줄까지 늘어남), "어떤 여행인지 소개해 주세요", 0/100, 아래 "개인정보는 적지 말아 주세요"
// - 제어문자는 공백 1칸으로 바꾼다(붙여넣기 포함). 줄바꿈은 소개에서만 허용.
// - 사진 (0/1): [사진 추가] → 고르면 형식(jpg·png·webp)·크기(5MB)를 먼저 막고 바로 올림(common/file, 12/04).
//   올리면 미리보기와 X(삭제)가 보이고 [사진 추가]는 비활성(피그마 11, 12/04), 아래 "이 사진이 커뮤니티 카드의 대표 사진으로 보여요."
//   올리는 동안에는 onBusyChange(true)로 부모가 [다음]·[저장]을 막는다.
import { useEffect, useId, useLayoutEffect, useRef, useState, type ChangeEvent } from 'react'
import { ApiError, toImageSrc } from '../../../shared/api/client'
import { checkImageFile, IMAGE_ACCEPT, uploadImage } from '../../../shared/api/imageApi'
import { Button } from '../../../shared/components/Button'
import { Input } from '../../../shared/components/Input'
import { countChars, replaceControlChars, sliceChars } from '../../../shared/utils/validation'
import { INTRO_MAX_ROWS, INTRO_MIN_ROWS, POST_INTRO_MAX, POST_TITLE_MAX, type PostInfo } from '../utils/postInfo.ts'
import './PostInfoForm.css'

// 소개: 줄바꿈만 남기고 다른 제어문자는 공백 1칸, 100자에서 자름
function cleanIntro(value: string): string {
  const lines = value.replace(/\r\n?/g, '\n').split('\n').map(replaceControlChars)
  return sliceChars(lines.join('\n'), POST_INTRO_MAX)
}

export default function PostInfoForm({
  value,
  onChange,
  titleError,
  onBusyChange,
}: {
  value: PostInfo
  onChange: (next: PostInfo) => void
  titleError?: string // 서버가 "공개용 제목을 입력해 주세요."를 돌려줬을 때
  onBusyChange?: (busy: boolean) => void // 사진을 올리는 중이면 true
}) {
  const introId = useId()
  const introRef = useRef<HTMLTextAreaElement>(null)
  const fileRef = useRef<HTMLInputElement>(null)
  const [uploading, setUploading] = useState(false)
  const [imageError, setImageError] = useState<string>()

  useEffect(() => {
    onBusyChange?.(uploading)
  }, [uploading, onBusyChange])

  // 사진 고르기 → 화면에서 먼저 막기 → 올리기 → 주소를 값에 넣음
  const pickImage = async (e: ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0]
    e.target.value = '' // 같은 파일을 다시 골라도 알 수 있게
    if (!file) return
    const problem = checkImageFile(file)
    if (problem) {
      setImageError(problem)
      return
    }
    setImageError(undefined)
    setUploading(true)
    try {
      const imageUrl = await uploadImage(file, 'post')
      onChange({ ...value, imageUrl })
    } catch (err) {
      setImageError(err instanceof ApiError && err.message ? err.message : '사진을 올리지 못했어요. 다시 시도해 주세요.')
    } finally {
      setUploading(false)
    }
  }

  const imageSrc = toImageSrc(value.imageUrl)

  // 소개 칸 높이: 처음 4줄, 글이 길어지면 최대 10줄까지 늘어남
  useLayoutEffect(() => {
    const el = introRef.current
    if (!el) return
    const cs = getComputedStyle(el)
    const lineHeight = parseFloat(cs.lineHeight) || 21
    const border = parseFloat(cs.borderTopWidth) + parseFloat(cs.borderBottomWidth)
    const padding = parseFloat(cs.paddingTop) + parseFloat(cs.paddingBottom)
    el.style.height = 'auto'
    const min = lineHeight * INTRO_MIN_ROWS + padding + border
    const max = lineHeight * INTRO_MAX_ROWS + padding + border
    el.style.height = `${Math.min(max, Math.max(min, el.scrollHeight + border))}px`
  }, [value.intro])

  return (
    <div className="post-info-form">
      <Input
        label="공개용 제목"
        placeholder="커뮤니티에 보일 제목"
        value={value.title}
        onValueChange={(title) => onChange({ ...value, title: replaceControlChars(title) })}
        maxChars={POST_TITLE_MAX}
        showCount
        error={titleError}
      />
      <div className="pm-field">
        <label className="pm-field__label" htmlFor={introId}>
          소개
        </label>
        <textarea
          id={introId}
          ref={introRef}
          className="pm-field__input post-info-form__intro"
          placeholder="어떤 여행인지 소개해 주세요"
          rows={INTRO_MIN_ROWS}
          value={value.intro}
          onChange={(e: ChangeEvent<HTMLTextAreaElement>) => onChange({ ...value, intro: cleanIntro(e.target.value) })}
        />
        <span className="pm-field__count">
          {countChars(value.intro)}/{POST_INTRO_MAX}
        </span>
      </div>
      <div className="pm-field">
        <span className="pm-field__label">사진 ({value.imageUrl ? 1 : 0}/1)</span>
        <input ref={fileRef} type="file" accept={IMAGE_ACCEPT} hidden onChange={pickImage} aria-label="사진 파일" />
        {/* 피그마 11: [사진 추가]는 늘 보이고, 1장을 넣으면 비활성 (12/04) */}
        <div>
          <Button
            type="button"
            variant="secondary"
            loading={uploading}
            loadingText="올리는 중..."
            disabled={Boolean(value.imageUrl)}
            onClick={() => fileRef.current?.click()}
          >
            사진 추가
          </Button>
        </div>
        {imageSrc && (
          <>
            <div className="post-info-form__photo">
              <img src={imageSrc} alt="대표 사진 미리보기" />
              <button
                type="button"
                className="post-info-form__photo-remove"
                aria-label="사진 삭제"
                onClick={() => {
                  setImageError(undefined)
                  onChange({ ...value, imageUrl: null })
                }}
              >
                ×
              </button>
            </div>
            <p className="pm-field__hint">이 사진이 커뮤니티 카드의 대표 사진으로 보여요.</p>
          </>
        )}
        {imageError && <p className="pm-field__error">{imageError}</p>}
      </div>
      <p className="post-info-form__notice">
        <span className="post-info-form__icon" aria-hidden="true">
          i
        </span>
        개인정보는 적지 말아 주세요
      </p>
    </div>
  )
}
