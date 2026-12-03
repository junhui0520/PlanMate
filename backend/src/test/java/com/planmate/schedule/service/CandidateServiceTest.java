package com.planmate.schedule.service;

import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.member.service.MemberService;
import com.planmate.notification.entity.Notification;
import com.planmate.notification.service.NotificationService;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.place.dto.PlaceResponse;
import com.planmate.place.service.PlaceDetailService;
import com.planmate.schedule.dto.CandidateAddRequest;
import com.planmate.schedule.dto.CandidateResponse;
import com.planmate.schedule.entity.TripCandidate;
import com.planmate.schedule.repository.TripCandidateRepository;
import com.planmate.schedule.repository.VisitRepository;
import com.planmate.trip.dto.TripBasicInfo;
import com.planmate.trip.entity.Trip;
import com.planmate.trip.repository.TripRepository;
import com.planmate.trip.service.TripService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

/**
 * PLC-05-01 후보 추가·삭제, 05-02 목록·배치 상태·보이는 카드 장소 정보, 05-03 필수 방문 확인.
 */
@ExtendWith(MockitoExtension.class)
class CandidateServiceTest {

    private static final Long TRIP_ID = 12L;
    private static final Long MEMBER_ID = 1L;

    @Mock
    private TripCandidateRepository tripCandidateRepository;
    @Mock
    private VisitRepository visitRepository;
    @Mock
    private TripRepository tripRepository;
    @Mock
    private TripService tripService;
    @Mock
    private TripAccessChecker tripAccessChecker;
    @Mock
    private PlaceDetailService placeDetailService;
    @Mock
    private SyncService syncService;
    @Mock
    private MemberService memberService;
    @Mock
    private NotificationService notificationService;

    @InjectMocks
    private CandidateService candidateService;

    private final BigDecimal lat = new BigDecimal("33.4507000");
    private final BigDecimal lng = new BigDecimal("126.5706000");

    // ===== PLC-05-01 추가 =====

    @Test
    void 카카오_장소는_이름_주소_좌표_카테고리를_저장하고_필수_아님_일정_없음으로_만든다() {
        givenTrip("KAKAO");
        givenSaveReturnsId(301L);
        given(memberService.findNickname(MEMBER_ID)).willReturn(Optional.of("지은"));

        CandidateResponse res = candidateService.add(TRIP_ID, MEMBER_ID, kakao("kakao-1", " 성산일출봉 "));

        TripCandidate saved = saved();
        assertThat(saved.getProvider()).isEqualTo("KAKAO");
        assertThat(saved.getPlaceName()).isEqualTo("성산일출봉");
        assertThat(saved.getAddress()).isEqualTo("제주 서귀포시");
        assertThat(saved.getCategory()).isEqualTo("ATTRACTION");
        assertThat(saved.getRequired()).isFalse();
        assertThat(saved.getAddedBy()).isEqualTo(MEMBER_ID);
        assertThat(saved.getFetchedAt()).isNotNull();
        assertThat(res.candidateId()).isEqualTo(301L);
        assertThat(res.scheduled()).isFalse();
        assertThat(res.addedByNickname()).isEqualTo("지은"); // "지은 추가"
        then(notificationService).should().notifyScheduleChanged(TRIP_ID, MEMBER_ID, Notification.TargetType.CANDIDATE,
                List.of(301L));
        // 다른 참여자 화면에 반영
        then(syncService).should().publishTripChange(TRIP_ID, ChangeType.CANDIDATE, List.of(301L), MEMBER_ID);
    }

    @Test
    void 구글_장소는_장소_ID와_좌표만_저장한다() {
        givenTrip("GOOGLE");
        givenSaveReturnsId(302L);

        candidateService.add(TRIP_ID, MEMBER_ID, new CandidateAddRequest(Provider.GOOGLE, "ChIJabc",
                "센소지", "도쿄 다이토구", lat, lng, Category.ATTRACTION));

        TripCandidate saved = saved();
        assertThat(saved.getProvider()).isEqualTo("GOOGLE");
        assertThat(saved.getPlaceId()).isEqualTo("ChIJabc");
        assertThat(saved.getLat()).isEqualTo(lat);
        assertThat(saved.getPlaceName()).isNull(); // 11/30 결정: 구글 이름·주소·카테고리는 저장하지 않음
        assertThat(saved.getAddress()).isNull();
        assertThat(saved.getCategory()).isNull();
    }

