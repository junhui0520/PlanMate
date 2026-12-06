package com.planmate.checklist.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.planmate.checklist.dto.ChecklistItemRequest;
import com.planmate.checklist.dto.ChecklistResponse;
import com.planmate.checklist.entity.ChecklistCheck;
import com.planmate.checklist.entity.ChecklistItem;
import com.planmate.checklist.entity.ChecklistItem.ItemType;
import com.planmate.checklist.repository.ChecklistCheckRepository;
import com.planmate.checklist.repository.ChecklistItemRepository;
import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.participant.dto.ParticipantResponse;
import com.planmate.participant.entity.TripMember;
import com.planmate.participant.service.ParticipantService;

import lombok.RequiredArgsConstructor;

/**
 * 체크리스트 (SUP-02-01 목록, SUP-02-02 추가·수정·삭제, SUP-02-03 완료 체크, SUP-02-04 개인별 체크리스트).
 * - 보기: 이 여행의 모든 참여자(휴지통 여행은 막음). 모두가 모두의 개인 체크리스트를 본다.
 * - 공동 항목 추가·수정·삭제·체크: 소유자·편집 참여자. 개인 항목: 주인 본인(조회 참여자도 자기 칸은 바꿀 수 있음, 12/04 결정)
 * - 공동 완료 = 지금 소유자·편집 참여자 모두가 체크(Y). 조회 참여자·나간 사람의 체크는 세지 않는다.
 *   공동 항목은 IS_COMPLETED를 쓰지 않고 볼 때마다 계산한다(DB설계서 v8, 참여자가 바뀌어도 바로 맞음).
 * - 동시 수정은 나중에 저장한 값으로 덮어쓴다. 체크는 사람별이라 서로 덮어쓰지 않는다.
 * - 저장 뒤 다른 참여자 화면 반영은 B의 SyncService (COL-06-01, 커밋된 뒤에만 보냄)
 * - 체크리스트는 공개·복제·AI 요청·PNG에 넣지 않는다.
 */
@Service
@RequiredArgsConstructor
public class ChecklistService {

    static final int SHARED_MAX = 200; // SUP-02-02 공동 여행당
    static final int PERSONAL_MAX = 200; // SUP-02-04 1인당
    static final int CONTENT_MAX = 100;

    private final ChecklistItemRepository itemRepository;
    private final ChecklistCheckRepository checkRepository;
    private final AccountStatusChecker accountStatusChecker;
    private final TripAccessChecker tripAccessChecker;
    private final ParticipantService participantService; // A: 참여자·역할·닉네임
    private final SyncService syncService; // B: 변경 전파

    // ===== SUP-02-01·04 목록 =====

    @Transactional(readOnly = true)
    public ChecklistResponse getChecklist(Long tripId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        TripMember.Role myRole = tripAccessChecker.requireParticipant(tripId, memberId);
        return build(tripId, memberId, myRole);
    }

    // ===== SUP-02-02 공동 항목 / SUP-02-04 개인 항목 추가 =====

