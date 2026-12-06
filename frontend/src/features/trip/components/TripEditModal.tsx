/*
 * 여행 설정 창 (TRP-02-02 여행 설정 메뉴, Figma B-09 소유자·B-10 참여자).
 * 화면 가운데 큰 창. 왼쪽 메뉴 [일반] [참여자 관리](처음 [일반]), 오른쪽에 고른 메뉴의 내용.
 * [일반]: 여행 정보 수정(TRP-03-01·03) / 여행 삭제(소유자만, TRP-05-01) / 여행 나가기(A, COL-04-01)
 * - 편집·조회 참여자: 여행 삭제 비활성 + "소유자만"
 * - 조회 참여자: 여행 정보 수정 칸과 [저장]도 비활성
 */
import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { ConfirmDialog } from '../../../shared/components/ConfirmDialog';
import { ParticipantPanel } from '../../participant/components/ParticipantPanel';
import { LeaveTripButton } from '../../participant/components/LeaveTripButton';
import { Modal } from '../../../shared/components/Modal';
import { useToast } from '../../../shared/hooks/useToast';
import { replaceControlChars } from '../../../shared/utils/validation';
import { getTimetable } from '../../schedule/api/scheduleApi';
import { changeTripPeriod, deleteTrip, getPeopleChangeCount, updateTripInfo } from '../api/tripApi';
import type { TripDetailResponse } from '../api/tripApi';
import { PeriodChangeModal } from './PeriodChangeModal';
import { TripForm } from './TripForm';
import type { TripFormErrors, TripFormSubmit, TripFormValue } from './TripForm';
import './TripEditModal.css';

// 안내 문구 (기능정의서 TRP-03-03 그대로)
const MSG_PERIOD_CHANGED = '기간 변경 완료';
const MSG_PERIOD_FAILED = '기간을 바꾸지 못했어요. 다시 시도해 주세요.';

// 복원 기능(TRP-05-02·03) 화면이 생기기 전에는 '7일 안에 복원할 수 있어요.' 문장을 빼고 표시 (TRP-05-01)
// 휴지통·복원 화면(TrashPage)이 생겨서 true
const RESTORE_READY = true;
const MSG_RESTORE_HINT = '7일 안에 복원할 수 있어요.';

// 안내 문구 (기능정의서 TRP-05-01 그대로)
const MSG_DELETE_FAILED = '삭제하지 못했어요. 다시 시도해 주세요.';
const msgDeleteConfirm = (memberCount: number) =>
  `삭제하면 참여자 ${memberCount}명이 이 여행을 볼 수 없고, 공개 중이면 공개 목록에서도 내려가요.` +
  (RESTORE_READY ? ` ${MSG_RESTORE_HINT}` : '');
const MSG_DELETED = '휴지통으로 이동 완료.' + (RESTORE_READY ? ` ${MSG_RESTORE_HINT}` : '');

// 서버 날짜 오류 코드 -> 기간 칸에 표시 (contracts/trip.yaml)
const PERIOD_ERROR_CODES = ['TRIP_END_DATE_BEFORE_START', 'TRIP_PERIOD_TOO_LONG', 'TRIP_START_DATE_OUT_OF_RANGE'];

type Menu = 'general' | 'members';

export interface TripEditModalProps {
  open: boolean;
  trip: TripDetailResponse;
  onClose: () => void;
  onTripChange: (trip: TripDetailResponse) => void; // 저장한 뒤 바뀐 여행 정보 (화면 위쪽·날짜 탭을 바로 바꿈)
}

