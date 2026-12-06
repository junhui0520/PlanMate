/*
 * A-23·24 관리자 신고 상세·처리·처리 결과·관리자 비공개 해제 (ADM-02-02·03·04, /admin/reports/:reportId, Figma 6:1704·6:1785).
 * - 맨 위 [← 신고 목록](목록 조건 state.from 복원), 제목 "신고 상세"
 * - 왼쪽 "신고 내용": "대상: 공개 게시물 · 사유: 개인정보 노출", "상세: …"(기타), 접수 시각·상태,
 *   "신고자(관리자 전용): 회원 ID 14 · 닉네임"(회원 ID가 없으면 "회원 ID - · 탈퇴한 회원", 12/6 결정)
 * - 오른쪽 "대상 현재 내용 (공개 콘텐츠만 미리보기)": 게시물(사진·제목·소개·작성자·공개 상태) / 댓글(내용·게시물·작성자·작성 시각·(수정됨))
 *   대상이 지워졌으면 "대상이 삭제되어 현재 내용을 확인할 수 없어요.", 게시물이 신고 뒤 수정됐으면 "신고 이후 내용이 변경됐어요. …"
 * - 접수(RECEIVED)면 "처리": 대상에 맞는 결과만([게시물 관리자 비공개][기각] / [댓글 삭제][기각] / 삭제된 대상은 [대상 없음으로 종료]),
 *   처음엔 고르지 않음, "처리 사유"(5~500자, 0/500), [처리하기]는 결과·사유가 맞을 때만, 보내는 동안 잠금.
 *   댓글 삭제만 확인 창 "댓글을 삭제할까요? 삭제한 댓글은 되돌릴 수 없어요."(Figma에 없어 12/7 계획 문구)
 * - 완료(DONE)면 "처리 결과" [처리 완료] + "결과: …" / "사유: …" / "관리자: … · 처리 시각: …"(Figma A-24),
 *   해제 기록이 있으면 "관리자 비공개 해제"(소유자 비공개면 "· 비공개 유지") + 사유·관리자·시각
 * - canUnhide면 "관리자 비공개 해제" 구역(창 없이 상세 안, Figma A-24): "해제 사유"(5~500자) + [관리자 비공개 해제]
 * - 처리·해제가 ADMIN_REAUTH_REQUIRED면 재확인 창 → 성공하면 1번만 다시(useReauthAction). 성공하면 상세를 다시 읽고 토스트는 없다.
 *   대상이 바뀜·이미 처리됨·해제 상태 바뀜·삭제된 콘텐츠면 서버 문구를 상태 창으로 보여 주고 상세를 다시 읽는다.
 */
import { useEffect, useId, useState } from 'react';
import type { ChangeEvent } from 'react';
import { Link, useLocation, useParams } from 'react-router';
import { ApiError, toImageSrc } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Loading } from '../../../shared/components/Loading';
import { useToast } from '../../../shared/hooks/useToast';
import { formatDate, formatRecordedAt, formatTime } from '../../../shared/utils/date';
import { countChars, sliceChars } from '../../../shared/utils/validation';
import {
  DECISION_LABELS,
  getAdminReport,
  processReport,
  REPORT_REASON_LABELS,
  REPORT_REASON_MAX,
  REPORT_REASON_MIN,
  TARGET_LABELS,
  unhidePost,
} from '../api/adminApi';
import type { ReportDecision, ReportDetail, ReportPostPreview } from '../api/adminApi';
import { ReauthModal } from '../components/ReauthModal';
import { useReauthAction } from '../hooks/useReauthAction';
import './AdminMemberDetailPage.css';
import '../components/RestrictionModal.css';
import './AdminReportDetailPage.css';

// 안내 문구 (기능정의서 ADM-02-02·03·04)
const MSG_CHANGED = '신고 이후 내용이 변경됐어요. 현재 내용을 확인해 주세요.';
const MSG_TARGET_DELETED = '대상이 삭제되어 현재 내용을 확인할 수 없어요.';
const MSG_PROCESS_FAILED = '신고 처리를 완료하지 못했어요. 상태를 확인해 주세요.';
const MSG_INVALID = '입력값을 확인해 주세요.'; // 사유 5~500자 밖 (공통 INVALID_INPUT 문구)
const MSG_DELETE_CONFIRM = '댓글을 삭제할까요? 삭제한 댓글은 되돌릴 수 없어요.'; // Figma에 없어 12/7 계획 문구
// 화면 전용 (정의서에 없음): 연결 실패·서버 오류
const MSG_LOAD_FAILED = '신고 상세를 불러오지 못했어요.';
const MSG_SAVE_FAILED = '저장하지 못했어요. 다시 시도해 주세요.'; // 다른 화면과 같은 문구
const WITHDRAWN = '탈퇴한 회원';
// 이 코드면 신고·대상 상태가 바뀐 것이라 서버 문구를 보여 주고 상세를 다시 읽는다
const STATE_CHANGED = new Set([
  'REPORT_TARGET_CHANGED',
  'REPORT_ALREADY_PROCESSED',
  'UNHIDE_STATE_CHANGED',
  'UNHIDE_TARGET_GONE',
  'RESOURCE_NOT_ACCESSIBLE',
]);

