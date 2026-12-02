/*
 * AI 미리보기·비교를 그리는 전체 화면 창 (일정 화면 위 전체 창, AIT-05-01).
 * document.body에 그리고, 열려 있는 동안 뒤 화면 스크롤을 잠근다. ESC·바깥 클릭으로 닫지 않는다(공통 Modal과 같음).
 * top = 비교 화면처럼 미리보기 위에 한 겹 더 올릴 때
 */
import { useEffect, useRef } from 'react';
import type { ReactNode } from 'react';
import { createPortal } from 'react-dom';
import './AiPreview.css';

export interface AiOverlayProps {
  label: string; // 화면 읽기 프로그램용 창 이름
  top?: boolean;
  children: ReactNode;
}

export function AiOverlay({ label, top = false, children }: AiOverlayProps) {
  const ref = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const previousOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    ref.current?.focus();
    return () => {
      document.body.style.overflow = previousOverflow;
    };
  }, []);

  return createPortal(
    <div
      ref={ref}
      className={`ai-overlay${top ? ' ai-overlay--top' : ''}`}
      role="dialog"
      aria-modal="true"
      aria-label={label}
      tabIndex={-1}
    >
      {children}
    </div>,
    document.body,
  );
}
