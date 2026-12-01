package com.planmate.member.service;

import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 회원 닉네임 조회 (ACC-05-01). 다른 파트는 MEMBER를 직접 읽지 않고 이 서비스를 부른다 (AGENTS §6·§8).
 * - 탈퇴 처리 중(WITHDRAWN, 2주 보관)이거나 없는 회원은 닉네임을 주지 않는다 -> 부르는 쪽이 "탈퇴한 회원" 등으로 표시(ACC-06-03).
 * - 권한 검사는 하지 않는다. 부르는 쪽이 자기 화면의 권한(참여자·공개 게시물 등)을 먼저 확인한다.
 * TODO(ACC-05-01): 내 정보 조회·닉네임·프로필 사진 수정은 ACC-05-01 때 추가한다.
 */
@Service
@RequiredArgsConstructor
public class MemberService {

    // Oracle IN 목록 한도
    static final int IN_CHUNK_SIZE = 1000;

    private final MemberRepository memberRepository;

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