type DetailState = { kind: 'loading' } | { kind: 'ready'; detail: ReportDetail } | { kind: 'failed'; message: string };
/** 처리·해제 실행 (성공·상태 바뀜이면 true) */
type Act = (action: () => Promise<unknown>, fallback: string) => Promise<boolean>;

// "2026-11-09T14:00:00" → "2026.11.09 오후 02:00" (서버 시각 = KST, 회원 상세와 같은 모양)
function dateTimeText(dateTime: string): string {
  const [date = '', time = ''] = dateTime.split('T');
  return `${formatDate(date).slice(0, 10)} ${formatTime(time.slice(0, 5))}`;
}

// 사유 5~500자 (앞뒤 공백 제외, 화면 글자 수는 코드 포인트)
function reasonValid(value: string): boolean {
  const length = countChars(value.trim());
  return length >= REPORT_REASON_MIN && length <= REPORT_REASON_MAX;
}

// 처리 결과 고르기: 대상에 맞는 것만 (삭제된 대상은 '대상 없음으로 종료'만)
function decisionsFor(detail: ReportDetail): Exclude<ReportDecision, 'UNHIDE'>[] {
  if (detail.targetDeleted) return ['GONE'];
  return detail.targetType === 'POST' ? ['HIDE', 'DISMISS'] : ['DELETE', 'DISMISS'];
}

export function AdminReportDetailPage() {
  const { reportId } = useParams();
  const location = useLocation();
  const toast = useToast();
  const id = Number(reportId);
  const [state, setState] = useState<DetailState>({ kind: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);
  const { runAction, reauthOpen, confirmReauth, cancelReauth } = useReauthAction();
  const backTo = `/admin/reports${(location.state as { from?: string } | null)?.from ?? ''}`;

  useEffect(() => {
    let active = true;
    getAdminReport(id).then(
      (detail) => {
        if (active) setState({ kind: 'ready', detail });
      },
      (error: unknown) => {
        if (!active || (error instanceof ApiError && error.status === 401)) return;
        const message = error instanceof ApiError && error.status > 0 && error.status < 500 && error.message ? error.message : MSG_LOAD_FAILED;
        setState({ kind: 'failed', message });
      },
    );
    return () => {
      active = false;
    };
  }, [id, reloadKey]);

  // 지금 화면을 둔 채 다시 읽는다
  const reload = () => setReloadKey((key) => key + 1);

  /** 처리·해제 실행. 성공·상태 바뀜이면 다시 읽고 true, 재확인 취소·그 밖 실패면 false(폼은 그대로) */
  const act = async (action: () => Promise<unknown>, fallback: string): Promise<boolean> => {
    try {
      const done = await runAction(action);
      if (done) reload();
      return done;
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) return false; // client.ts가 로그인 화면으로
      const message = e instanceof ApiError && e.code ? (e.fieldErrors[0]?.message ?? e.message) : '';
      toast.show({ message: message || fallback, type: 'error' });
      if (e instanceof ApiError && e.code && STATE_CHANGED.has(e.code)) {
        reload();
        return true;
      }
      return false;
    }
  };

  const back = (
    <Link to={backTo} className="admin-detail__back">
      ← 신고 목록
    </Link>
  );

  if (state.kind === 'loading') {
    return (
      <div className="admin-report">
        {back}
        <Loading variant="line" count={5} />
      </div>
    );
  }
  if (state.kind === 'failed') {
    return (
      <div className="admin-report">
        {back}
        <EmptyState
          message={state.message}
          action={
            <Button variant="secondary" onClick={() => { setState({ kind: 'loading' }); reload(); }}>
              다시 시도
            </Button>
          }
        />
      </div>
    );
  }

  const { detail } = state;
  return (
    <div className="admin-report">
      {back}
      <h1 className="admin-detail__name">신고 상세</h1>

      <div className="admin-report__columns">
        <section className="admin-detail__card admin-report__card">
          <h2 className="admin-detail__card-title">신고 내용</h2>
          <p className="admin-report__line">
            대상: {TARGET_LABELS[detail.targetType]}
            {detail.targetDeleted && ' (삭제된 대상)'} · 사유: {REPORT_REASON_LABELS[detail.reason]}
          </p>
          {detail.detail && <p className="admin-report__line admin-report__pre">상세: {detail.detail}</p>}
          <p className="admin-report__line">
            접수 시각: {dateTimeText(detail.createdAt)} · 상태: {detail.status === 'DONE' ? '완료' : '접수'}
          </p>
          <p className="admin-report__line">
            신고자(관리자 전용): 회원 ID {detail.reporter.memberId ?? '-'} ·{' '}
            {detail.reporter.memberId === null ? WITHDRAWN : detail.reporter.nickname}
          </p>
        </section>

        <section className="admin-detail__card admin-report__card">
          <h2 className="admin-detail__card-title">대상 현재 내용 (공개 콘텐츠만 미리보기)</h2>
          {detail.changedAfterReport && <p className="admin-report__notice">{MSG_CHANGED}</p>}
          {detail.targetDeleted && <p className="admin-report__notice">{MSG_TARGET_DELETED}</p>}
          {detail.post && <PostPreview post={detail.post} />}
          {detail.comment && (
            <div className="admin-report__preview">
              <p className="admin-report__content admin-report__pre">{detail.comment.content}</p>
              <p className="admin-report__line">게시물: {detail.comment.postTitle ?? '-'}</p>
              <p className="admin-report__line">
                작성자: {detail.comment.authorNickname} · 작성 시각: {dateTimeText(detail.comment.createdAt)}
                {detail.comment.edited && ' (수정됨)'}
              </p>
            </div>
          )}
        </section>
      </div>

      {detail.status === 'RECEIVED' && (
        <ProcessForm key={detail.reportId} detail={detail} act={act} />
      )}
      {detail.status === 'DONE' && <ResultSection detail={detail} />}
      {detail.canUnhide && detail.post && (
        <UnhideForm key={`unhide-${detail.post.postId}`} postId={detail.post.postId} act={act} />
      )}

      {reauthOpen && <ReauthModal onSuccess={confirmReauth} onCancel={cancelReauth} />}
    </div>
  );
}

