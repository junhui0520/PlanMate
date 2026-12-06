/*
 * A-22 관리자 신고 목록 (ADM-02-01, /admin/reports, Figma 6:1600).
 * - 제목 "신고 관리", 탭 [접수][완료](처음 접수), "대상 유형: 전체 ▼"·"사유: 전체 ▼"(고르면 바로 1페이지부터 다시 읽음)
 * - "접수 오래된 순 · 20개씩", 표: 대상 유형 · 사유 · 접수 시각 · 상태 (신고 ID 칸 없음, 12/7 결정)
 *   대상이 지워졌으면 대상 유형 칸에 "· 삭제된 대상"을 붙인다. 접수 시각은 오늘 "오전 10:02", 올해 "11.08"(Figma, formatRecordedAt)
 * - 조건·페이지는 주소 ?status&targetType&reason&page (page는 주소 1부터, 서버 0부터 — 회원 목록과 같음).
 *   줄을 누르면 상세로 가며 지금 조건(location.search)을 state.from으로 넘겨 [목록으로]에서 복원한다.
 * - 빈 목록 "접수된 신고가 없어요.", 실패 "신고 목록을 불러오지 못했어요." + [다시 시도] (정의서 ADM-02-01)
 * 신고자 정보는 목록에 없다(상세에서 관리자만). 서버가 관리자인지 다시 확인한다.
 */
import { useEffect, useState } from 'react';
import { useLocation, useNavigate, useSearchParams } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import type { PageResponse } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Loading } from '../../../shared/components/Loading';
import { formatRecordedAt } from '../../../shared/utils/date';
import {
  getAdminReports,
  REPORT_REASON_LABELS,
  REPORT_REASONS,
  REPORT_TARGET_TYPES,
  TARGET_LABELS,
} from '../api/adminApi';
import type { ReportListItem, ReportReason, ReportStatus, ReportTargetType } from '../api/adminApi';
import { AdminPagination } from '../components/AdminPagination';
import './AdminMemberPage.css';
import './AdminReportPage.css';

// 안내 문구 (기능정의서 ADM-02-01)
const MSG_EMPTY = '접수된 신고가 없어요.';
const MSG_LOAD_FAILED = '신고 목록을 불러오지 못했어요.';
const MSG_DELETED = '삭제된 대상';

const TABS: { status: ReportStatus; label: string }[] = [
  { status: 'RECEIVED', label: '접수' },
  { status: 'DONE', label: '완료' },
];
const STATUS_LABELS: Record<ReportStatus, string> = { RECEIVED: '접수', DONE: '완료' };

type ListState = { kind: 'loading' } | { kind: 'ready'; page: PageResponse<ReportListItem> } | { kind: 'failed'; message: string };

// 주소 쿼리 → 조건 (모르는 값은 기본값)
function readParams(params: URLSearchParams) {
  const targetType = params.get('targetType');
  const reason = params.get('reason');
  const page = Number(params.get('page') ?? '1');
  return {
    status: (params.get('status') === 'DONE' ? 'DONE' : 'RECEIVED') as ReportStatus,
    targetType: REPORT_TARGET_TYPES.includes(targetType as ReportTargetType) ? (targetType as ReportTargetType) : undefined,
    reason: REPORT_REASONS.includes(reason as ReportReason) ? (reason as ReportReason) : undefined,
    page: Number.isInteger(page) && page >= 1 ? page - 1 : 0, // 주소는 1부터, 서버는 0부터
  };
}

