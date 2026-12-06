import { useEffect, useId, useRef } from 'react';
import type { ReactNode } from 'react';
import { createPortal } from 'react-dom';

export interface ModalProps {
  open: boolean;
  title?: string;
  children: ReactNode;
  footer?: ReactNode;
  size?: 'sm' | 'md' | 'lg'; // sm·md = 폭 520·높이는 내용에 맞춤, lg = 600×680·내용만 스크롤 (디자인2)
  onClose?: () => void; // 넘기면 제목 줄 오른쪽 끝에 [×] 닫기 버튼 (디자인2 창 머리)
}

// 열린 팝업 수. 팝업 안에서 팝업을 열었다가 둘이 한꺼번에 닫혀도(뒤로가기 등)
// 마지막 팝업이 닫힐 때만 처음 값으로 되돌려, 화면 스크롤이 잠긴 채 남지 않게 한다.
let openModalCount = 0;
let overflowBeforeLock = '';

function lockBodyScroll() {
  if (openModalCount === 0) {
    overflowBeforeLock = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
  }
  openModalCount += 1;
}

function unlockBodyScroll() {
  openModalCount = Math.max(0, openModalCount - 1);
  if (openModalCount === 0) {
    document.body.style.overflow = overflowBeforeLock;
  }
}

/**
 * 공통 팝업 창. document.body에 그리고 배경을 어둡게 한다.
 * 열려 있는 동안 body 스크롤 잠금, 열릴 때 창 안으로 포커스 이동.
 * ESC·배경 클릭으로 닫지 않는다(문서에 없음). 닫기는 footer 버튼이나, onClose를 넘긴 창의 [×]로만.
 */
export function Modal({ open, title, children, footer, size = 'md', onClose }: ModalProps) {
  const titleId = useId();
  const dialogRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    lockBodyScroll();
    dialogRef.current?.focus();
    return unlockBodyScroll;
  }, [open]);

  if (!open) return null;

  return createPortal(
    <div className="pm-modal-backdrop">
      <div
        ref={dialogRef}
        className={`pm-modal pm-modal--${size}`}
        role="dialog"
        aria-modal="true"
        aria-labelledby={title ? titleId : undefined}
        tabIndex={-1}
      >
        {(title || onClose) && (
          <div className="pm-modal__head">
            {title && (
              <h2 id={titleId} className="pm-modal__title">
                {title}
              </h2>
            )}
            {onClose && (
              <button type="button" className="pm-modal__close" aria-label="닫기" onClick={onClose}>
                <span aria-hidden="true">×</span>
              </button>
            )}
          </div>
        )}
        <div className="pm-modal__body">{children}</div>
        {footer && <div className="pm-modal__footer">{footer}</div>}
      </div>
    </div>,
    document.body,
  );
}