// 게시물 지금 내용 (사진을 못 불러오면 회색 배경)
function PostPreview({ post }: { post: ReportPostPreview }) {
  const [imageFailed, setImageFailed] = useState(false);
  const src = toImageSrc(post.imageUrl);
  return (
    <div className="admin-report__preview">
      {src && !imageFailed ? (
        <img className="admin-report__image" src={src} alt="" onError={() => setImageFailed(true)} />
      ) : (
        <div className="admin-report__image is-empty" aria-hidden="true" />
      )}
      <p className="admin-report__content">{post.title}</p>
      {post.intro && <p className="admin-report__line admin-report__pre">{post.intro}</p>}
      <p className="admin-report__line">작성자: {post.authorNickname}</p>
      <p className="admin-report__line">
        공개 상태: {post.isPublic ? '공개' : '비공개'}
        {post.adminHidden && ' · 관리자 비공개'}
      </p>
    </div>
  );
}

// ADM-02-03 처리 (접수 상태일 때만)
function ProcessForm({ detail, act }: { detail: ReportDetail; act: Act }) {
  const reasonId = useId();
  const choices = decisionsFor(detail);
  const [decision, setDecision] = useState<Exclude<ReportDecision, 'UNHIDE'> | null>(null);
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);
  const [confirmOpen, setConfirmOpen] = useState(false);
  const invalid = reason.trim() !== '' && !reasonValid(reason);
  const ready = decision !== null && reasonValid(reason);

  const submit = async () => {
    if (!ready || busy || decision === null) return;
    setBusy(true);
    const done = await act(
      () => processReport(detail.reportId, {
        decision,
        reason: reason.trim(),
        expectedUpdatedAt: detail.post ? detail.post.updatedAt : null,
      }),
      MSG_PROCESS_FAILED,
    );
    if (!done) setBusy(false); // 성공이면 상세를 다시 읽어 이 폼이 사라진다
  };

  return (
    <section className="admin-report__section">
      <h2 className="admin-detail__subtitle">처리</h2>
      <div className="admin-modal__chips" role="radiogroup" aria-label="처리 결과">
        {choices.map((value) => (
          <Button
            key={value}
            variant={decision === value ? 'primary' : 'secondary'}
            role="radio"
            aria-checked={decision === value}
            disabled={busy}
            onClick={() => setDecision(value)}
          >
            {DECISION_LABELS[value]}
          </Button>
        ))}
      </div>
      <ReasonField id={reasonId} label="처리 사유" value={reason} onChange={setReason} disabled={busy} invalid={invalid} />
      <div className="admin-report__actions">
        <Button onClick={() => (decision === 'DELETE' ? setConfirmOpen(true) : void submit())} disabled={!ready} loading={busy}>
          처리하기
        </Button>
      </div>
      <ConfirmDialog
        open={confirmOpen}
        message={MSG_DELETE_CONFIRM}
        confirmLabel="삭제"
        onCancel={() => setConfirmOpen(false)}
        onConfirm={() => {
          setConfirmOpen(false);
          void submit();
        }}
      />
    </section>
  );
}