export function AdminReportPage() {
  const navigate = useNavigate();
  const location = useLocation();
  const [searchParams, setSearchParams] = useSearchParams();
  const current = readParams(searchParams);
  const [state, setState] = useState<ListState>({ kind: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);

  const queryKey = searchParams.toString();
  useEffect(() => {
    let active = true;
    getAdminReports(readParams(new URLSearchParams(queryKey))).then(
      (page) => {
        if (active) setState({ kind: 'ready', page });
      },
      (error: unknown) => {
        if (!active || (error instanceof ApiError && error.status === 401)) return;
        // 관리자 아님·입력 오류는 서버 문구, 500·네트워크는 목록 실패 문구
        const message = error instanceof ApiError && error.status > 0 && error.status < 500 && error.message ? error.message : MSG_LOAD_FAILED;
        setState({ kind: 'failed', message });
      },
    );
    return () => {
      active = false;
    };
  }, [queryKey, reloadKey]);

  // 탭·필터를 바꾸면 조건을 주소에 담고 1페이지부터
  const change = (patch: Partial<{ status: ReportStatus; targetType: string; reason: string }>) => {
    const next = new URLSearchParams(searchParams);
    for (const [key, value] of Object.entries(patch)) {
      if (!value || (key === 'status' && value === 'RECEIVED')) next.delete(key);
      else next.set(key, value);
    }
    next.delete('page');
    if (next.toString() === searchParams.toString()) return;
    setState({ kind: 'loading' });
    setSearchParams(next);
  };

  const goPage = (page: number) => {
    const next = new URLSearchParams(searchParams);
    if (page > 0) next.set('page', String(page + 1));
    else next.delete('page');
    setState({ kind: 'loading' });
    setSearchParams(next);
  };

  const open = (reportId: number) => navigate(`/admin/reports/${reportId}`, { state: { from: location.search } });

  return (
    <div className="admin-reports">
      <h1 className="admin-members__title">신고 관리</h1>
      <div className="admin-reports__filters">
        <div className="admin-reports__tabs" role="tablist" aria-label="처리 상태">
          {TABS.map((tab) => (
            <button
              key={tab.status}
              type="button"
              role="tab"
              aria-selected={current.status === tab.status}
              className={current.status === tab.status ? 'admin-reports__tab is-active' : 'admin-reports__tab'}
              onClick={() => change({ status: tab.status })}
            >
              {tab.label}
            </button>
          ))}
        </div>
        <select
          className="admin-members__select"
          value={current.targetType ?? ''}
          aria-label="대상 유형"
          onChange={(event) => change({ targetType: event.target.value })}
        >
          <option value="">대상 유형: 전체</option>
          {REPORT_TARGET_TYPES.map((t) => (
            <option key={t} value={t}>
              대상 유형: {TARGET_LABELS[t]}
            </option>
          ))}
        </select>
        <select
          className="admin-members__select"
          value={current.reason ?? ''}
          aria-label="사유"
          onChange={(event) => change({ reason: event.target.value })}
        >
          <option value="">사유: 전체</option>
          {REPORT_REASONS.map((r) => (
            <option key={r} value={r}>
              사유: {REPORT_REASON_LABELS[r]}
            </option>
          ))}
        </select>
      </div>
      <p className="admin-members__sort">접수 오래된 순 · 20개씩</p>

      {state.kind === 'loading' && <Loading variant="line" count={5} />}
      {state.kind === 'failed' && (
        <EmptyState
          message={state.message}
          action={
            <Button variant="secondary" onClick={() => { setState({ kind: 'loading' }); setReloadKey((key) => key + 1); }}>
              다시 시도
            </Button>
          }
        />
      )}
      {state.kind === 'ready' && state.page.content.length === 0 && <EmptyState message={MSG_EMPTY} />}
      {state.kind === 'ready' && state.page.content.length > 0 && (
        <>
          <table className="admin-members__table admin-reports__table">
            <thead>
              <tr>
                <th>대상 유형</th>
                <th>사유</th>
                <th>접수 시각</th>
                <th>상태</th>
              </tr>
            </thead>
            <tbody>
              {state.page.content.map((report) => (
                <tr
                  key={report.reportId}
                  tabIndex={0}
                  onClick={() => open(report.reportId)}
                  onKeyDown={(event) => {
                    if (event.key === 'Enter') open(report.reportId);
                  }}
                >
                  <td>
                    {TARGET_LABELS[report.targetType]}
                    {report.targetDeleted && <span className="admin-reports__deleted"> · {MSG_DELETED}</span>}
                  </td>
                  <td>{REPORT_REASON_LABELS[report.reason]}</td>
                  <td>{formatRecordedAt(report.createdAt)}</td>
                  <td>
                    <span className={report.status === 'RECEIVED' ? 'admin-members__status is-restricted' : 'admin-members__status'}>
                      {STATUS_LABELS[report.status]}
                    </span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          <AdminPagination page={state.page.page} totalPages={state.page.totalPages} onChange={goPage} />
        </>
      )}
    </div>
  );
}