export function TripEditModal({ open, trip, onClose, onTripChange }: TripEditModalProps) {
  const [menu, setMenu] = useState<Menu>('general');
  const navigate = useNavigate();
  const toast = useToast();
  const [deleteOpen, setDeleteOpen] = useState(false); // 여행 삭제 확인 창
  const [deleting, setDeleting] = useState(false);

  // TRP-05-01 [삭제]: 휴지통으로 옮기고 내 여행 목록으로 이동 + 안내 (3초)
  const confirmDelete = async () => {
    setDeleting(true);
    try {
      await deleteTrip(trip.tripId);
      toast.show({ message: MSG_DELETED });
      navigate('/trips');
    } catch (error) {
      setDeleting(false);
      setDeleteOpen(false);
      if (error instanceof ApiError && error.status === 401) return; // client.ts가 로그인 화면으로 보낸다
      // 소유자 아님("여행 삭제는 소유자만 할 수 있어요.") 등은 서버 문구 그대로, 없으면 실패 문구
      const message = error instanceof ApiError && error.message ? error.message : MSG_DELETE_FAILED;
      toast.show({ message, type: 'error' });
    }
  };

  return (
    <Modal open={open} size="lg">
      <div className="trip-settings">
        <div className="pm-modal__head">
          <h2 className="pm-modal__title">여행 설정</h2>
          <button type="button" className="pm-modal__close" aria-label="닫기" onClick={onClose}>
            <span aria-hidden="true">×</span>
          </button>
        </div>

        <div className="trip-settings__body">
          <nav className="trip-settings__menu" aria-label="여행 설정 메뉴">
            <button
              type="button"
              className={menu === 'general' ? 'trip-settings__menu-item is-active' : 'trip-settings__menu-item'}
              onClick={() => setMenu('general')}
            >
              일반
            </button>
            <button
              type="button"
              className={menu === 'members' ? 'trip-settings__menu-item is-active' : 'trip-settings__menu-item'}
              onClick={() => setMenu('members')}
            >
              참여자 관리
            </button>
          </nav>

          <div className="trip-settings__content">
            {menu === 'general' ? (
              <div className="trip-settings__general">
                <section className="trip-settings__section">
                  <div className="trip-settings__section-head">
                    <h3>여행 정보 수정</h3>
                    <span>소유자·편집 참여자</span>
                  </div>
                  {/* 저장해서 여행 정보가 바뀌면 입력칸을 새 값으로 다시 채운다 */}
                  <TripInfoForm
                    key={`${trip.title}|${trip.peopleCount}|${trip.startDate}|${trip.endDate}`}
                    trip={trip}
                    onTripChange={onTripChange}
                  />
                </section>

                <section className="trip-settings__section">
                  <div className="trip-settings__section-head">
                    <h3>여행 삭제</h3>
                    <span>소유자만</span>
                  </div>
                  <div className="trip-settings__row">
                    <p>여행을 휴지통으로 옮겨요.</p>
                    {/* 편집·조회 참여자는 비활성 (오른쪽 위 "소유자만") */}
                    <Button
                      variant="secondary"
                      className="trip-settings__delete"
                      disabled={trip.myRole !== 'OWNER'}
                      onClick={() => setDeleteOpen(true)}
                    >
                      여행 삭제
                    </Button>
                  </div>
                </section>

                <section className="trip-settings__section">
                  <div className="trip-settings__section-head">
                    <h3>여행 나가기</h3>
                  </div>
                  <div className="trip-settings__row">
                    <p>나가면 이 여행을 볼 수 없어요. 작성한 공동 내용은 남아요.</p>
                    {/* 여행 나가기 (A, COL-04-01): 소유자는 누르면 안내만 */}
                    <LeaveTripButton tripId={trip.tripId} myRole={trip.myRole} />
                  </div>
                </section>
              </div>
            ) : (
              // 참여자 관리 (A, COL-01·03 / 역할·내보내기·소유권 이전 COL-03-02·04·05는 A가 이어서 붙임)
              <ParticipantPanel tripId={trip.tripId} myRole={trip.myRole} />
            )}
          </div>
        </div>
      </div>

      <ConfirmDialog
        open={deleteOpen}
        // 소유자를 뺀 참여자 수 (서버가 A ParticipantService로 셈, 탈퇴 처리 중 회원 제외)
        message={msgDeleteConfirm(trip.otherParticipantCount)}
        confirmLabel="삭제"
        confirmLoading={deleting}
        confirmLoadingText="삭제 중..."
        onConfirm={confirmDelete}
        onCancel={() => setDeleteOpen(false)}
      />
    </Modal>
  );
}

