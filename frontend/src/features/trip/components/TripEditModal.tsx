/*
 * 여행 설정 창 (TRP-02-02 여행 설정 메뉴, Figma B-09 소유자·B-10 참여자).
 * 화면 가운데 큰 창. 왼쪽 메뉴 [일반] [참여자 관리](처음 [일반]), 오른쪽에 고른 메뉴의 내용.
 * [일반]: 여행 정보 수정(TRP-03-01·03) / 여행 삭제(소유자만, TRP-05-01) / 여행 나가기(A, COL-04-01)
 * - 편집·조회 참여자: 여행 삭제 비활성 + "소유자만"
 * - 조회 참여자: 여행 정보 수정 칸과 [저장]도 비활성
 */
import { useState } from 'react';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { EmptyState } from '../../../shared/components/EmptyState';
import { Modal } from '../../../shared/components/Modal';
import { useToast } from '../../../shared/hooks/useToast';
import { replaceControlChars } from '../../../shared/utils/validation';
import { changeTripPeriod, updateTripInfo } from '../api/tripApi';
import type { TripDetailResponse } from '../api/tripApi';
import { TripForm } from './TripForm';
import type { TripFormErrors, TripFormSubmit, TripFormValue } from './TripForm';
import './TripEditModal.css';

// 안내 문구 (기능정의서 TRP-03-03 그대로)
const MSG_PERIOD_CHANGED = '기간 변경 완료';
const MSG_PERIOD_FAILED = '기간을 바꾸지 못했어요. 다시 시도해 주세요.';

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

  return (
    <Modal open={open} size="lg">
      <div className="trip-settings">
        <div className="trip-settings__header">
          <h2 className="trip-settings__title">여행 설정</h2>
          <button type="button" className="trip-settings__close" aria-label="닫기" onClick={onClose}>
            ×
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
              <>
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
                    {/* TODO(B): 여행 삭제(휴지통 이동, TRP-05-01). 지금은 소유자도 비활성 */}
                    <Button variant="secondary" disabled>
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
                    {/* TODO(A): 여행 나가기 (COL-04-01) */}
                    <Button variant="secondary" disabled>
                      여행 나가기
                    </Button>
                  </div>
                </section>
              </>
            ) : (
              // TODO(A): 참여자 관리 (초대 링크·참여자 목록·역할·소유권 이전, COL-01·03·04·05)
              <EmptyState message="참여자 관리 · COL-01·03·04·05 · A 파트 구현 예정" />
            )}
          </div>
        </div>
      </div>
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

  // 바뀐 칸 (제목은 저장될 모양으로 비교: 줄바꿈 -> 공백, 앞뒤 공백 제거)
  const infoChanged =
    replaceControlChars(value.title).trim() !== trip.title || Number(value.peopleCount) !== trip.peopleCount;
  const periodChanged = value.period.start !== trip.startDate || value.period.end !== trip.endDate;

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
        // TODO(B, SCH-01·02): 일정에 방문 항목이 n개 있으면 확인 창(PeriodChangeModal) [취소] [변경]을 먼저 띄운다.
        //  "기간을 바꿀까요? 일정에 있는 장소 n개가 모두 일정에서 빠져요. ..." 0개면 지금처럼 바로 저장 (TRP-03-03)
        try {
          onTripChange(await changeTripPeriod(trip.tripId, { startDate: form.startDate, endDate: form.endDate }));
          toast.show({ message: MSG_PERIOD_CHANGED }); // 3초 뒤 자동으로 사라짐
        } catch (error) {
          showError(error, MSG_PERIOD_FAILED);
        }
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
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
      onCancel={() => handleChange(initialValue(trip))}
    />
  );
}
