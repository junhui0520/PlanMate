// SUP-02 체크리스트 탭 (/trips/:tripId/checklist, 와이어프레임·피그마 '디자인' E-02)
// - 공동 체크리스트 카드: 오른쪽 위 "완료 / 전체", 표(항목 · 체크 인원 · 내 체크 · x), 맨 아래 입력칸 (SUP-02-01·02·03)
// - 개인별 체크리스트: 참여자마다 카드 한 장(내 카드가 맨 앞), "완료 n/m", 다른 사람 카드는 "보기만 가능" (SUP-02-04)
// - 조회 참여자: 공동 카드는 보기만(맨 아래 "보기만 가능"), 내 개인 카드는 추가·수정·삭제·체크 가능 (12/04 결정)
// - 체크는 화면에서 바로 바꾸고 저장. 실패하면 되돌리고 "바꾸지 못했어요. 다시 시도해 주세요."
// - 공동 삭제는 확인 창 "'{항목명}' 항목을 삭제할까요?", 개인 삭제는 바로
// - 다른 참여자가 바꾸면(COL-06-01, CHECKLIST_ITEM) 다시 불러옴
import { useEffect, useState } from 'react'
import { useParams } from 'react-router'
import { ApiError } from '../../../shared/api/client'
import { Button } from '../../../shared/components/Button'
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog'
import { EmptyState } from '../../../shared/components/EmptyState'
import { Loading } from '../../../shared/components/Loading'
import { useToast } from '../../../shared/hooks/useToast'
import { useTripChanges, useTripRejoined } from '../../collab/hooks/useTripSync'
import {
  addPersonalItem,
  addSharedItem,
  checkSharedItem,
  completePersonalItem,
  deleteItem,
  getChecklist,
  updateItem,
  type ChecklistData,
  type PersonalSection,
  type SharedItem,
} from '../api/checklistApi'
import { ChecklistForm } from './ChecklistForm'
import { ChecklistItem } from './ChecklistItem'
import './ChecklistPanel.css'

const LOAD_FAILED = '체크리스트를 불러오지 못했어요.' // SUP-02-01
const EMPTY = '준비물이나 할 일을 추가해 보세요.' // SUP-02-01
const FAILED = '바꾸지 못했어요. 다시 시도해 주세요.' // SUP-02-03·04
const CARD_COLORS = ['blue', 'purple', 'green', 'orange', 'pink'] // 참여자 카드 배경색 (경비 카드와 같은 순서, 내 카드가 첫 색)

// 서버가 보낸 안내 문구(권한 없음·200개 넘음 등)는 그대로, 그 밖에는 기본 문구
function errorText(e: unknown): string {
  return e instanceof ApiError && e.code && e.message ? e.message : FAILED
}

type State = { status: 'loading' } | { status: 'error' } | { status: 'done'; data: ChecklistData }

