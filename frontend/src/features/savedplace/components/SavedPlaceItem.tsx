// PLC-04-02 보관함 카드 한 개: 1줄 장소명, 2줄 "카페 · 서울 마포구 ...", 오른쪽 채운 하트(누르면 삭제 확인)
// 구글 장소 정보를 다시 받지 못하면(이름 없음) 그 줄만 "장소 정보를 불러오지 못했어요." + [다시 시도].
// 이름이 없으면 하트 조건(이름·좌표)에 안 맞아 하트 대신 [삭제] 글자 버튼으로 지운다(같은 확인 창).
import { useState } from 'react'
import { Button } from '../../../shared/components/Button'
import { PLACE_CATEGORY_LABEL } from '../../place/api/placeApi'
import { refreshSavedPlace, type SavedPlaceItem as Item } from '../api/savedPlaceApi'
import { useSavedPlaces } from '../hooks/useSavedPlaces'
import SavedPlaceHeart from './SavedPlaceHeart'

export default function SavedPlaceItem({
  item,
  onRemoved,
  onRefreshed,
}: {
  item: Item
  onRemoved: (key: string) => void
  onRefreshed: (item: Item) => void
}) {
  const { place } = item
  const missing = !place.placeName
  const [retrying, setRetrying] = useState(false)
  const saved = useSavedPlaces({ onRemoved })

  if (missing) {
    // [다시 시도]: 이 줄만 다시 받기. 또 못 받으면 그대로 둔다
    const retry = async () => {
      if (retrying) return
      setRetrying(true)
      try {
        const next = await refreshSavedPlace(item.savedId)
        if (next.place.placeName) onRefreshed(next)
      } catch {
        // 다시 못 받으면 안내 줄과 버튼이 그대로 남는다
      } finally {
        setRetrying(false)
      }
    }
    return (
      <div className="saved-card saved-card--missing">
        <div className="saved-card__body">
          <p className="saved-card__name">장소 정보를 불러오지 못했어요.</p>
        </div>
        <Button variant="secondary" onClick={retry} disabled={retrying}>
          다시 시도
        </Button>
        <Button variant="text" onClick={() => saved.remove(place)} disabled={retrying || saved.isBusy(place)}>
          삭제
        </Button>
        {saved.dialog}
      </div>
    )
  }

  const sub = [place.category ? PLACE_CATEGORY_LABEL[place.category] : null, place.address].filter(Boolean).join(' · ')
  return (
    <div className="saved-card">
      <div className="saved-card__body">
        <p className="saved-card__name">{place.placeName}</p>
        {sub && <p className="saved-card__sub">{sub}</p>}
      </div>
      <SavedPlaceHeart place={place} className="saved-card__heart" onRemoved={onRemoved} />
    </div>
  )
}
