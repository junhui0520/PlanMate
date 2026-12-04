// PLC-04-01 하트 버튼 (빈 하트 = 안 담음, 채운 하트 = 보관함에 있음). C의 장소 검색 결과·장소 상세가 그대로 쓴다.
// 쓰는 법: <SavedPlaceHeart place={place} />  (place는 C의 공통 장소 형식)
// 비회원이거나 주소 장소면 아무것도 그리지 않는다. 삭제 확인 창도 이 부품 안에 들어 있다.
// 카드 클릭과 겹치지 않게 누름이 위로 퍼지지 않는다.
import type { PlaceResponse } from '../../place/api/placeApi'
import { useSavedPlaces, type UseSavedPlacesOptions } from '../hooks/useSavedPlaces'
import './SavedPlaceHeart.css'

export default function SavedPlaceHeart({
  place,
  className,
  onRemoved,
}: {
  place: PlaceResponse
  className?: string
  onRemoved?: UseSavedPlacesOptions['onRemoved']
}) {
  const saved = useSavedPlaces({ onRemoved })
  if (!saved.loggedIn || !saved.canSave(place)) return null
  const on = saved.isSaved(place)
  const busy = saved.isBusy(place)
  return (
    <>
      <button
        type="button"
        className={['saved-heart', on ? 'saved-heart--on' : null, className].filter(Boolean).join(' ')}
        aria-label={on ? '보관함에서 삭제' : '보관함에 담기'}
        aria-pressed={on}
        aria-disabled={busy || undefined}
        onClick={(e) => {
          e.stopPropagation()
          e.preventDefault()
          saved.toggle(place)
        }}
      >
        <svg width="18" height="18" viewBox="0 0 18 18" aria-hidden="true">
          <path
            d="M9 15.3 3.2 9.6A3.6 3.6 0 0 1 8.3 4.5L9 5.2l.7-.7a3.6 3.6 0 0 1 5.1 5.1Z"
            fill={on ? 'currentColor' : 'none'}
            stroke="currentColor"
            strokeWidth="1.4"
            strokeLinejoin="round"
          />
        </svg>
      </button>
      {saved.dialog}
    </>
  )
}