// ===== [일반] > 여행 정보 수정 (TRP-03-01·03) =====

interface TripInfoFormProps {
  trip: TripDetailResponse;
  onTripChange: (trip: TripDetailResponse) => void;
}

// 지금 여행 값으로 입력칸을 채운다 (처음 열면 현재 값이 채워진 상태)
function initialValue(trip: TripDetailResponse): TripFormValue {
  return {
    title: trip.title,
    peopleCount: String(trip.peopleCount),
    period: { start: trip.startDate, end: trip.endDate },
  };
}

function TripInfoForm({ trip, onTripChange }: TripInfoFormProps) {
  const toast = useToast();
  const [value, setValue] = useState<TripFormValue>(() => initialValue(trip));
  const [submitting, setSubmitting] = useState(false);
  const [serverErrors, setServerErrors] = useState<TripFormErrors>({});
  const readOnly = trip.myRole === 'VIEWER';
  // TRP-03-03 기간 변경 확인 창: 바꿀 기간과 지금 일정의 방문 항목 수. null이면 닫힘
  const [periodConfirm, setPeriodConfirm] = useState<{ startDate: string; endDate: string; visitCount: number } | null>(
    null,
  );
  const [changingPeriod, setChangingPeriod] = useState(false);

  // 바뀐 칸 (제목은 저장될 모양으로 비교: 줄바꿈 -> 공백, 앞뒤 공백 제거)
  const infoChanged =
    replaceControlChars(value.title).trim() !== trip.title || Number(value.peopleCount) !== trip.peopleCount;
  const periodChanged = value.period.start !== trip.startDate || value.period.end !== trip.endDate;

  // TRP-03-01 3) 인원을 바꾸면 영향 안내: "1인 기준 경비 항목 n개의 금액이 다시 계산돼요." (n은 D가 셈, 0개면 안내 없음)
  const newPeople = Number(value.peopleCount);
  const peopleTarget =
    !readOnly && Number.isInteger(newPeople) && newPeople >= 1 && newPeople <= 20 && newPeople !== trip.peopleCount
      ? newPeople
      : null;
  const [peopleChangeCount, setPeopleChangeCount] = useState<{ people: number; count: number } | null>(null);
  useEffect(() => {
    if (peopleTarget === null) return;
    const controller = new AbortController();
    // 숫자를 빠르게 바꾸는 동안은 부르지 않고 멈춘 뒤 0.3초에 한 번 (실패하면 안내만 빠짐)
    const timer = window.setTimeout(() => {
      getPeopleChangeCount(trip.tripId, peopleTarget, controller.signal)
        .then((count) => setPeopleChangeCount({ people: peopleTarget, count }))
        .catch(() => undefined);
    }, 300);
    return () => {
      window.clearTimeout(timer);
      controller.abort();
    };
  }, [trip.tripId, peopleTarget]);
  const peopleNotice =
    peopleTarget !== null && peopleChangeCount?.people === peopleTarget && peopleChangeCount.count > 0
      ? `1인 기준 경비 항목 ${peopleChangeCount.count}개의 금액이 다시 계산돼요.`
      : undefined;

  const handleChange = (next: TripFormValue) => {
    setValue(next);
    setServerErrors({}); // 고치기 시작하면 서버 오류 문구는 지운다
  };

  // 실패 안내: 칸 오류는 칸 아래, 그 밖은 화면 아래 가운데 상태 창
  const showError = (error: unknown, fallback: string) => {
    if (!(error instanceof ApiError)) return;
    if (error.status === 401) return; // client.ts가 로그인 화면으로 보낸다
    if (error.code === 'INVALID_INPUT' && error.fieldErrors.length > 0) {
      const errors: TripFormErrors = {};
      for (const fieldError of error.fieldErrors) {
        if (fieldError.field === 'title' || fieldError.field === 'peopleCount') errors[fieldError.field] = fieldError.message;
        if (fieldError.field === 'startDate' || fieldError.field === 'endDate') errors.period = fieldError.message;
      }
      setServerErrors(errors);
      return;
    }
    if (error.code && PERIOD_ERROR_CODES.includes(error.code)) {
      setServerErrors({ period: error.message });
      return;
    }
    // 편집 권한 없음("편집 권한이 없어요.") 등은 서버 문구 그대로, 문구가 없으면 기능별 실패 문구
    const message = error.message || fallback;
    if (message) toast.show({ message, type: 'error' });
  };

  // [저장]: 제목·인원은 바로 저장하고, 기간이 바뀌었으면 이어서 기간 변경 확정 (TRP-03-01 4)
  const submit = async (form: TripFormSubmit) => {
    setSubmitting(true);
    try {
      if (infoChanged) {
        try {
          // 성공해도 안내 메시지 없음 (기준값 '성공 안내 메시지')
          onTripChange(await updateTripInfo(trip.tripId, { title: form.title, peopleCount: form.peopleCount }));
        } catch (error) {
          showError(error, '');
          return; // 제목·인원이 실패하면 기간은 바꾸지 않는다
        }
      }
      if (periodChanged) {
        // TRP-03-03 일정에 방문 항목이 n개 있으면 확인 창 [취소] [변경]을 먼저 띄운다. 0개면 바로 저장
        let visitCount: number;
        try {
          const timetable = await getTimetable(trip.tripId); // 지금 일정의 방문 항목 수 (여는 시점 값)
          visitCount = timetable.days.reduce((sum, day) => sum + day.visits.length, 0);
        } catch (error) {
          showError(error, MSG_PERIOD_FAILED);
          return;
        }
        if (visitCount > 0) {
          setPeriodConfirm({ startDate: form.startDate, endDate: form.endDate, visitCount });
          return; // [변경]을 누르기 전까지 기간은 바뀌지 않음
        }
        await savePeriod(form.startDate, form.endDate);
      }
    } finally {
      setSubmitting(false);
    }
  };

  // TRP-03-03 기간 저장 + 일정 비우기 (서버가 한 번에). 성공하면 "기간 변경 완료"(3초 뒤 자동으로 사라짐)
  const savePeriod = async (startDate: string, endDate: string) => {
    try {
      onTripChange(await changeTripPeriod(trip.tripId, { startDate, endDate }));
      toast.show({ message: MSG_PERIOD_CHANGED });
    } catch (error) {
      showError(error, MSG_PERIOD_FAILED); // 실패하면 일정은 그대로
    }
  };

  // 확인 창 [변경]: 저장이 끝나면 창을 닫는다(실패해도 닫고 안내)
  const confirmPeriodChange = async () => {
    if (!periodConfirm) return;
    setChangingPeriod(true);
    try {
      await savePeriod(periodConfirm.startDate, periodConfirm.endDate);
    } finally {
      setChangingPeriod(false);
      setPeriodConfirm(null);
    }
  };

  return (
    <>
      <TripForm
        value={value}
        onChange={handleChange}
        timezone={trip.city.timezone}
        serverErrors={serverErrors}
        submitLabel="저장"
        submittingLabel="저장 중..."
        submitting={submitting}
        onSubmit={submit}
        keepStart={trip.startDate}
        changed={infoChanged || periodChanged}
        readOnly={readOnly}
        peopleNotice={peopleNotice}
        submitAtRight
      />
      {/* TRP-03-03 [취소]: 창만 닫고 기간은 그대로(입력칸의 새 기간은 남아 있어 다시 [저장]할 수 있음) */}
      <PeriodChangeModal
        open={periodConfirm !== null}
        visitCount={periodConfirm?.visitCount ?? 0}
        changing={changingPeriod}
        onConfirm={() => void confirmPeriodChange()}
        onCancel={() => setPeriodConfirm(null)}
      />
    </>
  );
}