    @Test
    void 이미_후보인_장소면_중복_오류() {
        givenTrip("KAKAO");
        given(tripCandidateRepository.existsByTripIdAndProviderAndPlaceId(TRIP_ID, "KAKAO", "kakao-1")).willReturn(true);

        assertError(() -> candidateService.add(TRIP_ID, MEMBER_ID, kakao("kakao-1", "성산일출봉")), ErrorCode.CANDIDATE_DUPLICATE);
        then(tripCandidateRepository).should(never()).saveAndFlush(any());
    }

    @Test
    void 그사이_같은_장소가_들어가_유일_조건에_걸려도_중복_오류() {
        givenTrip("KAKAO");
        given(tripCandidateRepository.saveAndFlush(any())).willThrow(new DataIntegrityViolationException("UQ_TRIP_CANDIDATE_01"));

        assertError(() -> candidate("kakao-1"), ErrorCode.CANDIDATE_DUPLICATE);
        then(syncService).shouldHaveNoInteractions();
    }

    @Test
    void 후보가_이미_100개면_개수_초과_오류() {
        givenTrip("KAKAO");
        given(tripCandidateRepository.countByTripId(TRIP_ID)).willReturn(100L);

        assertError(() -> candidate("kakao-1"), ErrorCode.CANDIDATE_LIMIT_EXCEEDED);
        then(tripCandidateRepository).should(never()).saveAndFlush(any());
    }

    @Test
    void 개수를_세기_전에_여행_행을_잠근다() {
        givenTrip("KAKAO");
        givenSaveReturnsId(301L);

        candidate("kakao-1");

        then(tripRepository).should().findByIdForUpdate(TRIP_ID);
    }

    @Test
    void 국내_여행에_구글_장소는_넣을_수_없다() {
        given(tripService.findBasicInfo(TRIP_ID)).willReturn(Optional.of(basicInfo("KAKAO")));

        assertError(() -> candidateService.add(TRIP_ID, MEMBER_ID, new CandidateAddRequest(Provider.GOOGLE, "ChIJabc",
                null, null, lat, lng, null)), ErrorCode.INVALID_INPUT);
    }

    @Test
    void 이름_없는_카카오_장소는_넣을_수_없다() {
        given(tripService.findBasicInfo(TRIP_ID)).willReturn(Optional.of(basicInfo("KAKAO")));

        assertError(() -> candidateService.add(TRIP_ID, MEMBER_ID, kakao("kakao-1", "  ")), ErrorCode.INVALID_INPUT);
    }

    @Test
    void 조회_참여자는_후보를_추가할_수_없다() {
        willThrow(new BusinessException(ErrorCode.EDIT_PERMISSION_DENIED)).given(tripAccessChecker).requireEditor(TRIP_ID, MEMBER_ID);

        assertError(() -> candidate("kakao-1"), ErrorCode.EDIT_PERMISSION_DENIED);
        then(tripCandidateRepository).shouldHaveNoInteractions();
    }

    // ===== PLC-05-01 삭제 =====

    @Test
    void 일정에_없는_후보는_삭제하고_알린다() {
        TripCandidate candidate = stored(301L, "KAKAO");
        given(tripCandidateRepository.findByCandidateIdAndTripId(301L, TRIP_ID)).willReturn(Optional.of(candidate));

        candidateService.delete(TRIP_ID, MEMBER_ID, 301L);

        then(tripCandidateRepository).should().delete(candidate);
        then(syncService).should().publishTripChange(TRIP_ID, ChangeType.CANDIDATE, List.of(301L), MEMBER_ID);
        // 일정 변경 알림 (카드는 없어져서 점은 없고 알림함에만)
        then(notificationService).should().notifyScheduleChanged(TRIP_ID, MEMBER_ID, Notification.TargetType.CANDIDATE,
                List.of(301L));
    }

    @Test
    void 시간표에_이_장소_일정이_있으면_삭제할_수_없다() {
        given(tripCandidateRepository.findByCandidateIdAndTripId(301L, TRIP_ID)).willReturn(Optional.of(stored(301L, "KAKAO")));
        given(visitRepository.existsByCandidateId(301L)).willReturn(true);

        assertError(() -> candidateService.delete(TRIP_ID, MEMBER_ID, 301L), ErrorCode.CANDIDATE_IN_SCHEDULE);
        then(tripCandidateRepository).should(never()).delete(any());
    }

