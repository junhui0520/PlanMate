/*
 * 관리자 목록 페이지 번호 "‹ 1 2 3 ›" (Figma A-18). page는 0부터, 화면 번호는 1부터.
 * 번호는 지금 페이지 주변 최대 5개를 보여 준다. 한 페이지뿐이면 그리지 않는다.
 */
import './AdminPagination.css';

const WINDOW = 5;

export interface AdminPaginationProps {
  page: number; // 0부터
  totalPages: number;
  onChange: (page: number) => void;
}

export function AdminPagination({ page, totalPages, onChange }: AdminPaginationProps) {
  if (totalPages <= 1) return null;
  const start = Math.max(0, Math.min(page - Math.floor(WINDOW / 2), totalPages - WINDOW));
  const pages = Array.from({ length: Math.min(WINDOW, totalPages) }, (_, i) => start + i);
  return (
    <nav className="admin-pagination" aria-label="페이지">
      <button type="button" disabled={page <= 0} aria-label="이전 페이지" onClick={() => onChange(page - 1)}>
        ‹
      </button>
      {pages.map((p) => (
        <button
          key={p}
          type="button"
          className={p === page ? 'is-current' : undefined}
          aria-current={p === page ? 'page' : undefined}
          onClick={() => onChange(p)}
        >
          {p + 1}
        </button>
      ))}
      <button type="button" disabled={page >= totalPages - 1} aria-label="다음 페이지" onClick={() => onChange(page + 1)}>
        ›
      </button>
    </nav>
  );
}
