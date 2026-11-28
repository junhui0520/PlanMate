/*
 * B-02 여행 만들기 화면 (TRP-01-01~03). 주소: /trips/new
 * 지금은 2단계(도시 검색)까지만 있다. 제목·인원·기간·만들기 버튼은 다음 단계에서 채운다.
 */
import { useState } from 'react';
import { CitySearch } from '../components/CitySearch';
import type { SelectedCity } from '../components/CitySearch';
import './TripCreatePage.css';

export function TripCreatePage() {
  const [city, setCity] = useState<SelectedCity | null>(null);

  return (
    <section className="trip-create">
      <h1 className="trip-create__title">여행 만들기</h1>
      <CitySearch city={city} onCityChange={setCity} />
    </section>
  );
}