    @Test
    void 다른_여행의_후보나_이미_지운_후보면_접근_불가() {
        given(tripCandidateRepository.findByCandidateIdAndTripId(999L, TRIP_ID)).willReturn(Optional.empty());

        assertError(() -> candidateService.delete(TRIP_ID, MEMBER_ID, 999L), ErrorCode.RESOURCE_NOT_ACCESSIBLE);
    }

    // ===== PLC-05-02 목록 =====

    @Test
    void 목록은_후보_ID_내림차순이고_시간표에_있는_후보만_일정_있음() {
        given(tripCandidateRepository.findByTripIdOrderByCandidateIdDesc(TRIP_ID))
                .willReturn(List.of(stored(302L, "KAKAO"), stored(301L, "KAKAO")));
        given(visitRepository.findScheduledCandidateIds(TRIP_ID)).willReturn(Set.of(301L));

        List<CandidateResponse> list = candidateService.getCandidates(TRIP_ID, MEMBER_ID);

        assertThat(list).extracting(CandidateResponse::candidateId).containsExactly(302L, 301L);
        assertThat(list).extracting(CandidateResponse::scheduled).containsExactly(false, true);
        then(tripAccessChecker).should().requireParticipant(TRIP_ID, MEMBER_ID); // 조회 참여자도 볼 수 있음
        then(placeDetailService).shouldHaveNoInteractions(); // 목록에서는 구글을 부르지 않음
    }

    @Test
    void 목록에_추가한_사람_닉네임을_넣고_탈퇴한_회원은_비운다() {
        TripCandidate mine = stored(302L, "KAKAO");
        TripCandidate gone = stored(301L, "KAKAO");
        ReflectionTestUtils.setField(gone, "addedBy", 9L); // 탈퇴 처리 중인 회원
        given(tripCandidateRepository.findByTripIdOrderByCandidateIdDesc(TRIP_ID)).willReturn(List.of(mine, gone));
        given(visitRepository.findScheduledCandidateIds(TRIP_ID)).willReturn(Set.of());
        given(memberService.findNicknames(List.of(MEMBER_ID, 9L))).willReturn(Map.of(MEMBER_ID, "지은"));

        List<CandidateResponse> list = candidateService.getCandidates(TRIP_ID, MEMBER_ID);

        assertThat(list).extracting(CandidateResponse::addedByNickname).containsExactly("지은", null);
    }

    // ===== PLC-05-02 보이는 카드의 장소 정보 =====

    @Test
    void 구글_후보만_C에서_다시_받고_카카오는_저장값_그대로_넘긴_순서대로_돌려준다() {
        TripCandidate google = stored(302L, "GOOGLE");
        TripCandidate kakao = stored(301L, "KAKAO");
        given(tripCandidateRepository.findByTripIdAndCandidateIdIn(TRIP_ID, List.of(301L, 302L))).willReturn(List.of(google, kakao));
        given(visitRepository.findScheduledCandidateIds(TRIP_ID)).willReturn(Set.of());
        given(placeDetailService.getGooglePlaces(List.of("place-302")))
                .willReturn(List.of(googlePlace("place-302", "센소지", LocalDateTime.now())));

        List<CandidateResponse> list = candidateService.getPlaces(TRIP_ID, MEMBER_ID, List.of(301L, 302L));

        assertThat(list).extracting(CandidateResponse::candidateId).containsExactly(301L, 302L);
        assertThat(list.get(0).placeName()).isEqualTo("장소 301"); // 카카오: 저장된 이름
        assertThat(list.get(1).placeName()).isEqualTo("센소지"); // 구글: 다시 받은 이름
        assertThat(list.get(1).category()).isEqualTo(Category.ATTRACTION);
    }

    @Test
    void 구글에서_받아_오지_못한_후보는_이름이_비어_있다() {
        given(tripCandidateRepository.findByTripIdAndCandidateIdIn(TRIP_ID, List.of(302L))).willReturn(List.of(stored(302L, "GOOGLE")));
        given(visitRepository.findScheduledCandidateIds(TRIP_ID)).willReturn(Set.of());
        given(placeDetailService.getGooglePlaces(List.of("place-302")))
                .willReturn(List.of(new PlaceResponse(Provider.GOOGLE, "place-302", null, null, null, null, null, null)));

        CandidateResponse res = candidateService.getPlaces(TRIP_ID, MEMBER_ID, List.of(302L)).get(0);

        assertThat(res.placeName()).isNull(); // 화면: 이 카드에만 "장소 정보를 불러오지 못했어요." + [다시 시도]
        assertThat(res.lat()).isEqualTo(lat); // 저장된 좌표는 그대로
        then(tripCandidateRepository).should(never()).save(any());
    }

