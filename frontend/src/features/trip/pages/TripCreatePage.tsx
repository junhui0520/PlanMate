/*
 * B-02 새 여행 만들기 화면 (TRP-01-01~03). 주소: /trips/new
 * 지금은 입력과 검사까지 있다. '여행 만들기'를 눌렀을 때 서버 저장·이동은 5단계에서 채운다.
 */
import { useState } from 'react';
import { CitySearch } from '../components/CitySearch';
import type { SelectedCity } from '../components/CitySearch';
import { TripForm } from '../components/TripForm';
import type { TripFormSubmit, TripFormValue } from '../components/TripForm';
import './TripCreatePage.css';

// 처음 값: 인원 기본값 1 (기능정의서 TRP-01-01)
const INITIAL_VALUE: TripFormValue = { title: '', peopleCount: '1', period: { start: null, end: null } };

export function TripCreatePage() {
  const [city, setCity] = useState<SelectedCity | null>(null);
  const [value, setValue] = useState<TripFormValue>(INITIAL_VALUE);

  // TODO(5단계): 서버에 저장하고 일정 화면으로 이동
  const handleSubmit = (submit: TripFormSubmit) => {
    console.info('[5단계 전] 여행 만들기', { ...submit, cityId: city?.cityId });
  };

  return (
    <section className="trip-create">
      <h1 className="trip-create__title">새 여행 만들기</h1>
      <TripForm
        value={value}
        onChange={setValue}
        timezone={city?.timezone ?? null}
        cityField={<CitySearch city={city} onCityChange={setCity} />}
        cityReady={city !== null}
        submitLabel="여행 만들기"
        submittingLabel="만드는 중..."
        submitting={false}
        onSubmit={handleSubmit}
      />
    </section>
  );
}