// SUP-04-01 날짜별 일정표 PNG 저장 버튼 [이미지로 저장] (일정 화면 날짜 탭 근처, B 화면에 넣음)
// - 소유자·편집 참여자만 보임(권한 없음: 버튼 숨김). 그날 일정이 없으면 비활성
// - 누르면 저장된 일정을 다시 받아 화면 밖에 일정표를 그리고 PNG로 바로 내려받기(서버 저장 없음, 성공 안내 없음)
// - 처리 중: 버튼 비활성 + "이미지 만드는 중...", 실패: "이미지를 만들지 못했어요. 다시 시도해 주세요."
import { useEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { Button } from '../../../shared/components/Button'
import { useToast } from '../../../shared/hooks/useToast'
import { downloadPng, loadTicketData, pngFileName, type TicketData } from '../utils/exportPng'
import { ScheduleTicket } from './ScheduleTicket'

const FAILED = '이미지를 만들지 못했어요. 다시 시도해 주세요.'

interface ExportPngButtonProps {
  tripId: number
  dayNo: number // 지금 고른 일차
  canEdit: boolean // 소유자·편집 참여자
  hasVisits: boolean // 그날 방문 일정이 있는지
}

export function ExportPngButton({ tripId, dayNo, canEdit, hasVisits }: ExportPngButtonProps) {
  const toast = useToast()
  const [busy, setBusy] = useState(false)
  const [ticket, setTicket] = useState<TicketData | null>(null)
  const ticketRef = useRef<HTMLDivElement>(null)

  // 일정표를 그린 다음 PNG로 바꾼다
  useEffect(() => {
    const element = ticketRef.current
    if (!ticket || !element) return
    let cancelled = false
    const run = async () => {
      try {
        await document.fonts?.ready
        await downloadPng(element, pngFileName(ticket.title, ticket.dayNo))
      } catch {
        if (!cancelled) toast.show({ message: FAILED, type: 'error' })
      } finally {
        if (!cancelled) {
          setTicket(null)
          setBusy(false)
        }
      }
    }
    void run()
    return () => {
      cancelled = true
    }
  }, [ticket, toast])

  if (!canEdit) return null

  const start = async () => {
    if (busy) return
    setBusy(true)
    try {
      setTicket(await loadTicketData(tripId, dayNo))
    } catch {
      toast.show({ message: FAILED, type: 'error' })
      setBusy(false)
    }
  }

  return (
    <>
      <Button variant="secondary" loading={busy} loadingText="이미지 만드는 중..." disabled={!hasVisits} onClick={() => void start()}>
        이미지로 저장
      </Button>
      {ticket &&
        createPortal(
          // 화면 밖에 그림 (사용자에게는 보이지 않음)
          <div className="ticket-stage" aria-hidden="true">
            <ScheduleTicket ref={ticketRef} data={ticket} />
          </div>,
          document.body,
        )}
    </>
  )
}