    @Test
    void 받은_지_30일이_지난_구글_좌표는_새_좌표로_바꿔_저장한다() {
        TripCandidate old = stored(302L, "GOOGLE");
        ReflectionTestUtils.setField(old, "fetchedAt", LocalDateTime.now().minusDays(31));
        given(tripCandidateRepository.findByTripIdAndCandidateIdIn(TRIP_ID, List.of(302L))).willReturn(List.of(old));
        given(visitRepository.findScheduledCandidateIds(TRIP_ID)).willReturn(Set.of());
        LocalDateTime fetchedAt = LocalDateTime.now();
        given(placeDetailService.getGooglePlaces(List.of("place-302")))
                .willReturn(List.of(googlePlace("place-302", "센소지", fetchedAt)));

        candidateService.getPlaces(TRIP_ID, MEMBER_ID, List.of(302L));

        assertThat(old.getLat()).isEqualTo(new BigDecimal("35.7147651"));
        assertThat(old.getFetchedAt()).isEqualTo(fetchedAt);
        then(tripCandidateRepository).should().save(old);
    }

    @Test
    void 받은_지_30일이_안_된_구글_좌표는_그대로_둔다() {
        given(tripCandidateRepository.findByTripIdAndCandidateIdIn(TRIP_ID, List.of(302L))).willReturn(List.of(stored(302L, "GOOGLE")));
        given(visitRepository.findScheduledCandidateIds(TRIP_ID)).willReturn(Set.of());
        given(placeDetailService.getGooglePlaces(List.of("place-302")))
                .willReturn(List.of(googlePlace("place-302", "센소지", LocalDateTime.now())));

        candidateService.getPlaces(TRIP_ID, MEMBER_ID, List.of(302L));

        then(tripCandidateRepository).should(never()).save(any());
    }

    @Test
    void 한_번에_101개를_넘기면_입력값_오류() {
        List<Long> ids = java.util.stream.LongStream.rangeClosed(1, 101).boxed().toList();

        assertError(() -> candidateService.getPlaces(TRIP_ID, MEMBER_ID, ids), ErrorCode.INVALID_INPUT);
        then(placeDetailService).should(never()).getGooglePlaces(anyList());
    }

    // ===== PLC-05-03 필수 방문 =====

    @Test
    void 별을_누르면_필수_방문으로_바꾸고_알린다() {
        TripCandidate candidate = stored(301L, "KAKAO");
        given(tripCandidateRepository.findByCandidateIdAndTripId(301L, TRIP_ID)).willReturn(Optional.of(candidate));

        candidateService.changeRequired(TRIP_ID, MEMBER_ID, 301L, true);

        assertThat(candidate.getRequired()).isTrue();
        then(syncService).should().publishTripChange(TRIP_ID, ChangeType.CANDIDATE, List.of(301L), MEMBER_ID);
        // 바뀐 항목 점: 다른 참여자에게 후보 변경 알림 (COL-06-01)
        then(notificationService).should().notifyScheduleChanged(TRIP_ID, MEMBER_ID, Notification.TargetType.CANDIDATE,
                List.of(301L));
    }

    @Test
    void 조회_참여자는_필수_방문을_바꿀_수_없다() {
        willThrow(new BusinessException(ErrorCode.EDIT_PERMISSION_DENIED)).given(tripAccessChecker).requireEditor(TRIP_ID, MEMBER_ID);

        assertError(() -> candidateService.changeRequired(TRIP_ID, MEMBER_ID, 301L, true), ErrorCode.EDIT_PERMISSION_DENIED);
    }

    // ===== 도우미 =====

