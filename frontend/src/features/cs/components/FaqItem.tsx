// ADM-03-01 FAQ 한 개: "Q. 질문" 한 줄 + 오른쪽 화살표. 누르면 바로 아래로 "A. 답변"이 펼쳐지고, 다시 누르면 접힘.
// 오른쪽 표시는 디자인2 E-04대로: 접힘 = +, 펼침 = −.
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
          <path d="M3 8h10" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" />
          {!open && <path d="M8 3v10" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" />}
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
