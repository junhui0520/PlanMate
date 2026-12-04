/*
 * PLC-05-01 [내 보관함에서 불러오기] 창 (후보 탭, 소유자·편집 참여자).
 * - 내 보관함 중 이 여행 도시와 같은 지도 제공자 + 도시 중심 100km 안 장소만, 최신순 10개씩
 *   (D getTripSavedPlaces가 걸러서 줌, 좌표 없는 장소는 그대로 옴. [더 보기]로 이어 받기)
 * - 장소마다 체크박스. 이미 후보인 장소는 '추가됨' 표시·선택 불가. 위에 "n개 선택", [추가]는 1개 이상 고를 때만 활성
 * - [취소] 없이 X로 닫음
 * - 구글 장소 정보를 다시 받지 못한 장소(이름·좌표 없음)는 후보에 넣을 수 없어 선택 불가 (D 보관함과 같은 문구)
 * - 후보에 넣어도 내 보관함은 바뀌지 않는다
 */
import { useEffect, useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Loading } from '../../../shared/components/Loading';
import { Modal } from '../../../shared/components/Modal';
import { PLACE_CATEGORY_LABEL, placeKey } from '../../place/api/placeApi';
import { getTripSavedPlaces } from '../../savedplace/api/savedPlaceApi';
import type { SavedPlaceItem } from '../../savedplace/api/savedPlaceApi';
import { addCandidate } from '../api/scheduleApi';
import type { CandidateResponse } from '../api/scheduleApi';
import './SavedPlaceImportModal.css';

const MSG_EMPTY = '이 여행 도시에 맞는 보관함 장소가 없어요.'; // 정의서에 없는 문구 (12/04 B, 확정 필요)
const MSG_LOAD_FAILED = '보관함을 불러오지 못했어요.'; // 정의서에 없는 문구 (12/04 B, 확정 필요)
const MSG_MISSING = '장소 정보를 불러오지 못했어요.'; // D 보관함 카드와 같은 문구

/** 불러오기 결과: 고른 수(n)와 실제로 넣은 수(m), 중간에 멈춘 이유(서버 문구) */
export interface ImportResult {
  selected: number;
  added: CandidateResponse[];
  skipped: number; // 그사이 이미 후보가 되어 건너뛴 수
  stoppedMessage: string | null; // 개수 초과·권한 없음 등으로 멈추면 서버 문구
}

interface SavedPlaceImportModalProps {
  open: boolean;
  tripId: number;
  candidateKeys: Set<string>; // 지금 후보의 장소 키 ("KAKAO:123")
  onClose: () => void;
  onDone: (result: ImportResult) => void;
}

type ListState =
  | { status: 'loading' }
  | { status: 'error' }
  | { status: 'done'; items: SavedPlaceItem[]; hasNext: boolean; loadingMore: boolean };

// 후보로 넣을 수 있는 보관 장소인지 (이름·좌표가 있어야 후보 추가 요청을 보낼 수 있음)
function canImport(item: SavedPlaceItem): boolean {
  const { place } = item;
  return (
    place.provider !== 'ADDRESS' &&
    place.placeId !== null &&
    !!place.placeName &&
    place.lat !== null &&
    place.lng !== null
  );
}

export function SavedPlaceImportModal({ open, tripId, candidateKeys, onClose, onDone }: SavedPlaceImportModalProps) {
  return (
    <Modal open={open} size="md">
      {/* 열 때마다 처음부터 다시 받는다 */}
      {open && <ImportBody tripId={tripId} candidateKeys={candidateKeys} onClose={onClose} onDone={onDone} />}
    </Modal>
  );
}