// ADM-02-03·04 처리 결과 (완료 상태)
function ResultSection({ detail }: { detail: ReportDetail }) {
  const { action, unhide } = detail;
  return (
    <section className="admin-report__section">
      <div className="admin-report__result-head">
        <h2 className="admin-detail__subtitle">처리 결과</h2>
        <span className="admin-detail__status">처리 완료</span>
      </div>
      {action && (
        <div className="admin-report__result">
          <p className="admin-report__line">결과: {DECISION_LABELS[action.decision]}</p>
          <p className="admin-report__line admin-report__pre">사유: {action.reason ?? '-'}</p>
          <p className="admin-report__line">
            관리자: {action.adminNickname ?? '-'} · 처리 시각: {formatRecordedAt(action.at)}
          </p>
        </div>
      )}
      {unhide && (
        <div className="admin-report__result">
          <p className="admin-report__line">
            {DECISION_LABELS.UNHIDE}
            {detail.post && !detail.post.isPublic && ' · 비공개 유지'}
          </p>
          <p className="admin-report__line admin-report__pre">사유: {unhide.reason ?? '-'}</p>
          <p className="admin-report__line">
            관리자: {unhide.adminNickname ?? '-'} · 처리 시각: {formatRecordedAt(unhide.at)}
          </p>
        </div>
      )}
    </section>
  );
}

// ADM-02-04 관리자 비공개 해제 (창 없이 상세 안, Figma A-24)
function UnhideForm({ postId, act }: { postId: number; act: Act }) {
  const reasonId = useId();
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);
  const invalid = reason.trim() !== '' && !reasonValid(reason);

  const submit = async () => {
    if (!reasonValid(reason) || busy) return;
    setBusy(true);
    const done = await act(() => unhidePost(postId, reason.trim()), MSG_SAVE_FAILED);
    if (!done) setBusy(false);
  };

  return (
    <section className="admin-report__section">
      <h2 className="admin-detail__subtitle">{DECISION_LABELS.UNHIDE}</h2>
      <ReasonField id={reasonId} label="해제 사유" value={reason} onChange={setReason} disabled={busy} invalid={invalid} />
      <div className="admin-report__actions">
        <Button variant="secondary" onClick={() => void submit()} disabled={!reasonValid(reason)} loading={busy}>
          관리자 비공개 해제
        </Button>
      </div>
    </section>
  );
}

// 사유 칸 (5~500자, "0/500", 500자에서 더 입력되지 않음, 벗어나면 "입력값을 확인해 주세요.")
function ReasonField({ id, label, value, onChange, disabled, invalid }: {
  id: string;
  label: string;
  value: string;
  onChange: (value: string) => void;
  disabled: boolean;
  invalid: boolean;
}) {
  return (
    <div className="pm-field admin-report__field">
      <label className="pm-field__label" htmlFor={id}>
        {label}
      </label>
      <textarea
        id={id}
        className="pm-field__input admin-modal__textarea"
        rows={4}
        placeholder={`${REPORT_REASON_MIN}~${REPORT_REASON_MAX}자`}
        value={value}
        disabled={disabled}
        aria-invalid={invalid || undefined}
        aria-describedby={invalid ? `${id}-error` : undefined}
        onChange={(event: ChangeEvent<HTMLTextAreaElement>) => onChange(sliceChars(event.target.value, REPORT_REASON_MAX))}
      />
      <span className="pm-field__count">
        {countChars(value)}/{REPORT_REASON_MAX}
      </span>
      {invalid && (
        <p id={`${id}-error`} className="pm-field__error" role="alert">
          {MSG_INVALID}
        </p>
      )}
    </div>
  );
}
