package com.planmate.member.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.file.ImageCategory;
import com.planmate.common.file.ImageStorage;
import com.planmate.member.dto.MyInfoResponse;
import com.planmate.member.dto.ProfileUpdateRequest;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** MemberService 닉네임 조회·내 정보·프로필 수정 (ACC-05-01, ACC-06-03, COL-03-01, DB 없이) */
@ExtendWith(MockitoExtension.class)
class MemberServiceTest {

    private static final String OLD_IMAGE = "/api/images/profile/11111111-1111-1111-1111-111111111111.png";
    private static final String NEW_IMAGE = "/api/images/profile/22222222-2222-2222-2222-222222222222.png";

    @Mock
    private MemberRepository memberRepository;

    @Mock
    private ImageStorage imageStorage;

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

    // ===== findMyInfo (ACC-05-01)

    @Test
    void findMyInfo_이메일_회원은_이메일을_준다() {
        Member member = member(7L, "가입시험_01", Member.Status.ACTIVE);
        ReflectionTestUtils.setField(member, "profileImageUrl", OLD_IMAGE);
        given(memberRepository.findById(7L)).willReturn(Optional.of(member));

        MyInfoResponse info = memberService.findMyInfo(7L);

        assertThat(info).isEqualTo(new MyInfoResponse("가입시험_01", OLD_IMAGE, "EMAIL", "user7@example.com"));
    }

    @Test
    void findMyInfo_소셜_회원은_이메일_null() {
        Member member = Member.createSocialMember(Member.Provider.NAVER, "naver-1", "네이버회원");
        given(memberRepository.findById(8L)).willReturn(Optional.of(member));

        MyInfoResponse info = memberService.findMyInfo(8L);

        assertThat(info.provider()).isEqualTo("NAVER");
        assertThat(info.email()).isNull();
        assertThat(info.profileImageUrl()).isNull();
    }

    @Test
    void findMyInfo_회원이_없으면_LOGIN_REQUIRED() {
        given(memberRepository.findById(9L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> memberService.findMyInfo(9L))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.LOGIN_REQUIRED);
    }

    // ===== updateProfile (ACC-05-01)

    @Test
    void updateProfile_닉네임을_바꾸고_수정_시각을_넣는다() {
        Member member = member(7L, "가입시험_01", Member.Status.ACTIVE);
        given(memberRepository.findById(7L)).willReturn(Optional.of(member));

        MyInfoResponse info = memberService.updateProfile(7L, new ProfileUpdateRequest("가입시험_02", null));

        assertThat(info.nickname()).isEqualTo("가입시험_02");
        assertThat(member.getUpdatedAt()).isNotNull();
        verifyNoInteractions(imageStorage);
    }

    @Test
    void updateProfile_같은_닉네임은_변경_없음() {
        Member member = member(7L, "가입시험_01", Member.Status.ACTIVE);
        given(memberRepository.findById(7L)).willReturn(Optional.of(member));

        MyInfoResponse info = memberService.updateProfile(7L, new ProfileUpdateRequest("가입시험_01", null));

        assertThat(info.nickname()).isEqualTo("가입시험_01");
        assertThat(member.getUpdatedAt()).isNull();
    }

    @Test
    void updateProfile_사진_새로_등록하면_지울_것이_없다() {
        Member member = member(7L, "가입시험_01", Member.Status.ACTIVE);
        given(memberRepository.findById(7L)).willReturn(Optional.of(member));
        given(imageStorage.exists(ImageCategory.PROFILE, NEW_IMAGE)).willReturn(true);

        MyInfoResponse info = memberService.updateProfile(7L, new ProfileUpdateRequest(null, " " + NEW_IMAGE + " "));

        assertThat(info.profileImageUrl()).isEqualTo(NEW_IMAGE);
        assertThat(member.getUpdatedAt()).isNotNull();
        verify(imageStorage).exists(ImageCategory.PROFILE, NEW_IMAGE); // trim한 주소로 확인
        verify(imageStorage, never()).deleteAfterCommit(any()); // 옛 사진 없음 → 지울 것 없음
        verify(imageStorage, never()).delete(any());
    }

