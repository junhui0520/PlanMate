package com.planmate.place.client;

import java.util.Objects;

/**
 * 외부 제공자(카카오·구글) 검색 호출 한 번의 결과 (PLC-01-01).
 * 성공이면 body가 있다(결과 0건이어도 성공). 실패면 body가 null이고, 호출 한도 초과(HTTP 429)인지 따로 표시한다.
 * 서비스가 이 값으로 '결과 없음'·'조회 실패'·'호출 한도 초과'를 나눈다(실패를 빈 결과로 보여주지 않음).
 */
public record ProviderCall<T>(T body, boolean rateLimited) {

    public static <T> ProviderCall<T> ok(T body) {
        return new ProviderCall<>(Objects.requireNonNull(body), false);
    }

    public static <T> ProviderCall<T> failed() {
        return new ProviderCall<>(null, false);
    }

    public static <T> ProviderCall<T> limited() {
        return new ProviderCall<>(null, true);
    }

    public boolean succeeded() {
        return body != null;
    }
}
