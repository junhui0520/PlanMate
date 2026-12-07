package com.planmate.checklist.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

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
import com.planmate.participant.entity.TripMember.Role;
import com.planmate.participant.service.ParticipantService;

/**
 * SUP-02-01~04 체크리스트 서버 확인. DB·A 권한·B 전파는 가짜(Mock).
 * 참여자: 1번 소유자(나), 2번 편집, 3번 조회 → 공동 항목 전체 인원 2명
 */
class ChecklistServiceTest {

    private static final Long TRIP = 10L;
    private static final Long ME = 1L;
    private static final Long EDITOR = 2L;
    private static final Long VIEWER = 3L;

    private ChecklistItemRepository items;
    private ChecklistCheckRepository checks;
    private AccountStatusChecker account;
    private TripAccessChecker access;
    private ParticipantService participants;
    private SyncService sync;
    private ChecklistService service;
    private final List<ChecklistItem> stored = new ArrayList<>();
    private final List<ChecklistCheck> storedChecks = new ArrayList<>();
    private long nextId = 100;

    @BeforeEach
    void setUp() {
        items = mock(ChecklistItemRepository.class);
        checks = mock(ChecklistCheckRepository.class);
        account = mock(AccountStatusChecker.class);
        access = mock(TripAccessChecker.class);
        participants = mock(ParticipantService.class);
        sync = mock(SyncService.class);
        loginAs(ME, Role.OWNER);
        when(participants.findParticipants(TRIP)).thenReturn(List.of(
                new ParticipantResponse(ME, "지은", Role.OWNER),
                new ParticipantResponse(EDITOR, "민수", Role.EDITOR),
                new ParticipantResponse(VIEWER, "하늘", Role.VIEWER)));
        when(items.findByTripIdOrderByItemIdAsc(TRIP)).thenAnswer(inv -> stored.stream()
                .sorted((a, b) -> Long.compare(a.getItemId(), b.getItemId())).toList());
        when(items.findByTripIdAndItemType(eq(TRIP), any())).thenAnswer(inv -> stored.stream()
                .filter(i -> i.getItemType() == inv.getArgument(1)).toList());
        when(items.findById(any())).thenAnswer(inv -> stored.stream()
                .filter(i -> i.getItemId().equals(inv.getArgument(0))).findFirst());
        when(items.save(any())).thenAnswer(inv -> {
            ChecklistItem i = inv.getArgument(0);
            ReflectionTestUtils.setField(i, "itemId", nextId++);
            stored.add(i);
            return i;
        });
        when(checks.findByItemIdInAndCheckedTrue(anyList())).thenAnswer(inv -> {
            List<Long> ids = inv.getArgument(0);
            return storedChecks.stream().filter(c -> ids.contains(c.getItemId()) && c.getChecked()).toList();
        });
        when(checks.findByItemIdAndMemberId(any(), any())).thenAnswer(inv -> storedChecks.stream()
                .filter(c -> c.getItemId().equals(inv.getArgument(0)) && c.getMemberId().equals(inv.getArgument(1)))
                .findFirst());
        when(checks.save(any())).thenAnswer(inv -> {
            storedChecks.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
        service = new ChecklistService(items, checks, account, access, participants, sync);
    }

    private void loginAs(Long memberId, Role role) {
        when(account.requireLoginMemberId()).thenReturn(memberId);
        when(access.requireParticipant(TRIP, memberId)).thenReturn(role);
        when(participants.findRole(TRIP, memberId)).thenReturn(Optional.of(role));
        if (role == Role.VIEWER) {
            doThrow(new BusinessException(ErrorCode.EDIT_PERMISSION_DENIED)).when(access).requireEditor(TRIP, memberId);
        }
    }

    private ChecklistItem item(long id, ItemType type, String content, Long owner) {
        ChecklistItem i = ChecklistItem.create(TRIP, type, content, owner);
        ReflectionTestUtils.setField(i, "itemId", id);
        stored.add(i);
        return i;
    }

    private void check(long itemId, Long memberId, boolean checked) {
        storedChecks.add(ChecklistCheck.create(itemId, memberId, checked));
    }

    private static void assertCode(ErrorCode code, Runnable r) {
        BusinessException e = assertThrows(BusinessException.class, r::run);
        assertEquals(code, e.getErrorCode());
    }

    private static ChecklistItemRequest req(String content) {
        return new ChecklistItemRequest(content);
    }

    // ===== SUP-02-01 목록

    @Test
    void 공동_완료는_소유자와_편집_참여자가_모두_체크해야_하고_조회_참여자_체크는_세지_않는다() {
        item(1, ItemType.SHARED, "여권", ME);
        item(2, ItemType.SHARED, "환전", ME);
        check(1, ME, true);
        check(1, EDITOR, true);
        check(2, ME, true);
        check(2, VIEWER, true); // 조회 참여자 체크는 세지 않음
        check(2, EDITOR, false); // 끈 체크(N)

        ChecklistResponse res = service.getChecklist(TRIP);

        assertEquals(2, res.shared().memberCount());
        assertEquals(1, res.shared().doneCount());
        assertEquals(2, res.shared().totalCount());
        // 넣은 순서 그대로: 완료 항목(1)도 맨 아래로 가지 않는다 (12/07 D 결정)
        ChecklistResponse.SharedItem first = res.shared().items().get(0);
        assertEquals(1L, first.itemId());
        assertEquals(2, first.checkedCount());
        assertTrue(first.completed());
        ChecklistResponse.SharedItem second = res.shared().items().get(1);
        assertEquals(2L, second.itemId());
        assertEquals(1, second.checkedCount());
        assertFalse(second.completed());
        assertTrue(second.checkedByMe());
    }

    @Test
    void 공동_항목마다_아직_체크_안_한_소유자_편집_참여자를_참여자_순서로_주고_완료면_빈_목록() {
        item(1, ItemType.SHARED, "여권", ME);
        item(2, ItemType.SHARED, "환전", ME);
        item(3, ItemType.SHARED, "유심", ME);
        check(1, ME, true);
        check(1, EDITOR, true); // 1: 모두 체크 → 완료
        check(2, EDITOR, true);
        check(2, VIEWER, true); // 조회 참여자 체크는 세지 않음
        check(3, ME, false); // 끈 체크(N)는 체크 안 한 것

        ChecklistResponse res = service.getChecklist(TRIP);

        // 정렬: 넣은 순서 1·2·3 그대로 (완료 1이 맨 앞에 남음)
        assertEquals(List.of(1L, 2L, 3L), res.shared().items().stream().map(ChecklistResponse.SharedItem::itemId).toList());
        assertEquals(List.of(), uncheckedOf(res, 1L));
        assertEquals(List.of("지은"), uncheckedOf(res, 2L));
        assertEquals(List.of("지은", "민수"), uncheckedOf(res, 3L)); // 소유자 -> 편집 순, 조회 참여자(하늘)는 없음
        assertEquals(ME, res.shared().items().stream().filter(i -> i.itemId() == 2L).findFirst().orElseThrow()
                .unchecked().get(0).memberId());
    }

    private static List<String> uncheckedOf(ChecklistResponse res, long itemId) {
        return res.shared().items().stream().filter(i -> i.itemId() == itemId).findFirst().orElseThrow()
                .unchecked().stream().map(ChecklistResponse.Member::nickname).toList();
    }

    @Test
    void 탈퇴_처리_중_회원은_칸도_없고_공동_체크_인원에도_들지_않는다() {
        // ACC-06-03: A 참여자 목록(findParticipants)이 정상 회원만 주므로 탈퇴 처리 중 회원(WITHDRAWN)은 빠진다. 행은 지우지 않음
        Long withdrawn = 99L;
        item(1, ItemType.SHARED, "여권", ME);
        item(2, ItemType.PERSONAL, "탈퇴 회원 우산", withdrawn);
        check(1, ME, true);
        check(1, EDITOR, true);
        check(1, withdrawn, true); // 세지 않음

        ChecklistResponse res = service.getChecklist(TRIP);

        assertEquals(2, res.shared().memberCount());
        assertEquals(2, res.shared().items().get(0).checkedCount());
        assertTrue(res.shared().items().get(0).completed());
        assertEquals(List.of(), res.shared().items().get(0).unchecked()); // 아직 안 한 사람에도 없음
        assertTrue(res.personal().stream().noneMatch(p -> p.memberId().equals(withdrawn)));
        verify(items, never()).delete(any());
        verify(items, never()).deleteAll(any());
    }

    @Test
    void 개인_체크리스트는_참여자마다_한_칸이고_내_칸이_맨_앞이며_넣은_순서_그대로() {
        loginAs(EDITOR, Role.EDITOR);
        ChecklistItem done = item(1, ItemType.PERSONAL, "보조배터리", EDITOR);
        done.changeCompleted(true);
        item(2, ItemType.PERSONAL, "상비약", EDITOR);
        item(3, ItemType.PERSONAL, "카메라", ME);
        item(4, ItemType.PERSONAL, "탈퇴 처리 중 회원 것", 99L); // 참여자 목록에 없으면 안 보임

        ChecklistResponse res = service.getChecklist(TRIP);

        assertEquals(3, res.personal().size());
        ChecklistResponse.Personal mine = res.personal().get(0);
        assertEquals(EDITOR, mine.memberId());
        assertTrue(mine.me());
        assertEquals(1, mine.doneCount());
        assertEquals(2, mine.totalCount());
        assertEquals(List.of(1L, 2L), mine.items().stream().map(ChecklistResponse.PersonalItem::itemId).toList()); // 완료 1도 제자리
        assertEquals(ME, res.personal().get(1).memberId());
        assertEquals(VIEWER, res.personal().get(2).memberId());
        assertEquals(0, res.personal().get(2).totalCount());
        assertTrue(res.canEdit());
    }

    @Test
    void 조회_참여자는_공동_항목은_보기만_하고_완료_인원에도_들지_않는다() {
        loginAs(VIEWER, Role.VIEWER);
        item(1, ItemType.SHARED, "여권", ME);

        ChecklistResponse res = service.getChecklist(TRIP);
        assertFalse(res.canEdit()); // 공동 편집 불가
        assertEquals(2, res.shared().memberCount()); // 소유자·편집 참여자만
        assertCode(ErrorCode.EDIT_PERMISSION_DENIED, () -> service.addShared(TRIP, req("숙소 예약")));
        assertCode(ErrorCode.EDIT_PERMISSION_DENIED, () -> service.checkShared(TRIP, 1L, true));
        assertCode(ErrorCode.EDIT_PERMISSION_DENIED, () -> service.updateContent(TRIP, 1L, req("여권 챙기기")));
        assertCode(ErrorCode.EDIT_PERMISSION_DENIED, () -> service.delete(TRIP, 1L));
        verify(sync, never()).publishTripChange(any(), any(), any(), any());
        verify(items, never()).delete(any());
    }

    @Test
    void 조회_참여자도_내_개인_항목은_추가_수정_체크_삭제할_수_있다() {
        // SUP-02-04 12/04 결정: 조회 참여자도 자기 칸은 바꿀 수 있음
        loginAs(VIEWER, Role.VIEWER);
        item(2, ItemType.PERSONAL, "우산", VIEWER);
        item(3, ItemType.PERSONAL, "카메라", ME);

        ChecklistResponse added = service.addPersonal(TRIP, req("선글라스"));
        assertTrue(added.personal().get(0).me());
        assertTrue(added.personal().get(0).items().stream().anyMatch(i -> i.content().equals("선글라스")));
        assertEquals("접이식 우산", service.updateContent(TRIP, 2L, req("접이식 우산")).personal().get(0).items().stream()
                .filter(i -> i.itemId() == 2L).findFirst().orElseThrow().content());
        assertTrue(service.completePersonal(TRIP, 2L, true).personal().get(0).items().stream()
                .filter(i -> i.itemId() == 2L).findFirst().orElseThrow().completed());
        service.delete(TRIP, 2L);
        verify(items).delete(stored.get(0));

        // 남의 개인 항목은 여전히 못 바꿈
        assertCode(ErrorCode.CHECKLIST_NOT_OWNER, () -> service.updateContent(TRIP, 3L, req("렌즈")));
        assertCode(ErrorCode.CHECKLIST_NOT_OWNER, () -> service.completePersonal(TRIP, 3L, true));
        assertCode(ErrorCode.CHECKLIST_NOT_OWNER, () -> service.delete(TRIP, 3L));
    }

    // ===== SUP-02-02 추가·수정·삭제

    @Test
    void 공동_항목_추가는_제어문자를_공백으로_바꾸고_전파한다() {
        ChecklistResponse res = service.addShared(TRIP, req("  여권\t\n챙기기  "));

        assertEquals("여권 챙기기", res.shared().items().get(0).content());
        verify(sync).publishTripChange(TRIP, ChangeType.CHECKLIST_ITEM, List.of(100L), ME);
    }

    @Test
    void 내용은_1에서_100자() {
        assertCode(ErrorCode.INVALID_INPUT, () -> service.addShared(TRIP, req("   ")));
        assertCode(ErrorCode.INVALID_INPUT, () -> service.addShared(TRIP, req(null)));
        assertCode(ErrorCode.INVALID_INPUT, () -> service.addShared(TRIP, req("가".repeat(101))));
        assertEquals(100, ChecklistService.cleanContent("가".repeat(100)).length());
        // 이모지 같은 글자도 한 글자로 센다
        assertEquals("😀".repeat(100), ChecklistService.cleanContent("😀".repeat(100)));
    }

    @Test
    void 공동은_여행당_개인은_1인당_200개() {
        when(items.countByTripIdAndItemType(TRIP, ItemType.SHARED)).thenReturn(200L);
        assertCode(ErrorCode.CHECKLIST_SHARED_LIMIT, () -> service.addShared(TRIP, req("여권")));

        when(items.countByTripIdAndItemTypeAndCreatedBy(TRIP, ItemType.PERSONAL, ME)).thenReturn(200L);
        assertCode(ErrorCode.CHECKLIST_PERSONAL_LIMIT, () -> service.addPersonal(TRIP, req("우산")));

        when(items.countByTripIdAndItemTypeAndCreatedBy(TRIP, ItemType.PERSONAL, ME)).thenReturn(199L);
        ChecklistResponse res = service.addPersonal(TRIP, req("우산"));
        assertEquals("우산", res.personal().get(0).items().get(0).content());
    }

    @Test
    void 공동_항목은_편집_참여자도_고치고_지울_수_있다() {
        item(1, ItemType.SHARED, "여권", ME);
        loginAs(EDITOR, Role.EDITOR);

        assertEquals("여권 챙기기", service.updateContent(TRIP, 1L, req("여권 챙기기")).shared().items().get(0).content());
        service.delete(TRIP, 1L);

        verify(items).delete(stored.get(0));
    }

    @Test
    void 개인_항목은_소유자라도_남의_것은_바꿀_수_없다() {
        item(1, ItemType.PERSONAL, "카메라", EDITOR);

        assertCode(ErrorCode.CHECKLIST_NOT_OWNER, () -> service.updateContent(TRIP, 1L, req("렌즈")));
        assertCode(ErrorCode.CHECKLIST_NOT_OWNER, () -> service.delete(TRIP, 1L));
        assertCode(ErrorCode.CHECKLIST_NOT_OWNER, () -> service.completePersonal(TRIP, 1L, true));
    }

    @Test
    void 다른_여행_항목이나_없는_항목은_볼_수_없는_내용() {
        ChecklistItem other = ChecklistItem.create(99L, ItemType.SHARED, "남의 여행", ME);
        ReflectionTestUtils.setField(other, "itemId", 5L);
        stored.add(other);

        assertCode(ErrorCode.RESOURCE_NOT_ACCESSIBLE, () -> service.updateContent(TRIP, 5L, req("x")));
        assertCode(ErrorCode.RESOURCE_NOT_ACCESSIBLE, () -> service.delete(TRIP, 404L));
    }

    // ===== SUP-02-03 공동 체크

    @Test
    void 처음_체크하면_내_행을_만들고_끄면_N으로_바꾼다() {
        item(1, ItemType.SHARED, "여권", ME);
        check(1, EDITOR, true);

        ChecklistResponse on = service.checkShared(TRIP, 1L, true);
        assertEquals(1, storedChecks.stream().filter(c -> c.getMemberId().equals(ME)).count());
        assertTrue(on.shared().items().get(0).completed());
        assertEquals(1, on.shared().doneCount());

        ChecklistResponse off = service.checkShared(TRIP, 1L, false);
        assertFalse(off.shared().items().get(0).checkedByMe());
        assertEquals(1, off.shared().items().get(0).checkedCount()); // 편집 참여자 체크는 그대로
        assertEquals(1, storedChecks.stream().filter(c -> c.getMemberId().equals(ME)).count()); // 행은 하나
    }

    @Test
    void 개인_항목은_공동_체크_주소로_바꿀_수_없고_반대도_같다() {
        item(1, ItemType.PERSONAL, "우산", ME);
        item(2, ItemType.SHARED, "여권", ME);

        assertCode(ErrorCode.INVALID_INPUT, () -> service.checkShared(TRIP, 1L, true));
        assertCode(ErrorCode.INVALID_INPUT, () -> service.completePersonal(TRIP, 2L, true));
        assertTrue(service.completePersonal(TRIP, 1L, true).personal().get(0).items().get(0).completed());
    }

    // ===== 다른 파트가 부르는 함수

    @Test
    void 나가기_내보내기_때_그_회원의_개인_항목만_지우고_전파한다() {
        ChecklistItem a = item(1, ItemType.PERSONAL, "우산", EDITOR);
        ChecklistItem b = item(2, ItemType.PERSONAL, "카메라", EDITOR);
        when(items.findByTripIdAndItemTypeAndCreatedBy(TRIP, ItemType.PERSONAL, EDITOR)).thenReturn(List.of(a, b));

        assertEquals(2, service.deletePersonalItems(TRIP, EDITOR));
        verify(items).deleteAll(List.of(a, b));
        verify(sync).publishTripChange(TRIP, ChangeType.CHECKLIST_ITEM, List.of(1L, 2L), EDITOR);

        when(items.findByTripIdAndItemTypeAndCreatedBy(TRIP, ItemType.PERSONAL, ME)).thenReturn(List.of());
        assertEquals(0, service.deletePersonalItems(TRIP, ME));
        verify(sync, never()).publishTripChange(eq(TRIP), any(), eq(List.of()), any());
    }

    @Test
    void 메인_화면_완료_수는_공동_항목만_센다() {
        item(1, ItemType.SHARED, "여권", ME);
        item(2, ItemType.SHARED, "환전", ME);
        item(3, ItemType.PERSONAL, "우산", ME);
        check(1, ME, true);
        check(1, EDITOR, true);
        check(2, ME, true);

        ChecklistResponse.Progress p = service.countSharedProgress(TRIP);
        assertEquals(1, p.done());
        assertEquals(2, p.total());

        stored.clear();
        assertEquals(new ChecklistResponse.Progress(0, 0), service.countSharedProgress(TRIP));
    }
}
