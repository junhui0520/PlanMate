package com.planmate.participant.service;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.member.entity.Member;
import com.planmate.member.repository.MemberRepository;
import com.planmate.participant.dto.ParticipantResponse;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.repository.TripMemberRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * TRIP_MEMBER (여행 참여자) 담당.
 * 다른 파트는 TRIP_MEMBER를 직접 조회하지 않고 이 서비스를 부른다 (AGENTS §6·§8).
 * 지금은 다른 파트 연동 함수 7개: B 여행 생성·목록·상세·복원·휴지통 자동 삭제용 ①~⑥,
 * 참여자 목록 ⑦(COL-03-01, D 경비 카드 주인·B 여행 정보). 초대·참여 등록·역할 변경·나가기·내보내기·소유권 이전은 COL에서 추가한다.
 * 여행 상태(활성·휴지통)는 보지 않는다 — 상태는 B의 TRIP, 권한 판정은 TripAccessChecker.
 */
@Service
@RequiredArgsConstructor
public class ParticipantService {

    private final TripMemberRepository tripMemberRepository;
    private final MemberRepository memberRepository;

    /**
     * ① 만든 사람을 소유자로 등록 (TRP-01-03 여행 생성, B).
     * B가 여행을 저장한 같은 트랜잭션 안에서 부른다(밖에서 부르면 MANDATORY 오류).
     * 이미 소유자가 있으면 사용자 동작으로 생길 수 없는 상태라 ErrorCode 없이 IllegalStateException
     * -> GlobalExceptionHandler가 500으로 바꾸고 B 트랜잭션 전체가 취소된다 (AGENTS §6 조건부 유일 인덱스 선검사).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void addOwner(Long tripId, Long memberId) {
        if (tripMemberRepository.existsByTripIdAndRole(tripId, TripMember.Role.OWNER)) {
            throw new IllegalStateException("이미 소유자가 있는 여행");
        }
        // 유일 조건 위반이 있으면 여기서 바로 드러나게 바로 반영
        tripMemberRepository.saveAndFlush(TripMember.createOwner(tripId, memberId));
    }

    /**
     * ② 참여 여행 개수를 세기 직전에 부른다 (TRP-01-03·TRP-05-03 B, COL-02-02 A).
     * MEMBER 행을 잠가서 같은 회원의 동시 요청은 앞 트랜잭션이 끝날 때까지 기다리게 -> 활성 여행 3개 상한을 넘지 않게.
     * 잠금은 트랜잭션이 끝나면 풀린다.
     * 잠근 행으로 AccountStatusChecker와 같은 판정: 회원 없음 -> LOGIN_REQUIRED, 탈퇴 처리 중(WITHDRAWN) -> ACCOUNT_UNAVAILABLE
     * (ACC-06-03 탈퇴 처리 중 새 여행·새 참여 차단).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForTripCount(Long memberId) {
        Member member = memberRepository.findByIdForUpdate(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.LOGIN_REQUIRED));
        // TODO(ACC-06-03): 탈퇴 확정도 같은 MEMBER 행을 잠그면 탈퇴와 여행 생성·복원·참여가 완전히 줄을 선다 — ACC-06 때 맞춤
        if (!member.isActive()) {
            throw new BusinessException(ErrorCode.ACCOUNT_UNAVAILABLE);
        }
    }

    /**
     * ③ 내가 참여 관계를 가진 여행 ID -> 내 역할 (TRP-01-01·02-01·02-03·05-02, B).
     * 여행 상태는 보지 않는다(휴지통 여행도 들어 있음, 활성만 거르기는 B).
     * 참여 여행 ID만 필요하면 keySet(), 소유 여행만 필요하면 OWNER로 거르기.
     * memberId가 없으면 빈 Map. 결과는 바꿀 수 없는 Map(UQ_TRIP_MEMBER_01로 키 중복 없음).
     */
    @Transactional(readOnly = true)
    public Map<Long, TripMember.Role> findMyTripRoles(Long memberId) {
        if (memberId == null) {
            return Map.of();
        }
        return tripMemberRepository.findByMemberId(memberId).stream()
                .collect(Collectors.toUnmodifiableMap(TripMember::getTripId, TripMember::getRole));
    }

