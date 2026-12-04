package com.planmate.participant.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.participant.dto.ParticipantListResponse;
import com.planmate.participant.dto.ParticipantResponse;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.repository.TripInviteRepository;
import com.planmate.participant.repository.TripMemberRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** ParticipantService 다른 파트 연동 함수 (TRP-01-03·02-01·02-02·05-03·05-04, COL-03-01, DB 없이) */
@ExtendWith(MockitoExtension.class)
class ParticipantServiceTest {

    @Mock
    private TripMemberRepository tripMemberRepository;

    @Mock
    private MemberRepository memberRepository;

    @Mock
    private TripInviteRepository tripInviteRepository;

    @Mock
    private TripAccessChecker tripAccessChecker;

    @InjectMocks
    private ParticipantService participantService;

    // ===== a) addOwner (TRP-01-03)

    @Test
    void addOwner_소유자_행을_저장한다() {
        given(tripMemberRepository.existsByTripIdAndRole(10L, TripMember.Role.OWNER)).willReturn(false);

        participantService.addOwner(10L, 1L);

        ArgumentCaptor<TripMember> captor = ArgumentCaptor.forClass(TripMember.class);
        verify(tripMemberRepository).saveAndFlush(captor.capture());
        TripMember saved = captor.getValue();
        assertThat(saved.getTripId()).isEqualTo(10L);
        assertThat(saved.getMemberId()).isEqualTo(1L);
        assertThat(saved.getRole()).isEqualTo(TripMember.Role.OWNER);
    }

    @Test
    void addOwner_이미_소유자가_있으면_저장하지_않고_IllegalStateException() {
        given(tripMemberRepository.existsByTripIdAndRole(10L, TripMember.Role.OWNER)).willReturn(true);

        assertThatThrownBy(() -> participantService.addOwner(10L, 1L))
                .isInstanceOf(IllegalStateException.class);
        verify(tripMemberRepository, never()).saveAndFlush(any());
    }

    // ===== b) lockForTripCount (TRP-01-03·05-03, COL-02-02)

    @Test
    void lockForTripCount_정상_회원은_잠금_조회만_한다() {
        given(memberRepository.findByIdForUpdate(1L)).willReturn(Optional.of(member(Member.Status.ACTIVE)));

        participantService.lockForTripCount(1L);

        verify(memberRepository).findByIdForUpdate(1L);
    }

