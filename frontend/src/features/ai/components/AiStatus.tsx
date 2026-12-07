/*
 * 추천 생성 중·실패 창 (AIT-07-01).
 * - 생성 중: 진행 문구 "후보 장소 확인 중 -> 이동시간 확인 중 -> 시간표 만드는 중", 서버가 알려 준 현재 단계 강조.
 *   [닫기]를 누르면 요청을 버린다(결과 저장 안 함)
 * - 실패: 창 안에 원인별 안내 + [다시 시도]. 실패해도 기존 일정은 그대로.
 *   1분이 지나지 않았으면 [다시 시도]를 누를 수 없다(서버도 막음, 남은 초는 조건 창 버튼 아래에 보임)
 * 모양은 디자인2 C-09: 단계마다 한 줄, 지난 단계 ✓ · 지금 단계 → 연파랑 줄 · 남은 단계 회색 줄
 */
import { Button } from '../../../shared/components/Button';
import { Modal } from '../../../shared/components/Modal';
import { AI_PROGRESS_STEPS } from '../api/aiApi';
import type { AiProgressStep } from '../api/aiApi';
import './AiPreview.css';

export interface AiStatusProps {
  /** 생성 중 지금 단계. 실패면 무시 */
  step: AiProgressStep;
  /** 생성 중이면 null, 실패면 안내 문구 */
  failure: string | null;
  /** 1분 간격: 다시 요청할 수 있을 때까지 남은 초 (0이면 [다시 시도] 가능) */
  waitSeconds: number;
  onRetry: () => void;
  onClose: () => void;
}

export function AiStatus({ step, failure, waitSeconds, onRetry, onClose }: AiStatusProps) {
  const currentIndex = AI_PROGRESS_STEPS.findIndex((item) => item.step === step);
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
          {failure !== null && (
            <Button onClick={onRetry} disabled={waitSeconds > 0}>
              다시 시도
            </Button>
          )}
        </>
      }
    >
      {failure === null ? (
        <div className="ai-status" role="status" aria-live="polite">
          {/* 디자인2 C-09: 단계마다 한 줄. 지난 단계 ✓, 지금 단계 → (연파랑 줄), 남은 단계 · (회색 줄) */}
          <ol className="ai-status__steps">
            {AI_PROGRESS_STEPS.map((item, index) => {
              const state = index < currentIndex ? 'is-done' : index === currentIndex ? 'is-current' : 'is-todo';
              return (
                <li
                  key={item.step}
                  className={`ai-status__step ${state}`}
                  aria-current={state === 'is-current' ? 'step' : undefined}
                >
                  <span className="ai-status__mark" aria-hidden="true">
                    {state === 'is-done' ? '✓' : state === 'is-current' ? '→' : '·'}
                  </span>
                  {item.label}
                </li>
              );
            })}
          </ol>
        </div>
      ) : (
        <p className="ai-status__error" role="alert">
          {failure}
        </p>
      )}
    </Modal>
  );
}
