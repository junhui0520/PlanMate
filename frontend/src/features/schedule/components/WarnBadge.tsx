/*
 * SCH-04-01 시간 겹침 경고 아이콘 (디자인 1-12): 주황 원 + 흰 느낌표, 바깥 흰 테두리 1.5px.
 * 크기: 일정 카드 18px, 일차 칩 16px. 자리는 쓰는 쪽 CSS가 정한다(칸 오른쪽 위 모서리에 걸침).
 * 내용은 카드·칩의 title(마우스를 올리면 보임)로 알리므로 아이콘은 꾸밈(aria-hidden)
 */
import './WarnBadge.css';

export function WarnBadge({ size }: { size: 16 | 18 }) {
  return (
    <svg className="warn-badge" width={size} height={size} viewBox="0 0 18 18" aria-hidden="true">
      <circle className="warn-badge__circle" cx="9" cy="9" r="8.25" />
      <rect className="warn-badge__mark" x="8" y="4.25" width="2" height="6" rx="1" />
      <circle className="warn-badge__mark" cx="9" cy="13" r="1.1" />
    </svg>
  );
}
