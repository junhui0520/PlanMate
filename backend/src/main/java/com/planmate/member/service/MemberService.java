package com.planmate.member.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.file.ImageCategory;
import com.planmate.common.file.ImageStorage;
import com.planmate.common.util.DateTimeUtil;
import com.planmate.member.dto.MyInfoResponse;
import com.planmate.member.dto.ProfileUpdateRequest;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 회원 닉네임 조회와 내 정보·프로필 수정 (ACC-05-01).
 * 닉네임 조회: 다른 파트는 MEMBER를 직접 읽지 않고 이 서비스를 부른다 (AGENTS §6·§8).
 * - 탈퇴 처리 중(WITHDRAWN, 2주 보관)이거나 없는 회원은 닉네임을 주지 않는다 -> 부르는 쪽이 "탈퇴한 회원" 등으로 표시(ACC-06-03).
 * - 권한 검사는 하지 않는다. 부르는 쪽이 자기 화면의 권한(참여자·공개 게시물 등)을 먼저 확인한다.
 * 내 정보·프로필 수정: 로그인 회원 본인만(회원 ID는 컨트롤러가 로그인 세션으로 정해 넘긴다). 이메일·사진 주소는 로그에 남기지 않는다.
 */
@Service
@RequiredArgsConstructor
public class MemberService {

    // Oracle IN 목록 한도
    static final int IN_CHUNK_SIZE = 1000;

    private final MemberRepository memberRepository;
    private final ImageStorage imageStorage; // 공통: 프로필 사진 확인·옛 파일 지우기

    /**
     * 내 정보 (ACC-05-01). 이메일은 이메일 가입 회원만, 소셜 회원은 null.
     * 회원 행이 없으면 LOGIN_REQUIRED (PasswordService와 같은 방식).
     */
    @Transactional(readOnly = true)
    public MyInfoResponse findMyInfo(Long memberId) {
        return MyInfoResponse.from(requireMember(memberId));
    }

    /**
     * 닉네임·프로필 사진 수정 (ACC-05-01). 보낸 값만 바꾼다.
     * - 둘 다 없으면 INVALID_INPUT. 닉네임 규칙은 ProfileUpdateRequest가 검사한다.
     * - 같은 닉네임·같은 사진 주소는 변경 없음(수정 시각도 그대로).
     * - 사진: trim 뒤 우리 저장소의 profile 사진이고 파일이 실제로 있어야 한다(빈 값 포함, 아니면 INVALID_INPUT). 사진 삭제는 없다.
     *   바꾸면 옛 파일은 저장이 성공(commit)한 뒤 지운다(실패해 되돌려지면 옛 사진이 남아야 함).
     * - 성공 문구 "닉네임 변경 완료"는 화면이 띄운다.
     */
    @Transactional
    public MyInfoResponse updateProfile(Long memberId, ProfileUpdateRequest request) {
        if (request == null || request.hasNothingToChange()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        Member member = requireMember(memberId);
        LocalDateTime now = DateTimeUtil.now();

        if (request.nickname() != null) {
            member.changeNickname(request.nickname(), now);
        }
        if (request.profileImageUrl() != null) {
            String imageUrl = request.profileImageUrl().trim();
            if (!imageStorage.exists(ImageCategory.PROFILE, imageUrl)) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
            String oldImage = member.getProfileImageUrl();
            if (!imageUrl.equals(oldImage)) {
                member.changeProfileImage(imageUrl, now);
                if (oldImage != null) {
                    imageStorage.deleteAfterCommit(oldImage); // 처음 등록이면 지울 것 없음
                }
            }
        }
        return MyInfoResponse.from(member);
    }

    private Member requireMember(Long memberId) {
        return memberRepository.findById(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.LOGIN_REQUIRED));
    }

    /**
     * 회원 한 명의 닉네임 (ACC-05-01).
     * 부르는 곳 예: COL-03-01 참여자, B 후보 추가한 사람·메모 수정자, D 게시물·댓글 작성자.
     * memberId가 null이거나, 회원이 없거나, 탈퇴 처리 중(WITHDRAWN)이면 empty. 권한 검사는 부르는 쪽.
     */
    @Transactional(readOnly = true)
    public Optional<String> findNickname(Long memberId) {
        if (memberId == null) {
            return Optional.empty();
        }
        return memberRepository.findById(memberId)
                .filter(Member::isActive)
                .map(Member::getNickname);
    }

    /**
     * 여러 회원의 닉네임: 회원 ID -> 닉네임 (ACC-05-01, 목록 화면용).
     * 부르는 곳 예: B 후보 추가한 사람·메모 수정자(CandidateResponse.addedBy, TimetableResponse.Memo.updatedBy),
     * D 게시물·댓글 작성자·경비 참여자. 권한 검사는 부르는 쪽.
     * - null·빈 목록이면 DB를 부르지 않고 빈 Map. null 원소는 빼고 중복은 한 번만 조회한다.
     * - Oracle IN 한도 때문에 1,000개씩 나눠 조회한다.
     * - 정상(ACTIVE) 회원만 담는다. 탈퇴 처리 중·없는 ID는 키가 없다 -> 부르는 쪽이 "탈퇴한 회원" 등으로 표시.
     * - 결과는 바꿀 수 없는 Map.
     */
    @Transactional(readOnly = true)
    public Map<Long, String> findNicknames(Collection<Long> memberIds) {
        if (memberIds == null || memberIds.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = memberIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> nicknames = new HashMap<>();
        for (int from = 0; from < ids.size(); from += IN_CHUNK_SIZE) {
            List<Long> chunk = ids.subList(from, Math.min(from + IN_CHUNK_SIZE, ids.size()));
            for (Member member : memberRepository.findByMemberIdInAndStatus(chunk, Member.Status.ACTIVE)) {
                nicknames.put(member.getMemberId(), member.getNickname());
            }
        }
        return Map.copyOf(nicknames);
    }

    /**
     * 탈퇴 처리 중(MEMBER.STATUS = WITHDRAWN, 2주 보관) 회원 ID (ACC-06-03).
     * 부르는 곳: D 댓글 목록·댓글 수에서 이 작성자의 댓글을 뺄 때(다른 사람에게 보이지 않게).
     * - 비어 있을 수 있다(탈퇴 처리 중 회원이 없을 때). 부르는 쪽의 NOT IN 조건은 빈 경우를 따로 처리한다.
     * - 1,000개를 넘으면 Oracle IN 한도에 걸리니 그때는 나눠 쓰거나 방식을 다시 맞춘다(2주 보관 중 회원 수라 지금 규모에서는 넘지 않음).
     * - 결과는 바꿀 수 없는 Set. 권한 검사는 부르는 쪽.
     */
    @Transactional(readOnly = true)
    public Set<Long> findWithdrawnMemberIds() {
        return Set.copyOf(memberRepository.findMemberIdsByStatus(Member.Status.WITHDRAWN));
    }
}
