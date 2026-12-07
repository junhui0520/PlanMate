package com.planmate.member.service;

import com.planmate.member.dto.HomeAddressRequest;
import com.planmate.member.entity.Member;
import com.planmate.member.entity.WithdrawalJob;
import com.planmate.member.repository.WithdrawalJobRepository;
import com.planmate.trip.service.TrashService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.BDDMockito.given;

/** A-U02 탈퇴 후 2주 안 재가입 복원 (DB 없이) */
@ExtendWith(MockitoExtension.class)
class RejoinServiceTest {

    private static final Long MEMBER_ID = 7L;

    @Mock
    private TrashService trashService;

    @Mock
    private WithdrawalJobRepository withdrawalJobRepository;

    @InjectMocks
    private RejoinService rejoinService;

    @Test
    void 회원을_새_값으로_복원한_뒤_탈퇴로_지운_여행_복원과_휴지통_기간_이어_가기를_옛_탈퇴_시각으로_부른다() {
        LocalDateTime withdrawnAt = LocalDateTime.of(2026, 12, 1, 9, 0);
        Member member = Member.createEmailMember("여행자", "user@example.com", "{bcrypt}old");
        ReflectionTestUtils.setField(member, "memberId", MEMBER_ID);
        member.withdraw(withdrawnAt);
        LocalDateTime now = LocalDateTime.of(2026, 12, 6, 9, 0);

        rejoinService.restore(member, "다시온여행자", new HomeAddressRequest("04524", "서울 중구 세종대로 110", "101동"),
                "{bcrypt}new", now);

        assertThat(member.getStatus()).isEqualTo(Member.Status.ACTIVE);
        assertThat(member.getDeletedAt()).isNull();
        assertThat(member.getNickname()).isEqualTo("다시온여행자");
        assertThat(member.getAddressDetail()).isEqualTo("101동");
        assertThat(member.getPasswordHash()).isEqualTo("{bcrypt}new");
        InOrder order = inOrder(trashService);
        order.verify(trashService).restoreForWithdrawal(MEMBER_ID);
        order.verify(trashService).resumeTrashAfterRejoin(MEMBER_ID, withdrawnAt); // 복원 전 DELETED_AT
    }

    @Test
    void 소셜_회원은_비밀번호_없이_복원한다() {
        LocalDateTime withdrawnAt = LocalDateTime.of(2026, 12, 1, 9, 0);
        Member member = Member.createSocialMember(Member.Provider.NAVER, "naver-1", "네이버회원");
        ReflectionTestUtils.setField(member, "memberId", MEMBER_ID);
        member.withdraw(withdrawnAt);

        rejoinService.restore(member, "네이버회원2", new HomeAddressRequest("04524", "서울 중구 세종대로 110", null),
                null, LocalDateTime.of(2026, 12, 2, 9, 0));

        assertThat(member.isActive()).isTrue();
        assertThat(member.getPasswordHash()).isNull();
        InOrder order = inOrder(trashService);
        order.verify(trashService).restoreForWithdrawal(MEMBER_ID);
        order.verify(trashService).resumeTrashAfterRejoin(MEMBER_ID, withdrawnAt);
    }

    @Test
    void 복원은_가입_트랜잭션_안에서만() throws NoSuchMethodException {
        Transactional tx = RejoinService.class.getMethod("restore", Member.class, String.class, HomeAddressRequest.class,
                String.class, LocalDateTime.class).getAnnotation(Transactional.class);
        assertThat(tx.propagation()).isEqualTo(Propagation.MANDATORY);
    }

    @Test
    void 복원하면_최근_탈퇴_작업의_연결_해제_PENDING과_FAILED는_NOT_NEEDED_DONE은_그대로() {
        for (WithdrawalJob.UnlinkStatus before : WithdrawalJob.UnlinkStatus.values()) {
            Member member = Member.createSocialMember(Member.Provider.KAKAO, "kakao-1", "카카오회원");
            ReflectionTestUtils.setField(member, "memberId", MEMBER_ID);
            member.withdraw(LocalDateTime.of(2026, 12, 1, 9, 0));
            WithdrawalJob job = WithdrawalJob.completed(MEMBER_ID, true, LocalDateTime.of(2026, 12, 1, 9, 0));
            ReflectionTestUtils.setField(job, "externalUnlinkStatus", before);
            ReflectionTestUtils.setField(job, "lastErrorCode", before == WithdrawalJob.UnlinkStatus.DONE ? null : "UNLINK_NOT_CONFIGURED");
            given(withdrawalJobRepository.findFirstByMemberIdOrderByRequestedAtDescJobIdDesc(MEMBER_ID)).willReturn(Optional.of(job));

            rejoinService.restore(member, "카카오회원2", new HomeAddressRequest("04524", "서울 중구 세종대로 110", null),
                    null, LocalDateTime.of(2026, 12, 2, 9, 0));

            WithdrawalJob.UnlinkStatus expected = before == WithdrawalJob.UnlinkStatus.PENDING || before == WithdrawalJob.UnlinkStatus.FAILED
                    ? WithdrawalJob.UnlinkStatus.NOT_NEEDED : before;
            assertThat(job.getExternalUnlinkStatus()).as(before.name()).isEqualTo(expected);
            if (expected == WithdrawalJob.UnlinkStatus.NOT_NEEDED && before != WithdrawalJob.UnlinkStatus.NOT_NEEDED) {
                assertThat(job.getLastErrorCode()).isNull();
            }
        }
    }
}