export default function ChecklistPanel() {
  const { tripId: tripIdParam } = useParams()
  const tripId = Number(tripIdParam)
  const toast = useToast()
  const [state, setState] = useState<State>({ status: 'loading' })
  const [reloadKey, setReloadKey] = useState(0)
  const [deleteTarget, setDeleteTarget] = useState<SharedItem | null>(null)
  const [deleting, setDeleting] = useState(false)

  useEffect(() => {
    let ignore = false
    getChecklist(tripId)
      .then((data) => {
        if (!ignore) setState({ status: 'done', data })
      })
      .catch(() => {
        if (!ignore) setState({ status: 'error' })
      })
    return () => {
      ignore = true
    }
  }, [tripId, reloadKey])

  // 빈 줄 없이 바로 다시 불러옴 (실패해도 지금 화면 유지)
  const refresh = () => {
    getChecklist(tripId)
      .then((data) => setState({ status: 'done', data }))
      .catch(() => undefined)
  }

  // COL-06-01 다른 참여자가 체크리스트를 바꿈 / 참여자·역할이 바뀌면 전체 인원·완료가 달라짐
  useTripChanges(Number.isFinite(tripId) ? tripId : null, (m) => {
    if (m.changeType === 'CHECKLIST_ITEM' || m.changeType === 'TRIP_INFO') refresh()
  })
  useTripRejoined(Number.isFinite(tripId) ? tripId : null, refresh)

  // 저장 요청 공통: 성공하면 받은 전체로 바꿈, 실패하면 안내 (before가 있으면 그 화면으로 되돌림)
  const run = async (request: () => Promise<ChecklistData>, before?: ChecklistData): Promise<boolean> => {
    try {
      const data = await request()
      setState({ status: 'done', data })
      return true
    } catch (e) {
      if (before) setState({ status: 'done', data: before })
      toast.show({ message: errorText(e), type: 'error' })
      return false
    }
  }

  if (state.status === 'loading') {
    return (
      <div className="checklist">
        <Loading count={3} />
      </div>
    )
  }

  if (state.status === 'error') {
    return (
      <div className="checklist">
        <EmptyState
          message={LOAD_FAILED}
          action={
            <Button
              variant="secondary"
              onClick={() => {
                setState({ status: 'loading' })
                setReloadKey((k) => k + 1)
              }}
            >
              다시 시도
            </Button>
          }
        />
      </div>
    )
  }

  const data = state.data
  const me = data.personal.find((p) => p.me)

  // SUP-02-03 공동 내 체크: 화면에서 바로 바꾸고 저장
  const toggleShared = (item: SharedItem, checked: boolean) => {
    const before = data
    const nextCount = item.checkedCount + (checked ? 1 : -1)
    // 아직 체크 안 한 사람: 체크하면 나를 빼고, 끄면 나를 넣음 (순서는 서버 응답이 오면 맞춰짐)
    const nextUnchecked = checked
      ? item.unchecked.filter((m) => m.memberId !== data.myMemberId)
      : me
        ? [...item.unchecked, { memberId: me.memberId, nickname: me.nickname }]
        : item.unchecked
    setState({
      status: 'done',
      data: {
        ...data,
        shared: {
          ...data.shared,
          items: data.shared.items.map((i) =>
            i.itemId === item.itemId
              ? {
                  ...i,
                  checkedByMe: checked,
                  checkedCount: nextCount,
                  completed: nextCount >= i.memberCount && i.memberCount > 0,
                  unchecked: nextUnchecked,
                }
              : i,
          ),
        },
      },
    })
    void run(() => checkSharedItem(tripId, item.itemId, checked), before)
  }

  // SUP-02-04 내 개인 항목 체크
  const togglePersonal = (section: PersonalSection, itemId: number, checked: boolean) => {
    const before = data
    setState({
      status: 'done',
      data: {
        ...data,
        personal: data.personal.map((p) =>
          p.memberId === section.memberId
            ? { ...p, items: p.items.map((i) => (i.itemId === itemId ? { ...i, completed: checked } : i)) }
            : p,
        ),
      },
    })
    void run(() => completePersonalItem(tripId, itemId, checked), before)
  }

  const goDelete = async () => {
    const target = deleteTarget
    if (!target || deleting) return
    setDeleting(true)
    await run(() => deleteItem(tripId, target.itemId))
    setDeleting(false)
    setDeleteTarget(null)
  }

  return (
    <div className="checklist">
      {/* ===== 공동 체크리스트 ===== */}
      <section className="checklist-shared" aria-labelledby="checklist-shared-title">
        <div className="checklist-shared__head">
          <ClipboardIcon />
          <div className="checklist-shared__heading">
            <h2 id="checklist-shared-title" className="checklist-shared__title">
              공동 체크리스트
            </h2>
            <p className="checklist-shared__sub">모두가 체크하면 완료로 표시돼요.</p>
          </div>
          <span className="checklist-shared__progress" aria-label={`완료 ${data.shared.doneCount}개, 전체 ${data.shared.totalCount}개`}>
            {data.shared.doneCount} / {data.shared.totalCount}
          </span>
        </div>

        {data.shared.items.length === 0 ? (
          <p className="checklist-shared__empty">{EMPTY}</p>
        ) : (
          <>
            <div className="checklist-shared__columns" aria-hidden="true">
              <span>항목</span>
              <span className="checklist-item__count">체크 인원</span>
              <span className="checklist-item__box">{data.canEdit && me && <span className="checklist-me-chip">{me.nickname} (나)</span>}</span>
              <span className="checklist-item__remove" />
            </div>
            <ul className="checklist-shared__list">
              {data.shared.items.map((item) => (
                <ChecklistItem
                  key={item.itemId}
                  variant="shared"
                  content={item.content}
                  completed={item.completed}
                  checked={item.checkedByMe}
                  countText={`${item.checkedCount}/${item.memberCount}`}
                  unchecked={item.unchecked.map((m) => m.nickname)}
                  editable={data.canEdit}
                  onToggle={(checked) => toggleShared(item, checked)}
                  onSaveContent={(content) => run(() => updateItem(tripId, item.itemId, content))}
                  onDelete={() => setDeleteTarget(item)}
                />
              ))}
            </ul>
          </>
        )}

        {data.canEdit ? (
          <ChecklistForm
            placeholder="준비물이나 할 일 추가"
            label="공동 체크리스트 항목"
            onAdd={(content) => run(() => addSharedItem(tripId, content))}
          />
        ) : (
          <p className="checklist-shared__readonly">보기만 가능</p>
        )}
      </section>

      {/* ===== 개인별 체크리스트 ===== */}
      <section className="checklist-personal" aria-labelledby="checklist-personal-title">
        <h2 id="checklist-personal-title" className="checklist-personal__title">
          개인별 체크리스트
        </h2>
        <div className="checklist-personal__grid">
          {data.personal.map((section, index) => {
            const editable = section.me // 내 칸은 역할과 상관없이 바꿀 수 있음 (조회 참여자 포함, 12/04 결정)
            const color = CARD_COLORS[index % CARD_COLORS.length]
            return (
              <article
                key={section.memberId}
                className={`checklist-person checklist-person--${color}${section.me ? ' checklist-person--mine' : ''}`}
                aria-label={`${section.nickname} 개인 체크리스트`}
              >
                <div className="checklist-person__head">
                  <span className="checklist-person__name">
                    {section.nickname}
                    {section.me && ' (나)'}
                  </span>
                  <span className="checklist-person__progress">
                    완료 {section.items.filter((i) => i.completed).length}/{section.totalCount}
                  </span>
                </div>
                {section.items.length > 0 && (
                  <ul className="checklist-person__list">
                    {section.items.map((item) => (
                      <ChecklistItem
                        key={item.itemId}
                        variant="personal"
                        content={item.content}
                        completed={item.completed}
                        checked={item.completed}
                        editable={editable}
                        onToggle={(checked) => togglePersonal(section, item.itemId, checked)}
                        onSaveContent={(content) => run(() => updateItem(tripId, item.itemId, content))}
                        onDelete={() => void run(() => deleteItem(tripId, item.itemId))}
                      />
                    ))}
                  </ul>
                )}
                {editable ? (
                  <ChecklistForm
                    placeholder="내 준비물 추가"
                    label="내 개인 체크리스트 항목"
                    onAdd={(content) => run(() => addPersonalItem(tripId, content))}
                  />
                ) : (
                  <p className="checklist-person__readonly">보기만 가능</p>
                )}
              </article>
            )
          })}
        </div>
      </section>

      <ConfirmDialog
        open={deleteTarget !== null}
        message={deleteTarget ? `'${deleteTarget.content}' 항목을 삭제할까요?` : ''}
        confirmLabel="삭제"
        confirmLoading={deleting}
        confirmLoadingText="삭제 중..."
        onConfirm={() => void goDelete()}
        onCancel={() => setDeleteTarget(null)}
      />
    </div>
  )
}

// 공동 체크리스트 머리 아이콘 (피그마 E-02 클립보드)
function ClipboardIcon() {
  return (
    <svg className="checklist-shared__icon" width="24" height="24" viewBox="0 0 24 24" fill="none" aria-hidden="true">
      <rect x="5" y="4" width="14" height="17" rx="2" stroke="currentColor" strokeWidth="1.6" />
      <rect x="9" y="2.5" width="6" height="3" rx="1" stroke="currentColor" strokeWidth="1.6" />
      <path d="M9 13l2 2 4-4" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  )
}