    @Transactional
    public ChecklistResponse addShared(Long tripId, ChecklistItemRequest req) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        tripAccessChecker.requireEditor(tripId, memberId);
        String content = cleanContent(req == null ? null : req.content());
        if (itemRepository.countByTripIdAndItemType(tripId, ItemType.SHARED) >= SHARED_MAX) {
            throw new BusinessException(ErrorCode.CHECKLIST_SHARED_LIMIT);
        }
        ChecklistItem item = itemRepository.save(ChecklistItem.create(tripId, ItemType.SHARED, content, memberId));
        return afterChange(tripId, memberId, item.getItemId());
    }

    @Transactional
    public ChecklistResponse addPersonal(Long tripId, ChecklistItemRequest req) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        tripAccessChecker.requireParticipant(tripId, memberId); // SUP-02-04 조회 참여자도 자기 칸은 추가 가능 (12/04 결정)
        String content = cleanContent(req == null ? null : req.content());
        if (itemRepository.countByTripIdAndItemTypeAndCreatedBy(tripId, ItemType.PERSONAL, memberId) >= PERSONAL_MAX) {
            throw new BusinessException(ErrorCode.CHECKLIST_PERSONAL_LIMIT);
        }
        ChecklistItem item = itemRepository.save(ChecklistItem.create(tripId, ItemType.PERSONAL, content, memberId));
        return afterChange(tripId, memberId, item.getItemId());
    }

    // ===== SUP-02-02·04 내용 수정 =====

    @Transactional
    public ChecklistResponse updateContent(Long tripId, Long itemId, ChecklistItemRequest req) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        ChecklistItem item = findEditable(tripId, itemId, memberId);
        item.changeContent(cleanContent(req == null ? null : req.content()));
        return afterChange(tripId, memberId, itemId);
    }

    // ===== SUP-02-02·04 삭제 (공동은 화면이 확인 창을 거침, 개인은 바로) =====

    @Transactional
    public ChecklistResponse delete(Long tripId, Long itemId) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        ChecklistItem item = findEditable(tripId, itemId, memberId);
        itemRepository.delete(item); // 사람별 체크는 DB가 함께 지움(ON DELETE CASCADE)
        return afterChange(tripId, memberId, itemId);
    }

    // ===== SUP-02-03 공동 항목 내 체크 =====

    @Transactional
    public ChecklistResponse checkShared(Long tripId, Long itemId, boolean checked) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        ChecklistItem item = findEditable(tripId, itemId, memberId);
        if (!item.isShared()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        // 처음 체크하면 내 행을 만들고(Y), 끄면 N. 내 행만 바꾸므로 다른 사람 체크를 덮어쓰지 않는다
        checkRepository.findByItemIdAndMemberId(itemId, memberId)
                .ifPresentOrElse(c -> c.changeChecked(checked),
                        () -> checkRepository.save(ChecklistCheck.create(itemId, memberId, checked)));
        return afterChange(tripId, memberId, itemId);
    }

    // ===== SUP-02-04 개인 항목 체크 =====

    @Transactional
    public ChecklistResponse completePersonal(Long tripId, Long itemId, boolean completed) {
        Long memberId = accountStatusChecker.requireLoginMemberId();
        ChecklistItem item = findEditable(tripId, itemId, memberId);
        if (item.isShared()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        item.changeCompleted(completed);
        return afterChange(tripId, memberId, itemId);
    }

    // ===== 다른 파트가 부르는 함수 =====

    /**
     * COL-04-01 나가기·COL-04-02 내보내기: 그 여행의 그 회원 개인 체크리스트를 모두 지운다(공동 항목·체크는 그대로).
     * 다시 참여해도 복구하지 않는다. 권한 검사 없음: A의 처리 안에서(같은 트랜잭션) 부른다.
     * 지운 항목이 있으면 그 여행 체크리스트 화면에 변경을 알린다(커밋된 뒤에만 보냄).
     * 돌려주는 값: 지운 개인 항목 수
     */
    @Transactional
    public int deletePersonalItems(Long tripId, Long memberId) {
        List<ChecklistItem> items = itemRepository.findByTripIdAndItemTypeAndCreatedBy(tripId, ItemType.PERSONAL, memberId);
        if (items.isEmpty()) {
            return 0;
        }
        itemRepository.deleteAll(items);
        syncService.publishTripChange(tripId, ChangeType.CHECKLIST_ITEM,
                items.stream().map(ChecklistItem::getItemId).toList(), memberId);
        return items.size();
    }

    /**
     * TRP-02-03 메인 화면 다가오는 여행 카드 "체크리스트 done/total 완료" (B의 MainService가 부름).
     * 공동 항목만 센다. 완료 기준은 탭과 같다(지금 소유자·편집 참여자 모두 체크). 권한 검사 없음(B가 이미 확인).
     */
    @Transactional(readOnly = true)
    public ChecklistResponse.Progress countSharedProgress(Long tripId) {
        List<ChecklistItem> shared = itemRepository.findByTripIdAndItemType(tripId, ItemType.SHARED);
        if (shared.isEmpty()) {
            return new ChecklistResponse.Progress(0, 0);
        }
        Set<Long> editors = editorIds(participantService.findParticipants(tripId));
        Map<Long, Long> checkedCounts = countByItem(checksOf(shared), editors);
        int done = (int) shared.stream()
                .filter(i -> isDone(checkedCounts.getOrDefault(i.getItemId(), 0L).intValue(), editors.size()))
                .count();
        return new ChecklistResponse.Progress(done, shared.size());
    }

    // ===== 내부 =====

    /**
     * 바꿀 수 있는 항목 찾기. 다른 여행 항목·없는 항목은 RESOURCE_NOT_ACCESSIBLE.
     * 공동: 소유자·편집 참여자 / 개인: 참여자(조회 참여자 포함, 12/04 결정)이면서 주인 본인(소유자도 남의 개인 항목은 못 바꿈)
     */
    private ChecklistItem findEditable(Long tripId, Long itemId, Long memberId) {
        tripAccessChecker.requireParticipant(tripId, memberId); // 저장 직전 현재 참여 확인
        ChecklistItem item = itemRepository.findById(itemId)
                .filter(i -> Objects.equals(i.getTripId(), tripId))
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        if (item.isShared()) {
            tripAccessChecker.requireEditor(tripId, memberId); // SUP-02-02·03 조회 참여자 -> "편집 권한이 없어요."
        } else if (!Objects.equals(item.getCreatedBy(), memberId)) {
            throw new BusinessException(ErrorCode.CHECKLIST_NOT_OWNER); // SUP-02-04 남의 개인 항목
        }
        return item;
    }

    private ChecklistResponse afterChange(Long tripId, Long memberId, Long itemId) {
        syncService.publishTripChange(tripId, ChangeType.CHECKLIST_ITEM, List.of(itemId), memberId);
        TripMember.Role role = participantService.findRole(tripId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
        return build(tripId, memberId, role);
    }

    private ChecklistResponse build(Long tripId, Long memberId, TripMember.Role myRole) {
        List<ParticipantResponse> participants = participantService.findParticipants(tripId);
        Set<Long> editors = editorIds(participants);
        List<ParticipantResponse> editorList = participants.stream() // 참여자 목록 순서 (소유자 -> 편집, 참여 순)
                .filter(p -> editors.contains(p.memberId()))
                .toList();
        List<ChecklistItem> all = itemRepository.findByTripIdOrderByItemIdAsc(tripId);

        // 공동
        List<ChecklistItem> shared = all.stream().filter(ChecklistItem::isShared).toList();
        List<ChecklistCheck> checks = checksOf(shared);
        Map<Long, Long> checkedCounts = countByItem(checks, editors);
        Set<Long> mine = checks.stream()
                .filter(c -> Objects.equals(c.getMemberId(), memberId))
                .map(ChecklistCheck::getItemId)
                .collect(Collectors.toSet());
        Map<Long, Set<Long>> checkedBy = checks.stream() // 항목별 체크(Y)한 회원
                .collect(Collectors.groupingBy(ChecklistCheck::getItemId,
                        Collectors.mapping(ChecklistCheck::getMemberId, Collectors.toSet())));
        List<ChecklistResponse.SharedItem> sharedItems = sortDoneLast(shared.stream()
                .map(i -> {
                    int checked = checkedCounts.getOrDefault(i.getItemId(), 0L).intValue();
                    Set<Long> by = checkedBy.getOrDefault(i.getItemId(), Set.of());
                    List<ChecklistResponse.Member> unchecked = editorList.stream() // SUP-02-01 아직 체크 안 한 사람
                            .filter(p -> !by.contains(p.memberId()))
                            .map(p -> new ChecklistResponse.Member(p.memberId(), p.nickname()))
                            .toList();
                    return new ChecklistResponse.SharedItem(i.getItemId(), i.getContent(), checked, editors.size(),
                            mine.contains(i.getItemId()), isDone(checked, editors.size()), unchecked);
                })
                .toList(), ChecklistResponse.SharedItem::completed, ChecklistResponse.SharedItem::itemId);
        int sharedDone = (int) sharedItems.stream().filter(ChecklistResponse.SharedItem::completed).count();

        // 개인: 지금 참여자마다 한 칸(내 칸 맨 앞). 참여자 목록에 없는 사람(탈퇴 처리 중)의 항목은 보이지 않는다
        Map<Long, List<ChecklistItem>> personalByOwner = all.stream()
                .filter(i -> !i.isShared() && i.getCreatedBy() != null)
                .collect(Collectors.groupingBy(ChecklistItem::getCreatedBy));
        List<ChecklistResponse.Personal> personal = new ArrayList<>();
        for (ParticipantResponse p : participants) {
            List<ChecklistResponse.PersonalItem> items = sortDoneLast(
                    personalByOwner.getOrDefault(p.memberId(), List.of()).stream()
                            .map(i -> new ChecklistResponse.PersonalItem(i.getItemId(), i.getContent(),
                                    Boolean.TRUE.equals(i.getCompleted())))
                            .toList(),
                    ChecklistResponse.PersonalItem::completed, ChecklistResponse.PersonalItem::itemId);
            int done = (int) items.stream().filter(ChecklistResponse.PersonalItem::completed).count();
            boolean me = Objects.equals(p.memberId(), memberId);
            ChecklistResponse.Personal section = new ChecklistResponse.Personal(p.memberId(), p.nickname(), me, done,
                    items.size(), items);
            if (me) {
                personal.add(0, section);
            } else {
                personal.add(section);
            }
        }

        boolean canEdit = myRole != TripMember.Role.VIEWER; // 공동 항목 편집 가능 여부 (내 개인 칸은 누구나 바꿀 수 있음)
        return new ChecklistResponse(tripId, memberId, myRole, canEdit,
                new ChecklistResponse.Shared(sharedDone, sharedItems.size(), editors.size(), sharedItems), personal);
    }

    // 전체 인원 = 지금 소유자·편집 참여자 (조회 참여자는 세지 않음, 11/13 결정)
    private static Set<Long> editorIds(List<ParticipantResponse> participants) {
        return participants.stream()
                .filter(p -> p.role() != TripMember.Role.VIEWER)
                .map(ParticipantResponse::memberId)
                .collect(Collectors.toSet());
    }

    // 공동 항목들의 체크 여부 Y 행
    private List<ChecklistCheck> checksOf(List<ChecklistItem> shared) {
        return shared.isEmpty() ? List.of()
                : checkRepository.findByItemIdInAndCheckedTrue(shared.stream().map(ChecklistItem::getItemId).toList());
    }

    // 항목별 체크한 인원 (지금 소유자·편집 참여자 중 Y만. 조회 참여자·나간 사람의 체크는 세지 않음)
    private static Map<Long, Long> countByItem(List<ChecklistCheck> checks, Set<Long> editors) {
        return checks.stream()
                .filter(c -> editors.contains(c.getMemberId()))
                .collect(Collectors.groupingBy(ChecklistCheck::getItemId, Collectors.counting()));
    }

    // 완료 = 소유자·편집 참여자가 모두 체크 (인원이 0이면 완료 아님)
    static boolean isDone(int checked, int memberCount) {
        return memberCount > 0 && checked >= memberCount;
    }

    // 정렬: 안 끝난 항목(항목 ID 순) -> 완료 항목(항목 ID 순)
    private static <T> List<T> sortDoneLast(List<T> items, Predicate<T> done, Function<T, Long> id) {
        return items.stream()
                .sorted(Comparator.comparing((T t) -> done.test(t)).thenComparing(id))
                .toList();
    }

    /**
     * SUP-02-02 내용 1~100자 한 줄. 제어문자(줄바꿈·탭 등) 묶음은 공백 1칸으로 바꾸고 앞뒤 공백을 지운다(TRP-01-01 규칙).
     * 공백만이면 빈 값 → 저장하지 않음(정의서: 안내 없음. 화면은 보내지 않는다)
     */
    static String cleanContent(String raw) {
        String v = raw == null ? "" : raw.replaceAll("\\p{Cc}+", " ").strip();
        int length = v.codePointCount(0, v.length());
        if (length < 1 || length > CONTENT_MAX) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        return v;
    }
}