    /**
     * ④ 이 여행의 내 역할, 참여 중이 아니면 빈 값 (TRP-02-02 상세 진입, B).
     * '참여 끝남 / 휴지통 참여자 / 휴지통 소유자' 안내를 나누는 데 쓴다.
     * 저장 같은 동작의 권한 검사는 이 함수가 아니라 TripAccessChecker를 쓴다.
     */
    @Transactional(readOnly = true)
    public Optional<TripMember.Role> findRole(Long tripId, Long memberId) {
        if (tripId == null || memberId == null) {
            return Optional.empty();
        }
        return tripMemberRepository.findByTripIdAndMemberId(tripId, memberId)
                .map(TripMember::getRole);
    }

    /**
     * ⑤ 소유자 행만 남기고 다른 참여 관계를 모두 지운다 (TRP-05-03 여행 복원, B). 지운 행 수를 돌려준다.
     * 다시 참여하려면 새 초대 링크 (11/06 결정). B의 복원 트랜잭션 안에서 부른다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int deleteParticipantsExceptOwner(Long tripId) {
        // TODO(COL-04): 빠진 참여자의 개인 자료(개인 경비 D·개인 체크리스트 A·개인 출발 정보 C) 처리는 기능정의서 TRP-05-03에 없음 — COL-04 나가기·내보내기 때 같이 정한다
        return tripMemberRepository.deleteByTripIdAndRoleNot(tripId, TripMember.Role.OWNER);
    }

    /**
     * ⑥ 휴지통 7일 자동 삭제(TRP-05-04, B)에서 뺄 여행:
     * 소유자(ROLE = OWNER)가 탈퇴 처리 중(MEMBER.STATUS = WITHDRAWN, 2주 보관)인 여행 ID.
     * 근거(TRP-05-04 검증 규칙): "소유자가 탈퇴 처리 중인 여행은 제외(2주 뒤 회원 삭제 때 함께 영구 삭제)" — 탈퇴 전에 휴지통에 넣은 여행도 뺀다.
     * 이 여행들은 2주 뒤 회원 삭제 때 함께 영구 삭제(ACC-06-03). 탈퇴(ACC-06)를 만들기 전에는 빈 집합.
     */
    @Transactional(readOnly = true)
    public Set<Long> findTripIdsOwnedByWithdrawnMembers() {
        return Set.copyOf(tripMemberRepository.findTripIdsByRoleAndMemberStatus(
                TripMember.Role.OWNER, Member.Status.WITHDRAWN));
    }

    /**
     * ⑦ 여행 참여자 목록 (COL-03-01, D 경비 카드 주인 닉네임·B 여행 정보).
     * - 정상(ACTIVE) 회원만. 탈퇴 처리 중(WITHDRAWN) 참여자는 숨긴다(COL-03-01).
     * - 순서: 소유자 -> 편집 참여자 -> 조회 참여자, 같은 역할 안에서는 참여 순(TRIP_MEMBER_ID).
     *   조회 결과(참여 순)를 Role 선언 순서로 안정 정렬한다.
     * - 접근 권한은 검사하지 않는다(부르는 쪽이 이미 TripAccessChecker.requireParticipant를 통과).
     *   COL-03-01 참여자 목록 API를 만들 때 그 API에서 검사한다.
     */
    @Transactional(readOnly = true)
    public List<ParticipantResponse> findParticipants(Long tripId) {
        if (tripId == null) {
            return List.of();
        }
        return tripMemberRepository.findParticipants(tripId, Member.Status.ACTIVE).stream()
                .sorted(Comparator.comparing(ParticipantResponse::role)) // enum 선언 순서, 안정 정렬
                .toList();
    }
}
