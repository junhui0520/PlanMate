// PLC-04-02 보관함 카드 한 개: 1줄 장소명, 2줄 "카페 · 서울 마포구 ...", 오른쪽 채운 하트(누르면 삭제 확인)
// 구글 장소 정보를 다시 받지 못하면(이름 없음) 안내 글자만 보이고 삭제는 된다.
import { PLACE_CATEGORY_LABEL } from '../../place/api/placeApi'
import type { SavedPlaceItem as Item } from '../api/savedPlaceApi'
import SavedPlaceHeart from './SavedPlaceHeart'

export default function SavedPlaceItem({ item, onRemoved }: { item: Item; onRemoved: (key: string) => void }) {
  const { place } = item
  const missing = !place.placeName
  const sub = [place.category ? PLACE_CATEGORY_LABEL[place.category] : null, place.address].filter(Boolean).join(' · ')
  return (
    <div className={missing ? 'saved-card saved-card--missing' : 'saved-card'}>
      <div className="saved-card__body">
        <p className="saved-card__name">{missing ? '장소 정보를 불러오지 못했어요.' : place.placeName}</p>
        {!missing && sub && <p className="saved-card__sub">{sub}</p>}
      </div>
      <SavedPlaceHeart place={place} className="saved-card__heart" onRemoved={onRemoved} />
    </div>
  )
}