    @Test
    void updateProfile_사진을_바꾸면_옛_사진을_저장_성공_뒤_지운다() {
        Member member = member(7L, "가입시험_01", Member.Status.ACTIVE);
        ReflectionTestUtils.setField(member, "profileImageUrl", OLD_IMAGE);
        given(memberRepository.findById(7L)).willReturn(Optional.of(member));
        given(imageStorage.exists(ImageCategory.PROFILE, NEW_IMAGE)).willReturn(true);

        MyInfoResponse info = memberService.updateProfile(7L, new ProfileUpdateRequest(null, NEW_IMAGE));

        assertThat(info.profileImageUrl()).isEqualTo(NEW_IMAGE);
        verify(imageStorage).deleteAfterCommit(OLD_IMAGE);
        verify(imageStorage, never()).delete(any()); // 바로 지우지 않는다
    }

    @Test
    void updateProfile_같은_사진_주소면_값과_옛_파일을_그대로_둔다() {
        Member member = member(7L, "가입시험_01", Member.Status.ACTIVE);
        ReflectionTestUtils.setField(member, "profileImageUrl", OLD_IMAGE);
        given(memberRepository.findById(7L)).willReturn(Optional.of(member));
        given(imageStorage.exists(ImageCategory.PROFILE, OLD_IMAGE)).willReturn(true);

        MyInfoResponse info = memberService.updateProfile(7L, new ProfileUpdateRequest(null, OLD_IMAGE));

        assertThat(info.profileImageUrl()).isEqualTo(OLD_IMAGE);
        assertThat(member.getUpdatedAt()).isNull();
        verify(imageStorage, never()).deleteAfterCommit(any());
        verify(imageStorage, never()).delete(any());
    }

    @Test
    void updateProfile_우리_profile_사진이_아니면_INVALID_INPUT이고_아무것도_바꾸지_않는다() {
        Member member = member(7L, "가입시험_01", Member.Status.ACTIVE);
        ReflectionTestUtils.setField(member, "profileImageUrl", OLD_IMAGE);
        given(memberRepository.findById(7L)).willReturn(Optional.of(member));
        given(imageStorage.exists(eq(ImageCategory.PROFILE), any())).willReturn(false);

        for (String url : new String[] {"/api/images/post/x.png", "", "   "}) {
            assertThatThrownBy(() -> memberService.updateProfile(7L, new ProfileUpdateRequest(null, url)))
                    .as(url)
                    .isInstanceOf(BusinessException.class)
                    .extracting(e -> ((BusinessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.INVALID_INPUT);
        }
        assertThat(member.getProfileImageUrl()).isEqualTo(OLD_IMAGE);
        verify(imageStorage, never()).deleteAfterCommit(any());
    }

    @Test
    void updateProfile_둘_다_null이면_INVALID_INPUT이고_저장소를_부르지_않는다() {
        assertThatThrownBy(() -> memberService.updateProfile(7L, new ProfileUpdateRequest(null, null)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_INPUT);
        verifyNoInteractions(memberRepository, imageStorage);
    }

    @Test
    void updateProfile_회원이_없으면_LOGIN_REQUIRED() {
        given(memberRepository.findById(9L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> memberService.updateProfile(9L, new ProfileUpdateRequest("가입시험_02", null)))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.LOGIN_REQUIRED);
    }

    // ===== 트랜잭션 조건

    @Test
    void 조회_함수는_모두_readOnly() throws NoSuchMethodException {
        assertReadOnly("findNickname", Long.class);
        assertReadOnly("findNicknames", Collection.class);
        assertReadOnly("findWithdrawnMemberIds");
        assertReadOnly("findMyInfo", Long.class);
    }

    @Test
    void updateProfile은_쓰기_트랜잭션() throws NoSuchMethodException {
        Transactional tx = MemberService.class.getMethod("updateProfile", Long.class, ProfileUpdateRequest.class)
                .getAnnotation(Transactional.class);
        assertThat(tx).isNotNull();
        assertThat(tx.readOnly()).isFalse();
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
