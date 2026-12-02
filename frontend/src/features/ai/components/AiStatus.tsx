/*
 * 추천 생성 중·실패 창 (AIT-07-01).
 * - 생성 중: 진행 문구 "후보 장소 확인 중 -> 이동시간 확인 중 -> 시간표 만드는 중". [닫기]를 누르면 요청을 버린다(결과 저장 안 함)
 * - 실패: 창 안에 원인별 안내 + [다시 시도]. 실패해도 기존 일정은 그대로
 * TODO(4단계): 현재 단계 강조, 1분 간격 안내. 지금은 서버가 단계를 알려 주지 않아 세 단계를 함께 보인다
 * 확정 필요: 창 제목('AI 추천')
 */
import { Button } from '../../../shared/components/Button';
import { Modal } from '../../../shared/components/Modal';
import { AI_PROGRESS_STEPS } from '../api/aiApi';
import './AiPreview.css';

export interface AiStatusProps {
  /** 생성 중이면 null, 실패면 안내 문구 */
  failure: string | null;
  onRetry: () => void;
  onClose: () => void;
}

export function AiStatus({ failure, onRetry, onClose }: AiStatusProps) {
  return (
    <Modal
      open
      title="AI 추천"
      size="sm"
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            닫기
          </Button>
          {failure !== null && <Button onClick={onRetry}>다시 시도</Button>}
        </>
      }
    >
      {failure === null ? (
        <div className="ai-status" role="status" aria-live="polite">
          <p className="ai-status__steps">{AI_PROGRESS_STEPS.join(' -> ')}</p>
        </div>
      ) : (
        <p className="ai-status__error" role="alert">
          {failure}
        </p>
      )}
    </Modal>
  );
}
