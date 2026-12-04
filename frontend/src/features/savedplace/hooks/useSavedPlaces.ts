// PLC-04-01 즐겨찾기(하트) 공통 로직. C의 장소 검색·상세 하트와 내 보관함(E-01)이 같이 쓴다.
// 쓰는 법:
//   const saved = useSavedPlaces()
//   <button aria-pressed={saved.isSaved(place)} disabled={saved.isBusy(place)} onClick={() => saved.toggle(place)}>하트</button>
//   {saved.dialog}   // 삭제 확인 창 자리 (한 화면에 한 번)
// 또는 그냥 components/SavedPlaceHeart.tsx를 쓴다.
// - 빈 하트 → 바로 담기(먼저 채워 보이고, 실패하면 되돌리고 "즐겨찾기에 넣지 못했어요. 다시 시도해 주세요.")
// - 채운 하트 → 확인 창 "보관함에 있는 장소예요. 삭제할까요?" [삭제] → "보관함에서 삭제 완료"
// - 처리 중에는 그 장소의 하트를 다시 누를 수 없다(잠금)
// - 담은 장소 키는 화면 전체가 하나를 같이 쓴다(검색 목록·상세·보관함 하트가 함께 바뀜). 로그인 회원이 바뀌면 다시 읽는다.
// - 장소 ID·장소명·위도·경도가 다 있는 카카오·구글 장소만 담을 수 있다(canSave). 주소 장소(ADDRESS)는 안 됨. 서버도 다시 검사
// - 비회원에게는 하트를 보여 주지 않는다(로그인 필요 API).
import { createElement, useCallback, useEffect, useState, useSyncExternalStore, type ReactNode } from 'react'
import { ApiError } from '../../../shared/api/client'
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog'
import { useToast } from '../../../shared/hooks/useToast'
import { useAuth } from '../../auth/hooks/useAuth'
import { placeKey, type PlaceResponse } from '../../place/api/placeApi'
import { getSavedPlaceKeys, savePlace, unsavePlace } from '../api/savedPlaceApi'

const SAVE_FAILED = '즐겨찾기에 넣지 못했어요. 다시 시도해 주세요.' // PLC-04-01 저장 실패
const DELETE_FAILED = '삭제하지 못했어요. 다시 시도해 주세요.' // 정의서에 삭제 실패 문구가 없어 다른 화면과 같은 문구
const DELETE_CONFIRM = '보관함에 있는 장소예요. 삭제할까요?' // PLC-04-01·02
const DELETED = '보관함에서 삭제 완료' // PLC-04-01·02

// ===== 화면 전체가 같이 쓰는 저장소 (담은 장소 키·처리 중 키) =====
interface Snapshot {
  keys: ReadonlySet<string>
  busy: ReadonlySet<string>
}

let snapshot: Snapshot = { keys: new Set(), busy: new Set() }
let loadedFor: number | null = null // 키를 읽은 회원
const listeners = new Set<() => void>()

function setSnapshot(next: Partial<Snapshot>) {
  snapshot = { ...snapshot, ...next }
  listeners.forEach((l) => l())
}