function ImportBody({ tripId, candidateKeys, onClose, onDone }: Omit<SavedPlaceImportModalProps, 'open'>) {
  const [list, setList] = useState<ListState>({ status: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);
  const [checked, setChecked] = useState<Set<number>>(new Set()); // 고른 savedId
  const [adding, setAdding] = useState(false);

  useEffect(() => {
    let ignore = false;
    getTripSavedPlaces(tripId)
      .then((page) => {
        if (!ignore) setList({ status: 'done', items: page.content, hasNext: page.hasNext, loadingMore: false });
      })
      .catch(() => {
        if (!ignore) setList({ status: 'error' });
      });
    return () => {
      ignore = true;
    };
  }, [tripId, reloadKey]);

  // [더 보기]: 마지막 장소의 savedId 다음부터 10개
  const loadMore = async () => {
    if (list.status !== 'done' || !list.hasNext || list.loadingMore) return;
    const last = list.items[list.items.length - 1];
    setList({ ...list, loadingMore: true });
    try {
      const page = await getTripSavedPlaces(tripId, last?.savedId);
      setList((prev) =>
        prev.status === 'done'
          ? { status: 'done', items: [...prev.items, ...page.content], hasNext: page.hasNext, loadingMore: false }
          : prev,
      );
    } catch {
      setList((prev) => (prev.status === 'done' ? { ...prev, loadingMore: false } : prev));
    }
  };

  const toggle = (savedId: number) => {
    setChecked((prev) => {
      const next = new Set(prev);
      if (next.has(savedId)) next.delete(savedId);
      else next.add(savedId);
      return next;
    });
  };

  // [추가]: 고른 장소를 하나씩 후보에 넣는다. 그사이 이미 후보가 된 장소는 건너뛰고,
  // 개수 초과·권한 없음처럼 더 넣을 수 없으면 거기서 멈춘다
  const submit = async () => {
    if (list.status !== 'done' || checked.size === 0 || adding) return;
    const targets = list.items.filter((item) => checked.has(item.savedId));
    setAdding(true);
    const added: CandidateResponse[] = [];
    let skipped = 0;
    let stoppedMessage: string | null = null;
    for (const { place } of targets) {
      if (place.provider === 'ADDRESS' || place.placeId === null || place.lat === null || place.lng === null) continue;
      try {
        added.push(
          await addCandidate(tripId, {
            provider: place.provider,
            placeId: place.placeId,
            placeName: place.placeName,
            address: place.address,
            lat: place.lat,
            lng: place.lng,
            category: place.category,
          }),
        );
      } catch (error) {
        if (error instanceof ApiError && error.code === 'CANDIDATE_DUPLICATE') {
          skipped += 1;
          continue;
        }
        if (error instanceof ApiError && error.status === 401) return; // client.ts가 로그인 화면으로 보낸다
        stoppedMessage = error instanceof ApiError && error.message ? error.message : null;
        break;
      }
    }
    setAdding(false);
    onDone({ selected: targets.length, added, skipped, stoppedMessage });
  };

  return (
    <div className="saved-import">
      <div className="saved-import__header">
        <h2 className="saved-import__title">내 보관함에서 불러오기</h2>
        <button type="button" className="saved-import__close" aria-label="닫기" onClick={onClose} disabled={adding}>
          ×
        </button>
      </div>

      {list.status === 'loading' && <Loading count={3} />}
      {list.status === 'error' && (
        <EmptyState
          message={MSG_LOAD_FAILED}
          action={
            <Button variant="secondary" onClick={() => setReloadKey((k) => k + 1)}>
              다시 시도
            </Button>
          }
        />
      )}
      {list.status === 'done' && list.items.length === 0 && <EmptyState message={MSG_EMPTY} />}

      {list.status === 'done' && list.items.length > 0 && (
        <>
          <p className="saved-import__count">{checked.size}개 선택</p>
          <ul className="saved-import__list">
            {list.items.map((item) => {
              const { place } = item;
              const inList = place.placeId !== null && candidateKeys.has(placeKey(place));
              const importable = canImport(item);
              const sub = [place.category ? PLACE_CATEGORY_LABEL[place.category] : null, place.address]
                .filter(Boolean)
                .join(' · ');
              return (
                <li key={item.savedId}>
                  <label className={`saved-import__item${!importable || inList ? ' is-disabled' : ''}`}>
                    <input
                      type="checkbox"
                      checked={checked.has(item.savedId)}
                      disabled={!importable || inList || adding}
                      onChange={() => toggle(item.savedId)}
                    />
                    <span className="saved-import__body">
                      <span className="saved-import__name">{importable ? place.placeName : MSG_MISSING}</span>
                      {importable && sub && <span className="saved-import__sub">{sub}</span>}
                    </span>
                    {inList && <span className="saved-import__added">추가됨</span>}
                  </label>
                </li>
              );
            })}
          </ul>
          {list.hasNext && (
            <Button variant="secondary" onClick={() => void loadMore()} loading={list.loadingMore}>
              더 보기
            </Button>
          )}
        </>
      )}

      <div className="saved-import__footer">
        <Button disabled={checked.size === 0} loading={adding} loadingText="추가 중..." onClick={() => void submit()}>
          추가
        </Button>
      </div>
    </div>
  );
}
