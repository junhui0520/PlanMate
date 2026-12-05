/*
 * A-18 관리자 회원 목록 (ADM-01-01, /admin/members).
 * - 검색 한 줄(회원 ID·닉네임·이메일) + 가입 유형 + 제한 상태, 오른쪽 검색 버튼 하나. 하나만 정해도 검색(Figma 12/4)
 * - 아무것도 정하지 않고 처음 열면 전체를 가입일 최신순 20명씩. 조건·페이지는 주소(쿼리)에 담아 상세에서 돌아와도 그대로
 * - 표: 닉네임 · 회원 ID · 가입 유형(칩) · 가입일 · 커뮤니티 제한 상태(제한 중/정상). 이메일 칸은 없다. 줄을 누르면 상세
 * 서버가 관리자인지 다시 확인한다(화면 보호 없음, 결정 8).
 */
import { useEffect, useState } from 'react';
import type { FormEvent } from 'react';
import { useLocation, useNavigate, useSearchParams } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import type { PageResponse } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Input } from '../../../shared/components/Input';
import { Loading } from '../../../shared/components/Loading';
import { formatDate } from '../../../shared/utils/date';
import { PROVIDER_LABELS, searchAdminMembers } from '../api/adminApi';
import type { AdminMember, MemberProvider, RestrictionFilter } from '../api/adminApi';
import { AdminPagination } from '../components/AdminPagination';
import './AdminMemberPage.css';

// 안내 문구 (기능정의서 ADM-01-01)
const MSG_EMPTY = '일치하는 회원이 없어요.';
const MSG_LOAD_FAILED = '회원 목록을 불러오지 못했어요.';
const KEYWORD_MAX = 100;

const PROVIDERS: MemberProvider[] = ['EMAIL', 'KAKAO', 'NAVER', 'GOOGLE'];
const RESTRICTION_LABELS: Record<RestrictionFilter, string> = { ALL: '전체', RESTRICTED: '제한 중', NORMAL: '정상' };

type ListState = { kind: 'loading' } | { kind: 'ready'; page: PageResponse<AdminMember> } | { kind: 'failed'; message: string };

// 주소 쿼리 → 검색 조건 (모르는 값은 기본값)
function readParams(params: URLSearchParams) {
  const provider = params.get('provider');
  const restriction = params.get('restriction');
  const page = Number(params.get('page') ?? '1');
  return {
    keyword: params.get('keyword') ?? '',
    provider: PROVIDERS.includes(provider as MemberProvider) ? (provider as MemberProvider) : undefined,
    restriction: (['ALL', 'RESTRICTED', 'NORMAL'] as const).find((r) => r === restriction) ?? 'ALL',
    page: Number.isInteger(page) && page >= 1 ? page - 1 : 0, // 주소는 1부터, 서버는 0부터
  };
}

// 가입일 "2026.03.02" (Figma A-18)
function joinedDate(dateTime: string): string {
  return formatDate(dateTime.slice(0, 10)).slice(0, 10);
}

export function AdminMemberPage() {
  const navigate = useNavigate();
  const location = useLocation();
  const [searchParams, setSearchParams] = useSearchParams();
  const current = readParams(searchParams);
  const [keyword, setKeyword] = useState(current.keyword);
  const [provider, setProvider] = useState<MemberProvider | ''>(current.provider ?? '');
  const [restriction, setRestriction] = useState<RestrictionFilter>(current.restriction);
  const [state, setState] = useState<ListState>({ kind: 'loading' });
  const [reloadKey, setReloadKey] = useState(0);

  const queryKey = searchParams.toString();
  useEffect(() => {
    let active = true;
    const search = readParams(new URLSearchParams(queryKey));
    searchAdminMembers({
      keyword: search.keyword.trim() || undefined,
      provider: search.provider,
      restriction: search.restriction,
      page: search.page,
    }).then(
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

  // 검색 버튼 하나: 조건을 주소에 담고 1페이지부터
  const submit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const next = new URLSearchParams();
    if (keyword.trim()) next.set('keyword', keyword.trim());
    if (provider) next.set('provider', provider);
    if (restriction !== 'ALL') next.set('restriction', restriction);
    setState({ kind: 'loading' });
    setSearchParams(next);
    setReloadKey((key) => key + 1); // 같은 조건으로 다시 눌러도 다시 읽는다
  };

  const goPage = (page: number) => {
    const next = new URLSearchParams(searchParams);
    if (page > 0) next.set('page', String(page + 1));
    else next.delete('page');
    setState({ kind: 'loading' });
    setSearchParams(next);
  };

  return (
    <div className="admin-members">
      <h1 className="admin-members__title">회원 관리</h1>
      <form className="admin-members__search" onSubmit={submit}>
        <Input
          value={keyword}
          onValueChange={setKeyword}
          placeholder="회원 ID·닉네임·이메일 검색"
          aria-label="회원 ID·닉네임·이메일 검색"
          maxChars={KEYWORD_MAX}
          overflow="block"
          autoComplete="off"
        />
        <select
          className="admin-members__select"
          value={provider}
          aria-label="가입 유형"
          onChange={(event) => setProvider(event.target.value as MemberProvider | '')}
        >
          <option value="">가입 유형: 전체</option>
          {PROVIDERS.map((p) => (
            <option key={p} value={p}>
              가입 유형: {PROVIDER_LABELS[p]}
            </option>
          ))}
        </select>
        <select
          className="admin-members__select"
          value={restriction}
          aria-label="제한 상태"
          onChange={(event) => setRestriction(event.target.value as RestrictionFilter)}
        >
          {(Object.keys(RESTRICTION_LABELS) as RestrictionFilter[]).map((r) => (
            <option key={r} value={r}>
              제한 상태: {RESTRICTION_LABELS[r]}
            </option>
          ))}
        </select>
        <Button type="submit" className="admin-members__search-button" aria-label="검색">
          <SearchIcon />
        </Button>
      </form>
      <p className="admin-members__sort">가입일 최신순</p>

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
          <table className="admin-members__table">
            <thead>
              <tr>
                <th>닉네임</th>
                <th>회원 ID</th>
                <th>가입 유형</th>
                <th>가입일</th>
                <th>커뮤니티 제한 상태</th>
              </tr>
            </thead>
            <tbody>
              {state.page.content.map((member) => (
                <tr
                  key={member.memberId}
                  tabIndex={0}
                  onClick={() => navigate(`/admin/members/${member.memberId}`, { state: { from: location.search } })}
                  onKeyDown={(event) => {
                    if (event.key === 'Enter') navigate(`/admin/members/${member.memberId}`, { state: { from: location.search } });
                  }}
                >
                  <td>{member.nickname}</td>
                  <td>{member.memberId}</td>
                  <td>
                    <span className="admin-members__chip">{PROVIDER_LABELS[member.provider]}</span>
                  </td>
                  <td>{joinedDate(member.joinedAt)}</td>
                  <td>
                    <span className={member.restricted ? 'admin-members__status is-restricted' : 'admin-members__status'}>
                      {member.restricted ? '제한 중' : '정상'}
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

function SearchIcon() {
  return (
    <svg width="18" height="18" viewBox="0 0 18 18" fill="none" aria-hidden="true">
      <circle cx="8" cy="8" r="5.5" stroke="currentColor" strokeWidth="2" />
      <path d="M12.2 12.2 16 16" stroke="currentColor" strokeWidth="2" strokeLinecap="round" />
    </svg>
  );
}
