/*
 * B-02 새 여행 만들기 화면 (TRP-01-01~03). 주소: /trips/new
 * - '여행 만들기' -> 서버 저장(처리 중 버튼 비활성 + '만드는 중...')
 * - 성공: 일정 화면(/trips/:tripId)으로 이동 + "여행 만들기 완료" 안내
 * - 실패: 화면에 머물고 입력값 유지. 칸 오류는 칸 아래, 그 밖은 위쪽에 안내
 * - 이미 3개: 안내 창 [구독 알아보기(준비 중)] [확인]
 */
import { useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import { ApiError } from '../../../shared/api/client';
import { Button } from '../../../shared/components/Button';
import { Modal } from '../../../shared/components/Modal';
import { useToast } from '../../../shared/hooks/useToast';
import { createTrip } from '../api/tripApi';
import { CitySearch } from '../components/CitySearch';
import type { SelectedCity } from '../components/CitySearch';
import { TripForm } from '../components/TripForm';
import type { TripFormErrors, TripFormSubmit, TripFormValue } from '../components/TripForm';
import './TripCreatePage.css';

// 처음 값: 인원 기본값 1 (기능정의서 TRP-01-01)
const INITIAL_VALUE: TripFormValue = { title: '', peopleCount: '1', period: { start: null, end: null } };

// 안내 문구 (기능정의서 TRP-01-01·03 그대로)
const MSG_CREATED = '여행 만들기 완료';
const MSG_CREATE_FAILED = '여행을 만들지 못했어요. 잠시 후 다시 시도해 주세요.';
const MSG_LIMIT =
  '참여 중인 여행을 포함해 여행은 최대 3개까지 가질 수 있어요. 기존 여행을 삭제하거나 나가면 더 만들 수 있어요.';

// 서버 날짜 오류 코드 -> 기간 칸에 표시 (contracts/trip.yaml)
const PERIOD_ERROR_CODES = ['TRIP_END_DATE_BEFORE_START', 'TRIP_PERIOD_TOO_LONG', 'TRIP_START_DATE_OUT_OF_RANGE'];

export function TripCreatePage() {
  const navigate = useNavigate();
  const toast = useToast();

  const [city, setCity] = useState<SelectedCity | null>(null);
  const [value, setValue] = useState<TripFormValue>(INITIAL_VALUE);
  const [submitting, setSubmitting] = useState(false);
  const [serverErrors, setServerErrors] = useState<TripFormErrors>({}); // 서버가 돌려준 칸 오류
  const [formError, setFormError] = useState<string>(); // 위쪽 오류 안내
  const [limitOpen, setLimitOpen] = useState(false); // 3개 초과 안내 창

  // 같은 요청 두 번 처리 방지 (조장님 안내: 동작 1번에 1개, 다시 시도할 때는 같은 값).
  // 성공할 때까지 같은 값을 쓴다 -> 응답만 못 받고 실제로는 만들어졌어도, 다시 누르면 새로 만들지 않고 그 여행을 돌려받는다
  const requestKey = useRef(crypto.randomUUID());

  // 입력을 고치면 서버가 줬던 오류는 지운다 (고친 값으로 다시 검사)
  const handleChange = (next: TripFormValue) => {
    setValue(next);
    setServerErrors({});
  };

  const handleSubmit = async (submit: TripFormSubmit) => {
    if (!city || submitting) return; // 처리 중에는 같은 요청을 다시 보내지 않는다
    setSubmitting(true);
    setServerErrors({});
    setFormError(undefined);
    try {
      const { tripId } = await createTrip({
        requestKey: requestKey.current,
        cityId: city.cityId,
        title: submit.title,
        startDate: submit.startDate,
        endDate: submit.endDate,
        peopleCount: submit.peopleCount,
      });
      toast.show({ message: MSG_CREATED }); // 성공 안내: 화면 아래 가운데, 3초 뒤 사라짐
      navigate(`/trips/${tripId}`); // 일정 화면(SCH-01)으로
    } catch (error) {
      handleCreateError(error);
      setSubmitting(false);
    }
  };

  // 실패 종류별로 어디에 보여 줄지 정한다
  const handleCreateError = (error: unknown) => {
    if (!(error instanceof ApiError)) {
      setFormError(MSG_CREATE_FAILED);
      return;
    }
    if (error.status === 401) {
      // 로그인이 필요함: 공통 처리(로그인 화면 이동)는 A가 client.ts에 등록한다 (ACC-07·ACC-02)
      return;
    }
    if (error.code === 'TRIP_LIMIT_EXCEEDED') {
      setLimitOpen(true);
      return;
    }
    if (error.code && PERIOD_ERROR_CODES.includes(error.code)) {
      setServerErrors({ period: error.message });
      return;
    }
    if (error.code === 'INVALID_INPUT' && error.fieldErrors.length > 0) {
      // 서버 칸 이름 -> 화면 칸: 날짜 두 칸은 '여행 기간' 한 칸
      const errors: TripFormErrors = {};
      for (const { field, message } of error.fieldErrors) {
        if (field === 'title') errors.title = message;
        else if (field === 'peopleCount') errors.peopleCount = message;
        else if (field === 'startDate' || field === 'endDate') errors.period = message;
      }
      setServerErrors(errors);
      if (Object.keys(errors).length === 0) setFormError(MSG_CREATE_FAILED);
      return;
    }
    // 저장 실패(TRIP_CREATE_FAILED)·네트워크 오류·그 밖: 입력값은 그대로 두고 위쪽에 안내
    setFormError(MSG_CREATE_FAILED);
  };

  return (
    <section className="trip-create">
      {/* 디자인2 B-02: 작은 "새 여행" + 큰 "어디로 떠나요?" */}
      <p className="trip-create__eyebrow">새 여행</p>
      <h1 className="trip-create__title">어디로 떠나요?</h1>

      {formError && (
        <p className="trip-create__error" role="alert">
          {formError}
        </p>
      )}

      <TripForm
        value={value}
        onChange={handleChange}
        timezone={city?.timezone ?? null}
        cityField={<CitySearch city={city} onCityChange={setCity} />}
        requiredMarks
        createLayout
        cityReady={city !== null}
        serverErrors={serverErrors}
        submitLabel="여행 만들기"
        submittingLabel="만드는 중..."
        submitting={submitting}
        onSubmit={handleSubmit}
      />

      {/* 생성 개수 초과 안내 창 (Figma B-02 확인 창). 구독은 후속 개발이라 '준비 중' */}
      <Modal
        open={limitOpen}
        size="sm"
        footer={
          <>
            <Button variant="secondary" disabled>
              구독 알아보기(준비 중)
            </Button>
            <Button onClick={() => setLimitOpen(false)}>확인</Button>
          </>
        }
      >
        {MSG_LIMIT}
      </Modal>
    </section>
  );
}