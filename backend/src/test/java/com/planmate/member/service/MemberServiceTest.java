package com.planmate.member.service;

import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** MemberService 닉네임 조회 (ACC-05-01, ACC-06-03, COL-03-01, DB 없이) */
@ExtendWith(MockitoExtension.class)
class MemberServiceTest {

    @Mock
    private MemberRepository memberRepository;

    @InjectMocks
    private MemberService memberService;

    // ===== findNickname

    @Test
    void findNickname_정상_회원이면_닉네임() {
        given(memberRepository.findById(1L)).willReturn(Optional.of(member(1L, "여행자", Member.Status.ACTIVE)));

        assertThat(memberService.findNickname(1L)).contains("여행자");
    }

    @Test
    void findNickname_null이면_empty이고_저장소를_부르지_않는다() {
        assertThat(memberService.findNickname(null)).isEmpty();
        verifyNoInteractions(memberRepository);
    }

    @Test
    void findNickname_탈퇴_처리_중이거나_없으면_empty() {
        given(memberRepository.findById(1L)).willReturn(Optional.of(member(1L, "떠난이", Member.Status.WITHDRAWN)));
        given(memberRepository.findById(2L)).willReturn(Optional.empty());

        assertThat(memberService.findNickname(1L)).isEmpty();
        assertThat(memberService.findNickname(2L)).isEmpty();
    }

    // ===== findNicknames

    @Test
    void findNicknames_null이나_빈_목록이면_빈_Map이고_저장소를_부르지_않는다() {
        assertThat(memberService.findNicknames(null)).isEmpty();
        assertThat(memberService.findNicknames(List.of())).isEmpty();
        assertThat(memberService.findNicknames(Arrays.asList(null, null))).isEmpty();
        verifyNoInteractions(memberRepository);
    }

    @SuppressWarnings("unchecked")
    @Test
    void findNicknames_null은_빼고_중복은_한_번만_ACTIVE로_조회해_바꿀_수_없는_Map() {
        given(memberRepository.findByMemberIdInAndStatus(anyCollection(), eq(Member.Status.ACTIVE)))
                .willReturn(List.of(member(1L, "지은", Member.Status.ACTIVE), member(3L, "민수", Member.Status.ACTIVE)));

        Map<Long, String> result = memberService.findNicknames(Arrays.asList(1L, null, 3L, 1L, 2L));

        ArgumentCaptor<Collection<Long>> ids = ArgumentCaptor.forClass(Collection.class);
        verify(memberRepository).findByMemberIdInAndStatus(ids.capture(), eq(Member.Status.ACTIVE));
        assertThat(ids.getValue()).containsExactly(1L, 3L, 2L);
        // 2L은 탈퇴 처리 중이거나 없음 -> 키 없음
        assertThat(result).containsExactlyInAnyOrderEntriesOf(Map.of(1L, "지은", 3L, "민수"));
        assertThatThrownBy(() -> result.put(9L, "x")).isInstanceOf(UnsupportedOperationException.class);
    }

    @SuppressWarnings("unchecked")
    @Test
    void findNicknames_1001개면_1000개와_1개로_나눠_부른다() {
        List<Long> ids = LongStream.rangeClosed(1, 1001).boxed().toList();
        given(memberRepository.findByMemberIdInAndStatus(anyCollection(), eq(Member.Status.ACTIVE)))
                .willReturn(List.of(member(1L, "첫째", Member.Status.ACTIVE)))
                .willReturn(List.of(member(1001L, "끝", Member.Status.ACTIVE)));

        Map<Long, String> result = memberService.findNicknames(ids);

        ArgumentCaptor<Collection<Long>> chunks = ArgumentCaptor.forClass(Collection.class);
        verify(memberRepository, times(2)).findByMemberIdInAndStatus(chunks.capture(), eq(Member.Status.ACTIVE));
        List<Collection<Long>> calls = new ArrayList<>(chunks.getAllValues());
        assertThat(calls.get(0)).hasSize(1000).startsWith(1L).endsWith(1000L);
        assertThat(calls.get(1)).containsExactly(1001L);
        assertThat(result).containsExactlyInAnyOrderEntriesOf(Map.of(1L, "첫째", 1001L, "끝"));
    }

    // ===== findWithdrawnMemberIds

    @Test
    void findWithdrawnMemberIds_WITHDRAWN으로_조회해_바꿀_수_없는_Set() {
        given(memberRepository.findMemberIdsByStatus(Member.Status.WITHDRAWN)).willReturn(List.of(5L, 7L));

        Set<Long> ids = memberService.findWithdrawnMemberIds();

        assertThat(ids).containsExactlyInAnyOrder(5L, 7L);
        assertThatThrownBy(() -> ids.add(9L)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void findWithdrawnMemberIds_없으면_빈_Set() {
        given(memberRepository.findMemberIdsByStatus(any())).willReturn(List.of());

        assertThat(memberService.findWithdrawnMemberIds()).isEmpty();
    }

    // ===== 트랜잭션 조건

    @Test
    void 조회_함수는_모두_readOnly() throws NoSuchMethodException {
        assertReadOnly("findNickname", Long.class);
        assertReadOnly("findNicknames", Collection.class);
        assertReadOnly("findWithdrawnMemberIds");
    }

    private static void assertReadOnly(String name, Class<?>... types) throws NoSuchMethodException {
        Transactional tx = MemberService.class.getMethod(name, types).getAnnotation(Transactional.class);
        assertThat(tx).as(name).isNotNull();
        assertThat(tx.readOnly()).as(name).isTrue();
    }

    private static Member member(Long memberId, String nickname, Member.Status status) {
        Member member = Member.createEmailMember(nickname, "user" + memberId + "@example.com", "{bcrypt}hash");
        ReflectionTestUtils.setField(member, "memberId", memberId);
        ReflectionTestUtils.setField(member, "status", status);
        return member;
    }
}
