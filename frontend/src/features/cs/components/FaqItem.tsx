// ADM-03-01 FAQ 한 개: "Q. 질문" 한 줄 + 오른쪽 화살표. 누르면 바로 아래로 "A. 답변"이 펼쳐지고, 다시 누르면 접힘.
// 화살표는 Figma E-04(디자이너 변경)대로: 접힘 = 오른쪽 화살표, 펼침 = 아래 화살표.
// 답변은 줄바꿈 그대로, HTML은 글자로 보인다(React가 글자로 넣음).
import { useId } from 'react'
import type { FaqItemData } from '../api/csApi'

export default function FaqItem({ faq, open, onToggle }: { faq: FaqItemData; open: boolean; onToggle: () => void }) {
  const answerId = useId()
  return (
    <div className={open ? 'faq-item faq-item--open' : 'faq-item'}>
      <button type="button" className="faq-item__question" aria-expanded={open} aria-controls={answerId} onClick={onToggle}>
        <span className="faq-item__q">Q. {faq.question}</span>
        <svg className="faq-item__arrow" width="16" height="16" viewBox="0 0 16 16" aria-hidden="true">
          {open ? (
            <path d="M3.5 6l4.5 4.5L12.5 6" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" />
          ) : (
            <path d="M6 3.5l4.5 4.5L6 12.5" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" />
          )}
        </svg>
      </button>
      {open && (
        <div id={answerId} className="faq-item__answer">
          A. {faq.answer}
        </div>
      )}
    </div>
  )
}