    @Test
    void lockForTripCount_회원이_없으면_LOGIN_REQUIRED() {
        given(memberRepository.findByIdForUpdate(1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> participantService.lockForTripCount(1L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.LOGIN_REQUIRED);
    }

    @Test
    void lockForTripCount_탈퇴_처리_중이면_ACCOUNT_UNAVAILABLE() {
        given(memberRepository.findByIdForUpdate(1L)).willReturn(Optional.of(member(Member.Status.WITHDRAWN)));

        assertThatThrownBy(() -> participantService.lockForTripCount(1L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.ACCOUNT_UNAVAILABLE);
    }

    // ===== c) findMyTripRoles (TRP-01-01·02-01·02-03·05-02)

    @Test
    void findMyTripRoles_참여_관계를_여행ID_역할_Map으로() {
        given(tripMemberRepository.findByMemberId(1L)).willReturn(List.of(
                tripMember(10L, 1L, TripMember.Role.OWNER),
                tripMember(20L, 1L, TripMember.Role.EDITOR)));

        Map<Long, TripMember.Role> roles = participantService.findMyTripRoles(1L);

        assertThat(roles).containsExactlyInAnyOrderEntriesOf(Map.of(
                10L, TripMember.Role.OWNER,
                20L, TripMember.Role.EDITOR));
        assertThatThrownBy(() -> roles.put(30L, TripMember.Role.VIEWER))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void findMyTripRoles_참여_관계가_없으면_빈_Map() {
        given(tripMemberRepository.findByMemberId(1L)).willReturn(List.of());

        assertThat(participantService.findMyTripRoles(1L)).isEmpty();
    }

    @Test
    void findMyTripRoles_memberId가_null이면_빈_Map이고_저장소를_부르지_않는다() {
        assertThat(participantService.findMyTripRoles(null)).isEmpty();
        verifyNoInteractions(tripMemberRepository);
    }

    // ===== d) findRole (TRP-02-02)

    @Test
    void findRole_참여_중이면_역할() {
        given(tripMemberRepository.findByTripIdAndMemberId(10L, 1L))
                .willReturn(Optional.of(tripMember(10L, 1L, TripMember.Role.VIEWER)));

        assertThat(participantService.findRole(10L, 1L)).contains(TripMember.Role.VIEWER);
    }

    @Test
    void findRole_참여_중이_아니면_빈_값() {
        given(tripMemberRepository.findByTripIdAndMemberId(10L, 1L)).willReturn(Optional.empty());

        assertThat(participantService.findRole(10L, 1L)).isEmpty();
    }

    @Test
    void findRole_null이면_빈_값이고_저장소를_부르지_않는다() {
        assertThat(participantService.findRole(null, 1L)).isEmpty();
        assertThat(participantService.findRole(10L, null)).isEmpty();
        verifyNoInteractions(tripMemberRepository);
    }

    // ===== e) deleteParticipantsExceptOwner (TRP-05-03)

    @Test
    void deleteParticipantsExceptOwner_OWNER를_빼고_지운_수를_그대로_돌려준다() {
        given(tripMemberRepository.deleteByTripIdAndRoleNot(10L, TripMember.Role.OWNER)).willReturn(2);

        assertThat(participantService.deleteParticipantsExceptOwner(10L)).isEqualTo(2);
        verify(tripMemberRepository).deleteByTripIdAndRoleNot(10L, TripMember.Role.OWNER);
    }

    @Test
    void deleteParticipantsExceptOwner_복원하면_휴지통_전_초대_링크도_지운다() {
        participantService.deleteParticipantsExceptOwner(10L);

        verify(tripInviteRepository).deleteByTripId(10L); // COL-01-02 복원해도 되살리지 않음
    }

    // ===== f) findTripIdsOwnedByWithdrawnMembers (TRP-05-04)

    @Test
    void findTripIdsOwnedByWithdrawnMembers_OWNER_WITHDRAWN으로_조회해_Set으로() {
        given(tripMemberRepository.findTripIdsByRoleAndMemberStatus(TripMember.Role.OWNER, Member.Status.WITHDRAWN))
                .willReturn(List.of(10L, 20L, 10L));

        Set<Long> tripIds = participantService.findTripIdsOwnedByWithdrawnMembers();

        assertThat(tripIds).containsExactlyInAnyOrder(10L, 20L);
    }

    // ===== g) findParticipants (COL-03-01)

    @Test
    void findParticipants_ACTIVE로_조회하고_소유자_편집_조회_순_같은_역할은_참여_순() {
        // 저장소는 참여 순(TRIP_MEMBER_ID)으로 준다
        given(tripMemberRepository.findParticipants(10L, Member.Status.ACTIVE)).willReturn(List.of(
                new ParticipantResponse(4L, "조회1", TripMember.Role.VIEWER),
                new ParticipantResponse(2L, "편집1", TripMember.Role.EDITOR),
                new ParticipantResponse(1L, "소유자", TripMember.Role.OWNER),
                new ParticipantResponse(5L, "조회2", TripMember.Role.VIEWER),
                new ParticipantResponse(3L, "편집2", TripMember.Role.EDITOR)));

        List<ParticipantResponse> result = participantService.findParticipants(10L);

        assertThat(result).extracting(ParticipantResponse::memberId).containsExactly(1L, 2L, 3L, 4L, 5L);
        assertThat(result).extracting(ParticipantResponse::nickname)
                .containsExactly("소유자", "편집1", "편집2", "조회1", "조회2");
        verify(tripMemberRepository).findParticipants(10L, Member.Status.ACTIVE);
    }

    @Test
    void findParticipants_tripId가_null이면_빈_목록이고_저장소를_부르지_않는다() {
        assertThat(participantService.findParticipants(null)).isEmpty();
        verifyNoInteractions(tripMemberRepository);
    }

    // ===== g-2) findParticipantList (COL-03-01 화면)

    @Test
    void findParticipantList_참여자_확인_뒤_역할_순_본인_표시() {
        given(tripMemberRepository.findParticipants(10L, Member.Status.ACTIVE)).willReturn(List.of(
                new ParticipantResponse(1L, "지은", TripMember.Role.OWNER),
                new ParticipantResponse(4L, "하늘", TripMember.Role.VIEWER),
                new ParticipantResponse(2L, "민수", TripMember.Role.EDITOR)));

        ParticipantListResponse result = participantService.findParticipantList(10L, 2L);

        verify(tripAccessChecker).requireParticipant(10L, 2L);
        assertThat(result.count()).isEqualTo(3);
        assertThat(result.participants()).extracting(ParticipantListResponse.Item::memberId).containsExactly(1L, 2L, 4L);
        assertThat(result.participants()).extracting(ParticipantListResponse.Item::me).containsExactly(false, true, false);
        // 같은 닉네임이 없으면 번호를 붙이지 않는다
        assertThat(result.participants()).extracting(ParticipantListResponse.Item::displayName)
                .containsExactly("지은", "민수", "하늘");
    }

    @Test
    void findParticipantList_같은_닉네임이_있을_때만_참여_순_번호를_붙인다() {
        // 참여 순: 지은(소유자) → 지은(조회) → 민수(편집) → 지은(편집)
        given(tripMemberRepository.findParticipants(10L, Member.Status.ACTIVE)).willReturn(List.of(
                new ParticipantResponse(1L, "지은", TripMember.Role.OWNER),
                new ParticipantResponse(3L, "지은", TripMember.Role.VIEWER),
                new ParticipantResponse(5L, "민수", TripMember.Role.EDITOR),
                new ParticipantResponse(6L, "지은", TripMember.Role.EDITOR)));

        ParticipantListResponse result = participantService.findParticipantList(10L, 1L);

        // 화면 순서는 역할 순(소유자 → 편집 → 조회), 번호는 참여 순
        assertThat(result.participants()).extracting(ParticipantListResponse.Item::displayName)
                .containsExactly("지은 (1)", "민수", "지은 (3)", "지은 (2)");
        assertThat(result.participants()).extracting(ParticipantListResponse.Item::nickname)
                .containsExactly("지은", "민수", "지은", "지은");
    }

    @Test
    void findParticipantList_참여자가_아니면_목록을_읽지_않는다() {
        given(tripAccessChecker.requireParticipant(10L, 9L))
                .willThrow(new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));

        assertThatThrownBy(() -> participantService.findParticipantList(10L, 9L))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.RESOURCE_NOT_ACCESSIBLE);
        verify(tripMemberRepository, never()).findParticipants(any(), any());
    }

    // ===== h) 트랜잭션 조건

    @Test
    void 저장_함수는_MANDATORY_조회_함수는_readOnly() throws NoSuchMethodException {
        assertMandatory("addOwner", Long.class, Long.class);
        assertMandatory("lockForTripCount", Long.class);
        assertMandatory("deleteParticipantsExceptOwner", Long.class);
        assertReadOnly("findMyTripRoles", Long.class);
        assertReadOnly("findRole", Long.class, Long.class);
        assertReadOnly("findTripIdsOwnedByWithdrawnMembers");
        assertReadOnly("findParticipants", Long.class);
        assertReadOnly("findParticipantList", Long.class, Long.class);
    }

    private static void assertMandatory(String name, Class<?>... types) throws NoSuchMethodException {
        Transactional tx = ParticipantService.class.getMethod(name, types).getAnnotation(Transactional.class);
        assertThat(tx).as(name).isNotNull();
        assertThat(tx.propagation()).as(name).isEqualTo(Propagation.MANDATORY);
    }

    private static void assertReadOnly(String name, Class<?>... types) throws NoSuchMethodException {
        Transactional tx = ParticipantService.class.getMethod(name, types).getAnnotation(Transactional.class);
        assertThat(tx).as(name).isNotNull();
        assertThat(tx.readOnly()).as(name).isTrue();
    }

    private static Member member(Member.Status status) {
        Member member = Member.createEmailMember("여행자", "user@example.com", "{bcrypt}hash");
        ReflectionTestUtils.setField(member, "memberId", 1L);
        ReflectionTestUtils.setField(member, "status", status);
        return member;
    }

    private static TripMember tripMember(Long tripId, Long memberId, TripMember.Role role) {
        TripMember tripMember = TripMember.createOwner(tripId, memberId);
        ReflectionTestUtils.setField(tripMember, "role", role);
        return tripMember;
    }
}