function subscribe(listener: () => void) {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

function withKey(set: ReadonlySet<string>, key: string, on: boolean): Set<string> {
  const next = new Set(set)
  if (on) next.add(key)
  else next.delete(key)
  return next
}

function loadKeys(memberId: number) {
  if (loadedFor === memberId) return
  loadedFor = memberId
  getSavedPlaceKeys()
    .then((res) => {
      if (loadedFor === memberId) setSnapshot({ keys: new Set(res.keys) })
    })
    .catch(() => {
      // 하트 표시만 못 하는 것이라 안내 없이 빈 하트로 둔다. 다음 화면에서 다시 읽게 비워 둠
      if (loadedFor === memberId) loadedFor = null
    })
}

/** 담을 수 있는 장소인지: provider(카카오·구글)·장소 ID·장소명·위도·경도가 모두 있을 때만 */
export function canSavePlace(place: Pick<PlaceResponse, 'provider' | 'placeId' | 'placeName' | 'lat' | 'lng'>): boolean {
  return (
    place.provider !== 'ADDRESS' &&
    !!place.placeId &&
    !!place.placeName?.trim() &&
    place.lat !== null &&
    place.lng !== null
  )
}

export interface UseSavedPlacesOptions {
  /** 삭제가 끝난 뒤 (내 보관함 화면이 카드를 뺄 때) */
  onRemoved?: (key: string) => void
}

export interface UseSavedPlacesResult {
  loggedIn: boolean // 비회원이면 하트를 숨긴다
  canSave: (place: PlaceResponse) => boolean
  isSaved: (place: PlaceResponse) => boolean
  isBusy: (place: PlaceResponse) => boolean
  toggle: (place: PlaceResponse) => void
  remove: (place: PlaceResponse) => void // 삭제 확인 창 열기 (하트 조건과 관계없이, 보관함 화면의 정보 없는 줄용)
  dialog: ReactNode // 삭제 확인 창. 화면 어딘가에 {dialog}로 둔다
}

export function useSavedPlaces(options: UseSavedPlacesOptions = {}): UseSavedPlacesResult {
  const { onRemoved } = options
  const { member } = useAuth()
  const toast = useToast()
  const current = useSyncExternalStore(subscribe, () => snapshot)
  const [pending, setPending] = useState<PlaceResponse | null>(null) // 삭제 확인 중인 장소
  const memberId = member?.memberId ?? null

  useEffect(() => {
    if (memberId === null) {
      if (loadedFor !== null) {
        loadedFor = null
        setSnapshot({ keys: new Set(), busy: new Set() })
      }
      return
    }
    loadKeys(memberId)
  }, [memberId])

  const isSaved = useCallback((place: PlaceResponse) => current.keys.has(placeKey(place)), [current])
  const isBusy = useCallback((place: PlaceResponse) => current.busy.has(placeKey(place)), [current])

  const add = useCallback(
    async (place: PlaceResponse) => {
      const key = placeKey(place)
      setSnapshot({ keys: withKey(snapshot.keys, key, true), busy: withKey(snapshot.busy, key, true) })
      try {
        await savePlace(place)
      } catch (e) {
        setSnapshot({ keys: withKey(snapshot.keys, key, false) })
        if (e instanceof ApiError && e.status === 401) return // 로그인 화면 이동은 client.ts가 한다
        // 500개가 차 있으면 서버 문구 "보관함에는 최대 500개까지 담을 수 있어요."
        const message = e instanceof ApiError && e.code === 'SAVED_PLACE_LIMIT' ? e.message : SAVE_FAILED
        toast.show({ message, type: 'error' })
      } finally {
        setSnapshot({ busy: withKey(snapshot.busy, key, false) })
      }
    },
    [toast],
  )

  const toggle = useCallback(
    (place: PlaceResponse) => {
      if (!canSavePlace(place)) return
      const key = placeKey(place)
      if (snapshot.busy.has(key)) return // 처리 중 잠금
      if (snapshot.keys.has(key)) setPending(place)
      else void add(place)
    },
    [add],
  )

  const remove = useCallback((place: PlaceResponse) => {
    if (place.provider === 'ADDRESS' || !place.placeId) return
    if (snapshot.busy.has(placeKey(place))) return
    setPending(place)
  }, [])

  const confirmDelete = async () => {
    const place = pending
    if (!place || !place.placeId) return
    const key = placeKey(place)
    setSnapshot({ busy: withKey(snapshot.busy, key, true) })
    try {
      await unsavePlace(place.provider, place.placeId)
      setSnapshot({ keys: withKey(snapshot.keys, key, false) })
      setPending(null)
      toast.show({ message: DELETED })
      onRemoved?.(key)
    } catch (e) {
      setPending(null)
      if (!(e instanceof ApiError && e.status === 401)) toast.show({ message: DELETE_FAILED, type: 'error' })
    } finally {
      setSnapshot({ busy: withKey(snapshot.busy, key, false) })
    }
  }

  const deleting = pending !== null && current.busy.has(placeKey(pending))
  const dialog = createElement(ConfirmDialog, {
    open: pending !== null,
    message: DELETE_CONFIRM,
    confirmLabel: '삭제',
    cancelLabel: '취소',
    confirmLoading: deleting,
    onConfirm: () => void confirmDelete(),
    onCancel: () => setPending(null),
  })

  return { loggedIn: memberId !== null, canSave: canSavePlace, isSaved, isBusy, toggle, remove, dialog }
}