    private void givenTrip(String mapProvider) {
        given(tripService.findBasicInfo(TRIP_ID)).willReturn(Optional.of(basicInfo(mapProvider)));
        given(tripRepository.findByIdForUpdate(TRIP_ID)).willReturn(Optional.of(
                Trip.create("제주 여행", 1L, LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 22), 3, MEMBER_ID)));
    }

    private TripBasicInfo basicInfo(String mapProvider) {
        return new TripBasicInfo(3, LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 22), "KR", 1L, "제주",
                mapProvider, "TRANSIT_WALK");
    }

    private void givenSaveReturnsId(Long id) {
        given(tripCandidateRepository.saveAndFlush(any(TripCandidate.class))).willAnswer(invocation -> {
            TripCandidate candidate = invocation.getArgument(0);
            ReflectionTestUtils.setField(candidate, "candidateId", id);
            return candidate;
        });
    }

    private TripCandidate saved() {
        ArgumentCaptor<TripCandidate> captor = ArgumentCaptor.forClass(TripCandidate.class);
        then(tripCandidateRepository).should().saveAndFlush(captor.capture());
        return captor.getValue();
    }

    // ===== V05 30일 지난 구글 좌표 정리 =====

    @Test
    void 받은_지_30일이_지난_구글_좌표는_다시_받으면_바꾸고_못_받으면_비운다() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 3, 4, 45);
        TripCandidate refreshed = stored(401L, "GOOGLE");
        TripCandidate failed = stored(402L, "GOOGLE");
        LocalDateTime oldFetchedAt = now.minusDays(31);
        ReflectionTestUtils.setField(refreshed, "fetchedAt", oldFetchedAt);
        ReflectionTestUtils.setField(failed, "fetchedAt", oldFetchedAt);
        given(tripCandidateRepository.findTop100ByProviderAndFetchedAtLessThanEqualAndLatIsNotNullOrderByCandidateIdAsc(
                "GOOGLE", now.minusDays(30)))
                .willReturn(List.of(refreshed, failed), List.of()); // 두 번째 조회에는 남은 것이 없음
        PlaceResponse notFetched = new PlaceResponse(Provider.GOOGLE, "place-402", null, null, null, null, null, null);
        given(placeDetailService.getGooglePlaces(List.of("place-401", "place-402")))
                .willReturn(List.of(googlePlace("place-401", "센소지", now), notFetched));

        int changed = candidateService.cleanUpOldGoogleLocations(now);

        assertThat(changed).isEqualTo(2);
        assertThat(refreshed.getLat()).isEqualTo(new BigDecimal("35.7147651"));
        assertThat(refreshed.getFetchedAt()).isEqualTo(now);
        assertThat(failed.getLat()).isNull(); // 30일을 넘겨 보관하지 않음
        assertThat(failed.getLng()).isNull();
        assertThat(failed.getFetchedAt()).isEqualTo(oldFetchedAt); // 화면에 보일 때 다시 받게 그대로
        then(tripCandidateRepository).should().saveAll(List.of(refreshed, failed));
    }

    @Test
    void 정리할_구글_좌표가_없으면_구글을_부르지_않는다() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 3, 4, 45);
        given(tripCandidateRepository.findTop100ByProviderAndFetchedAtLessThanEqualAndLatIsNotNullOrderByCandidateIdAsc(
                "GOOGLE", now.minusDays(30))).willReturn(List.of());

        assertThat(candidateService.cleanUpOldGoogleLocations(now)).isZero();
        then(placeDetailService).should(never()).getGooglePlaces(anyList());
    }

    private CandidateAddRequest kakao(String placeId, String placeName) {
        return new CandidateAddRequest(Provider.KAKAO, placeId, placeName, "제주 서귀포시", lat, lng, Category.ATTRACTION);
    }

    private CandidateResponse candidate(String placeId) {
        return candidateService.add(TRIP_ID, MEMBER_ID, kakao(placeId, "성산일출봉"));
    }

    // 저장돼 있는 후보 (카카오는 이름 "장소 {ID}", 구글은 장소 ID "place-{ID}")
    private TripCandidate stored(Long id, String provider) {
        TripCandidate candidate = "GOOGLE".equals(provider)
                ? TripCandidate.google(TRIP_ID, "place-" + id, lat, lng, MEMBER_ID, LocalDateTime.now().minusDays(1))
                : TripCandidate.kakao(TRIP_ID, "kakao-" + id, "장소 " + id, "제주", lat, lng, "FOOD", MEMBER_ID, LocalDateTime.now());
        ReflectionTestUtils.setField(candidate, "candidateId", id);
        return candidate;
    }

    private PlaceResponse googlePlace(String placeId, String name, LocalDateTime fetchedAt) {
        return new PlaceResponse(Provider.GOOGLE, placeId, name, "도쿄 다이토구",
                new BigDecimal("35.7147651"), new BigDecimal("139.7966553"), Category.ATTRACTION, fetchedAt);
    }

    private void assertError(Runnable action, ErrorCode expected) {
        assertThatThrownBy(action::run)
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(expected);
    }
}
