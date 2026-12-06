/*
 * A-17 커뮤니티 이용 제한 안내 띠 (ADM-01-04, Figma 6:1115). D가 커뮤니티 화면 맨 위에 <RestrictionBanner />로 넣는다.
 * - "커뮤니티 이용이 제한됐어요 · {사유} · 2026.11.09 오후 02:00 ~ 11.16 오후 02:00 (KST) · 기간 동안 보기만 할 수 있어요."
 *   종료가 올해가 아니면 종료에도 연도("~ 2027.01.05 오후 02:00 (KST)", 12/6 결정)
 * - [1:1 문의하기] → /cs/inquiries/new?restrictionId={제한 ID} (사유는 옮겨 쓰지 않음, 유형 '이용 제한 이의'는 D 화면이 고름)
 * - 로그인했을 때만 서버에 묻는다(커뮤니티는 비회원도 보므로 비회원이 부르면 401로 로그인 화면에 가 버림).
 * - 제한이 없거나 불러오지 못하면 띠를 그리지 않는다(정의서 '제한이 없으면 안내 띠를 표시하지 않음'). 관리자 메모는 받지 않는다.
 */
import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { Button } from '../../../shared/components/Button';
import { formatTime } from '../../../shared/utils/date';
import { REASON_LABELS } from '../../admin/api/adminApi';
import { useAuth } from '../../auth/hooks/useAuth';
import { getMyRestriction } from '../api/memberApi';
import type { MyRestriction } from '../api/memberApi';
import './RestrictionBanner.css';

const MSG_RESTRICTED = '커뮤니티 이용이 제한됐어요'; // ADM-01-04
const MSG_VIEW_ONLY = '기간 동안 보기만 할 수 있어요.'; // ADM-01-04

// "2026-11-09T14:00:00" → "2026.11.09 오후 02:00" (withYear=false면 "11.09 오후 02:00"). 서버 시각 = KST
function dateTimeText(dateTime: string, withYear: boolean): string {
  const [date = '', time = ''] = dateTime.split('T');
  const day = `${date.slice(5, 7)}.${date.slice(8, 10)}`;
  return `${withYear ? `${date.slice(0, 4)}.` : ''}${day} ${formatTime(time.slice(0, 5))}`;
}

/** 기간 "2026.11.09 오후 02:00 ~ 11.16 오후 02:00 (KST)". 종료가 올해가 아니면 종료에도 연도 */
function restrictionPeriodText(startsAt: string, endsAt: string | null, now: Date = new Date()): string {
  const end = endsAt ? ` ${dateTimeText(endsAt, Number(endsAt.slice(0, 4)) !== now.getFullYear())}` : '';
  return `${dateTimeText(startsAt, true)} ~${end} (KST)`;
}

export function RestrictionBanner() {
  const navigate = useNavigate();
  const { member } = useAuth();
  const memberId = member?.memberId ?? null;
  const [restriction, setRestriction] = useState<MyRestriction | null>(null);

  useEffect(() => {
    if (memberId === null) return;
    let active = true;
    getMyRestriction().then(
      (result) => {
        if (active) setRestriction(result);
      },
      () => {
        if (active) setRestriction(null); // 불러오지 못하면 띠 없음
      },
    );
    return () => {
      active = false;
    };
  }, [memberId]);

  if (memberId === null || restriction === null) return null;

  return (
    <div className="restriction-banner" role="status">
      {/* 디자인2 A-17: 왼쪽 주황 "!" (꾸밈) */}
      <span className="restriction-banner__mark" aria-hidden="true">
        !
      </span>
      <p className="restriction-banner__text">
        {MSG_RESTRICTED} · {REASON_LABELS[restriction.reasonCode]} ·{' '}
        {restrictionPeriodText(restriction.startsAt, restriction.endsAt)} · {MSG_VIEW_ONLY}
      </p>
      <Button
        variant="secondary"
        className="restriction-banner__action"
        onClick={() => navigate(`/cs/inquiries/new?restrictionId=${restriction.restrictionId}`)}
      >
        1:1 문의하기
      </Button>
    </div>
  );
}
