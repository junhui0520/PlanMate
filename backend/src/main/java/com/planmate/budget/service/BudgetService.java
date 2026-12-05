package com.planmate.budget.service;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.planmate.budget.dto.BudgetItemRequest;
import com.planmate.budget.dto.BudgetListResponse;
import com.planmate.budget.dto.BudgetItemResponse;
import com.planmate.budget.dto.ExchangeRateResponse;
import com.planmate.budget.dto.PeopleChangeCountResponse;
import com.planmate.budget.dto.RouteFareItemRequest;
import com.planmate.budget.entity.BudgetItem;
import com.planmate.budget.entity.BudgetItem.Scope;
import com.planmate.budget.repository.BudgetItemRepository;
import com.planmate.collab.dto.SyncMessage.ChangeType;
import com.planmate.collab.service.SyncService;
import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.common.security.TripAccessChecker;
import com.planmate.member.service.MemberService;
import com.planmate.participant.service.ParticipantService;
import com.planmate.participant.entity.TripMember;
import com.planmate.route.entity.RouteSegment;
import com.planmate.trip.dto.TripBasicInfo;
import com.planmate.trip.service.TripService;

import lombok.RequiredArgsConstructor;

/**
 * 경비 항목 관리 (BUD-01).
 */
@Service
@RequiredArgsConstructor
public class BudgetService {

	static final int NAME_MAX = 50; // BUD-01-02 항목명 1~50자
	static final int MEMO_MAX = 200; // BUD-01-02 메모 0~200자
	static final int ITEM_LIMIT = 200; // BUD-01-02 공통 경비 여행당·개인 경비 회원마다 최대 200개
	static final BigDecimal MAX_AMOUNT_KRW = new BigDecimal("100000000"); // BUD-01-02 금액 최대 1억(원화 기준)
	private static final String KRW = "KRW";

	private final BudgetItemRepository budgetItemRepository;
	private final ExchangeRateService exchangeRateService;
	private final AccountStatusChecker accountStatusChecker; // A: 로그인 회원
	private final TripAccessChecker tripAccessChecker; // A: 여행 참여자·역할·휴지통 검사
	private final TripService tripService; // B: 여행 인원·날짜·나라 코드 (findBasicInfo)
	private final SyncService syncService; // B: 저장 뒤 다른 참여자 화면에 알림 (COL-06-01)
	private final ParticipantService participantService; // A: 참여자 닉네임 (COL-03-01)
	private final MemberService memberService; // A: 탈퇴 처리 중 회원 ID (ACC-06-03)

	/**
	 * BUD-01-01 여행 경비 목록 (공통·개인 모두, 추가한 순서) + 경비 탭이 쓰는 여행 정보.
	 * 개인 경비도 모든 참여자가 볼 수 있다.
	 * 권한: 로그인한 이 여행의 참여자(소유자·편집·조회), 휴지통 여행은 막음 (ACC-07)
	 * participants(개인 경비 카드 주인 닉네임)는 A의 참여자 목록(ParticipantService.findParticipants, 정상 회원만).
	 * ACC-06-03 탈퇴 처리 중(2주 보관) 회원의 개인 경비는 다른 사람에게 보이지 않게 목록에서 뺀다(DB에서는 지우지 않음,
	 * 2주 뒤 A가 deletePersonalItems로 지움). 공통 경비는 만든 사람이 탈퇴해도 그대로 보인다.
	 */
	@Transactional(readOnly = true)
	public BudgetListResponse getBudgetList(Long tripId) {
		Long memberId = accountStatusChecker.requireLoginMemberId();
		TripMember.Role myRole = tripAccessChecker.requireParticipant(tripId, memberId);
		TripBasicInfo trip = tripInfo(tripId);
		Set<Long> withdrawn = memberService.findWithdrawnMemberIds();
		List<BudgetItemResponse> items = budgetItemRepository.findByTripIdOrderByItemIdAsc(tripId).stream()
				.filter(i -> i.getScope() != Scope.PERSONAL || !withdrawn.contains(i.getCreatedBy())) // ACC-06-03
				.map(BudgetItemResponse::from)
				.toList();
		String localCurrency = CountryCurrency.of(trip.countryCode());
		String defaultCurrency = CountryCurrency.defaultFor(localCurrency, todayKrwPerOne().keySet());
		return new BudgetListResponse(tripId, localCurrency, defaultCurrency, trip.peopleCount(),
				tripDays(trip), memberId, myRole, participants(tripId), items);
	}

	// COL-03-01 참여자 (소유자 -> 편집 -> 조회, 참여 순). A가 정상 회원만 준다
	private List<BudgetListResponse.Participant> participants(Long tripId) {
		return participantService.findParticipants(tripId).stream()
				.map(p -> new BudgetListResponse.Participant(p.memberId(), p.nickname()))
				.toList();
	}

	/**
	 * B의 여행 기본 정보 (인원·시작일·종료일·나라 코드). 참여자 검사를 통과한 뒤 부른다.
	 * 그사이 여행이 지워졌으면 참여자 검사와 같은 "볼 수 없는 내용"으로 막는다.
	 */
	TripBasicInfo tripInfo(Long tripId) {
		return tripService.findBasicInfo(tripId)
				.orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_ACCESSIBLE));
	}

	// 여행 일수: 시작일~종료일 (당일치기 1일, 최대 7일)
	static int tripDays(TripBasicInfo trip) {
		return (int) ChronoUnit.DAYS.between(trip.startDate(), trip.endDate()) + 1;
	}

	/**
	 * BUD-01-02 경비 항목 추가. 화면에서 막는 값도 서버에서 다시 검사한다(AGENTS §6).
	 * 권한: 공통·개인 모두 소유자·편집 참여자만(조회 참여자 불가), 저장 직전에 역할을 다시 확인한다(ACC-07).
	 * 저장 후 다른 참여자 화면 반영은 B의 SyncService (COL-06-01, 커밋된 뒤에만 보냄)
	 * 예산 기준 계산(BUD-02-01)의 여행 인원은 B의 여행 기본 정보에서 읽는다.
	 */
	@Transactional
	public BudgetItemResponse addBudgetItem(Long tripId, BudgetItemRequest req) {
		Long memberId = accountStatusChecker.requireLoginMemberId();
		if (req.scope() == null || req.category() == null) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
		boolean common = req.scope() == Scope.COMMON;

		// 권한: 공통은 소유자·편집 참여자, 개인도 소유자·편집 참여자(새 항목은 항상 본인 것, 조회 참여자 불가)
		// 정한 내용(11/26): 개인 경비 문구는 기능정의서에 없어 공통 EDIT_PERMISSION_CHANGED 사용
		tripAccessChecker.requireEditor(tripId, memberId,
				common ? ErrorCode.BUDGET_COMMON_EDIT_FORBIDDEN : ErrorCode.EDIT_PERMISSION_CHANGED);

		String name = checkName(req.name());
		String memo = checkMemo(common, req.memo());
		checkCalcType(common, req.calcType());
		String currency = checkCurrency(req.currency(), tripId);

		// BUD-02-01 예산 기준 계산이면 금액은 서버가 정해진 산식으로만 계산한다 (여행 인원은 B의 여행 정보)
		RuleResult rule = req.budgetRule() == null ? null
				: applyBudgetRule(req, common, currency, tripInfo(tripId).peopleCount());
		BigDecimal amount = rule != null ? rule.total() : checkAmount(req.amount(), req.priceUnknown(), currency);
		checkLimit(tripId, memberId, req.scope());

		BudgetItem.AmountSource source = rule != null ? BudgetItem.AmountSource.BUDGET_RULE : BudgetItem.AmountSource.MANUAL;
		BudgetItem item = BudgetItem.create(tripId, req.scope(), req.category(), name,
				common ? req.calcType() : null, amount, currency, source, memo, memberId);
		if (rule != null) {
			item.recordBasis(rule.calcNote(), rule.estimateBasis());
		}
		BudgetItem saved = budgetItemRepository.save(item);
		publishChange(tripId, saved.getItemId(), memberId);
		return BudgetItemResponse.from(saved);
	}

	/** BUD-02-01 계산 결과: 금액, 사람이 읽는 문장(CALC_NOTE), 다시 계산할 수 있는 기준값(ESTIMATE_BASIS) */
	record RuleResult(BigDecimal total, String calcNote, String estimateBasis) {
	}

	static final int RULE_DAYS_MAX = 7; // BUD-02-01 일수 1~7
	static final int RULE_TIMES_MAX = 99; // BUD-02-01 횟수 1~99

	/**
	 * BUD-02-01 예산 기준 계산: 기준 금액 x 선택한 값들(여행 인원 / 일수 / 횟수).
	 * 공통 경비만, 계산 방식은 '전체 금액', 금액 칸은 비워서 보내야 한다(서버가 계산). 금액 규칙은 BUD-01-02와 같다.
	 * 여행 인원을 곱한 항목은 인원이 바뀌면 B가 부르는 onPeopleCountChanged가 ESTIMATE_BASIS로 다시 계산한다(TRP-03-01, 12/04 결정).
	 */
	private RuleResult applyBudgetRule(BudgetItemRequest req, boolean common, String currency, int peopleCount) {
		BudgetItemRequest.BudgetRule rule = req.budgetRule();
		if (!common || req.calcType() != BudgetItem.CalcType.TOTAL || req.amount() != null || req.priceUnknown()) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
		if (rule.baseAmount() == null) {
			throw new BusinessException(ErrorCode.BUDGET_BASE_AMOUNT_REQUIRED);
		}
		if (rule.baseAmount().signum() < 0) {
			throw new BusinessException(ErrorCode.BUDGET_AMOUNT_NEGATIVE);
		}
		if (Math.max(0, rule.baseAmount().stripTrailingZeros().scale()) > BudgetSummaryService.currencyDigits(currency)
				|| (rule.days() != null && (rule.days() < 1 || rule.days() > RULE_DAYS_MAX))
				|| (rule.times() != null && (rule.times() < 1 || rule.times() > RULE_TIMES_MAX))
				|| (rule.multiplyPeople() && peopleCount < 1)) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}

		RuleResult result = computeRule(rule.baseAmount(), currency, rule.multiplyPeople() ? peopleCount : null,
				rule.days(), rule.times());
		checkAmount(result.total(), false, currency); // 결과도 금액 규칙(1억 이하 등)을 지킨다
		return result;
	}

	/**
	 * BUD-02-01 산식: 기준 금액 x 여행 인원 x 일수 x 횟수 (null이면 안 곱함). 인원 변경 때 다시 계산(TRP-03-01)에도 쓴다.
	 * 금액 계산 설명 예: "30,000원 × 4명 × 3일 = 360,000원"
	 */
	static RuleResult computeRule(BigDecimal baseAmount, String currency, Integer people, Integer days, Integer times) {
		BigDecimal total = baseAmount;
		StringBuilder note = new StringBuilder(formatMoney(baseAmount, currency));
		if (people != null) {
			total = total.multiply(BigDecimal.valueOf(people));
			note.append(" × ").append(people).append("명");
		}
		if (days != null) {
			total = total.multiply(BigDecimal.valueOf(days));
			note.append(" × ").append(days).append("일");
		}
		if (times != null) {
			total = total.multiply(BigDecimal.valueOf(times));
			note.append(" × ").append(times).append("회");
		}
		note.append(" = ").append(formatMoney(total, currency));

		// 정한 내용(11/26): 기준값은 인원이 바뀌면 다시 계산할 수 있게 값을 정리한 형태로 저장
		String basis = "{\"baseAmount\":%s,\"currency\":\"%s\",\"people\":%s,\"days\":%s,\"times\":%s}".formatted(
				baseAmount.stripTrailingZeros().toPlainString(), currency, people, days, times);
		return new RuleResult(total, note.toString(), basis);
	}

	// 화면 shared/utils/money.ts formatMoney와 같은 모양: 30,000원 / ¥30,000 / $12.50 / €12.50
	static String formatMoney(BigDecimal amount, String currency) {
		int digits = BudgetSummaryService.currencyDigits(currency);
		DecimalFormat format = new DecimalFormat(digits == 0 ? "#,##0" : "#,##0." + "0".repeat(digits));
		String number = format.format(BudgetSummaryService.round(amount, currency));
		return switch (currency) {
			case KRW -> number + "원";
			case "JPY" -> "¥" + number;
			case "USD" -> "$" + number;
			case "EUR" -> "€" + number;
			default -> number + " " + currency;
		};
	}

	/**
	 * BUD-01-04 경비 항목 수정. 입력 규칙은 추가(BUD-01-02)와 같고, 개수 제한은 보지 않는다.
	 * 공통 경비는 수정 창에서도 [인원/일수로 계산](BUD-02-01)을 쓸 수 있다(12/03 결정, 11/26 "추가 창에서만"을 바꿈).
	 * 그러면 금액은 서버가 같은 산식으로 다시 계산하고 금액 입력 방식은 예산 기준이 된다. 경로에서 온 교통비(ROUTE_FARE)는 막는다.
	 * 동시 수정은 나중에 저장한 값으로 덮어쓴다(COL-06-02).
	 * 저장 후 다른 참여자 화면 반영은 B의 SyncService (COL-06-01)
	 */
	@Transactional
	public BudgetItemResponse updateBudgetItem(Long tripId, Long itemId, BudgetItemRequest req) {
		Long memberId = accountStatusChecker.requireLoginMemberId();
		BudgetItem item = findEditableItem(tripId, itemId, memberId);
		// 구분(공통·개인)은 수정으로 바꿀 수 없음
		if (req.scope() != item.getScope() || req.category() == null) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
		boolean common = item.getScope() == Scope.COMMON;
		// 예산 기준 계산은 공통 경비만, 교통비 항목(경로에서 온 금액)은 안 됨 (12/03)
		if (req.budgetRule() != null && item.getAmountSource() == BudgetItem.AmountSource.ROUTE_FARE) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}

		String name = checkName(req.name());
		String memo = checkMemo(common, req.memo());
		checkCalcType(common, req.calcType());
		String currency = checkCurrency(req.currency(), tripId);
		RuleResult rule = req.budgetRule() == null ? null
				: applyBudgetRule(req, common, currency, tripInfo(tripId).peopleCount()); // 개인 경비면 여기서 거절
		BigDecimal amount = rule != null ? rule.total() : checkAmount(req.amount(), req.priceUnknown(), currency);

		item.update(req.category(), name, common ? req.calcType() : null, amount, currency, memo);
		if (rule != null) {
			item.applyBudgetRule(rule.total(), rule.calcNote(), rule.estimateBasis());
		}
		publishChange(tripId, itemId, memberId);
		return BudgetItemResponse.from(item);
	}

	// ===== BUD-02-02 교통비 반영 받기: C의 FareService가 서버 안에서 부른다 (화면 주소 없음) =====
	// 반영은 C의 교통비 반영 미리보기(RTE-03-02)에서만. 같은 일차·구간인지와 연결 기록(FARE_EXPENSE_LINK)은 C가 저장한다.
	// 규칙은 경비 추가·수정과 같다: 권한(소유자·편집), 공통 경비 200개(만들 때만), 원화 기준 1억, 통화, 실시간 반영.

	/**
	 * BUD-02-02 교통비로 공통 경비 항목을 만든다. 분류 교통(TRANSPORT), 금액 입력 방식 교통비(ROUTE_FARE).
	 * 금액 계산 설명(CALC_NOTE)에 출처·조회 시각·요금 기준을 읽는 문장으로 남긴다(BUD-02-03 펼친 칸에 그대로 보임).
	 * 돌려주는 값: 만든 경비 항목 ID (C가 FARE_EXPENSE_LINK에 저장)
	 */
	@Transactional
	public Long createRouteFareItem(RouteFareItemRequest req) {
		if (req == null || req.tripId() == null || req.memberId() == null || req.calcType() == null) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
		Long tripId = req.tripId();
		tripAccessChecker.requireEditor(tripId, req.memberId(), ErrorCode.BUDGET_COMMON_EDIT_FORBIDDEN);
		String name = checkName(req.name());
		String currency = checkCurrency(req.currency(), tripId);
		BigDecimal amount = checkAmount(req.amount(), false, currency); // 미확인(금액 없음)은 반영하지 않음
		checkLimit(tripId, req.memberId(), Scope.COMMON);

		BudgetItem item = BudgetItem.create(tripId, Scope.COMMON, BudgetItem.Category.TRANSPORT, name, req.calcType(),
				amount, currency, BudgetItem.AmountSource.ROUTE_FARE, null, req.memberId());
		item.recordBasis(routeFareNote(req.source(), req.fetchedAt(), req.fareBasis()), null);
		BudgetItem saved = budgetItemRepository.save(item);
		publishChange(tripId, saved.getItemId(), req.memberId());
		return saved.getItemId();
	}

	/**
	 * BUD-02-02 같은 일차·구간 교통비를 다시 반영: 새 항목 없이 금액만 바꾼다("이미 반영된 교통비가 있어요. 새 금액으로 바꿀까요?" 뒤).
	 * 금액 계산 설명도 새 출처·조회 시각·요금 기준으로 다시 쓴다(12/02 결정). 이름·계산 방식·통화·메모는 그대로.
	 * 교통비 항목(ROUTE_FARE)이 아니면 INVALID_INPUT, 그사이 지워졌으면 "이미 삭제된 경비예요."
	 * 권한은 경비 수정과 같다(소유자·편집 참여자, 저장 직전에 다시 확인).
	 */
	@Transactional
	public void changeRouteFareAmount(Long tripId, Long itemId, Long memberId, BigDecimal amount,
			RouteSegment.Source source, LocalDateTime fetchedAt, RouteSegment.FareBasis fareBasis) {
		BudgetItem item = findEditableItem(tripId, itemId, memberId);
		if (item.getAmountSource() != BudgetItem.AmountSource.ROUTE_FARE) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
		BigDecimal checked = checkAmount(amount, false, item.getCurrency().trim());
		item.changeRouteFareAmount(checked, routeFareNote(source, fetchedAt, fareBasis));
		publishChange(tripId, itemId, memberId);
	}

	/**
	 * BUD-02-03 교통비 항목의 금액 계산 설명. 예: "출처: 카카오맵 · 10.28 기준 · 성인 1인 교통카드 기준"
	 * 출처 이름은 C 화면(경로 정보 출처)과 같다. 조회 시각은 기록 시각 규칙대로 날짜만(올해면 "10.28", 아니면 "2025.10.28").
	 * 정한 내용(12/02): 통행료 요금 기준 글자는 정의서에 없어 "차량 1대 기준"으로 둔다.
	 */
	static String routeFareNote(RouteSegment.Source source, LocalDateTime fetchedAt, RouteSegment.FareBasis basis) {
		StringBuilder note = new StringBuilder("출처: ").append(source == null ? "확인 안 됨" : switch (source) {
			case KAKAO -> "카카오맵";
			case KAKAO_MOBILITY -> "카카오모빌리티";
			case GOOGLE -> "Google";
		});
		if (fetchedAt != null) {
			String pattern = fetchedAt.getYear() == LocalDateTime.now().getYear() ? "MM.dd" : "yyyy.MM.dd";
			note.append(" · ").append(fetchedAt.format(DateTimeFormatter.ofPattern(pattern))).append(" 기준");
		}
		if (basis != null) {
			note.append(" · ").append(basis == RouteSegment.FareBasis.PER_PERSON ? "성인 1인 교통카드 기준" : "차량 1대 기준");
		}
		return note.toString();
	}

	/**
	 * BUD-01-04 경비 항목 삭제. 교통비로 반영된 항목이면 구간 연결 기록(FARE_EXPENSE_LINK)도
	 * DB의 ON DELETE CASCADE로 함께 삭제된다(RTE-03-02).
	 * 삭제 후 다른 참여자 화면 반영은 B의 SyncService (COL-06-01, 지운 항목 ID를 보냄)
	 */
	@Transactional
	public void deleteBudgetItem(Long tripId, Long itemId) {
		Long memberId = accountStatusChecker.requireLoginMemberId();
		budgetItemRepository.delete(findEditableItem(tripId, itemId, memberId));
		publishChange(tripId, itemId, memberId);
	}

	/**
	 * BUD-02-03 펼친 칸에서 메모 작성·수정·삭제 (공통 경비만, 비우면 삭제).
	 * 규칙은 BUD-01-02 메모와 같다: 0~200자, 앞뒤 공백 제거, 제어문자 불가. 동시 수정은 나중 값으로 덮어씀.
	 * 정한 내용(11/26): 권한 없음은 BUD-01-04 문구 "이 경비를 고칠 권한이 없어요."를 같이 쓴다.
	 * 저장 후 다른 참여자 화면 반영은 B의 SyncService (COL-06-01, 메모도 경비 항목 변경으로 보냄)
	 */
	@Transactional
	public BudgetItemResponse updateBudgetMemo(Long tripId, Long itemId, String memo) {
		Long memberId = accountStatusChecker.requireLoginMemberId();
		BudgetItem item = findEditableItem(tripId, itemId, memberId);
		if (item.getScope() != Scope.COMMON) {
			throw new BusinessException(ErrorCode.INVALID_INPUT); // 개인 경비 항목에는 메모 아이콘 없음
		}
		item.updateMemo(checkMemo(true, memo));
		publishChange(tripId, itemId, memberId);
		return BudgetItemResponse.from(item);
	}

	/**
	 * COL-04-01 나가기·COL-04-02 내보내기·ACC-06-03 탈퇴: 그 여행의 그 회원 개인 경비를 모두 지운다(공통 경비는 그대로).
	 * 다시 참여해도 복구하지 않는다(A-U03). 탈퇴는 탈퇴 순간이 아니라 2주 뒤 회원 행을 지우기 전에 부른다(ACC-06-03).
	 * (개인 경비는 만든 사람이 꼭 있어야 해서(CK_BUDGET_ITEM_01) 회원 행보다 먼저 지워야 한다)
	 * 권한 검사 없음: A의 나가기·내보내기·탈퇴 처리 안에서(같은 트랜잭션) 부른다.
	 * 지운 항목이 있으면 그 여행 경비 화면에 변경을 알린다(커밋된 뒤에만 보냄).
	 * 돌려주는 값: 지운 개인 경비 수
	 */
	@Transactional
	public int deletePersonalItems(Long tripId, Long memberId) {
		List<BudgetItem> items = budgetItemRepository.findByTripIdAndScopeAndCreatedBy(tripId, Scope.PERSONAL, memberId);
		if (items.isEmpty()) {
			return 0;
		}
		budgetItemRepository.deleteAll(items);
		syncService.publishTripChange(tripId, ChangeType.BUDGET_ITEM,
				items.stream().map(BudgetItem::getItemId).toList(), memberId);
		return items.size();
	}

	// ===== TRP-03-01 여행 인원 변경: B의 TripService가 부른다 =====
	// 1) 1인당(PER_PERSON) 항목: AMOUNT에 1인 금액만 저장하고 총액(1인 금액 x 여행 인원)은 볼 때마다 B의 여행 인원으로 계산한다.
	//    그래서 저장된 금액은 바꾸지 않는다(1억 규칙은 입력한 1인 금액 기준이라 인원 변경으로 어기지 않음).
	// 2) 예산 기준 계산(BUD-02-01)에서 [여행 인원 곱하기]를 고른 공통 경비: 저장된 기준값(ESTIMATE_BASIS)으로
	//    새 인원 기준 총액·금액 계산 설명(CALC_NOTE)을 다시 만든다(일수·횟수는 그대로, 12/04 팀 결정).
	//    새 총액이 원화 기준 1억을 넘으면 그 항목만 옛 금액 그대로 두고, 인원 저장은 막지 않는다.
	// 그 밖의 '전체 금액' 항목과 개인 경비는 바꾸지 않는다(TRP-03-01).
	// 안내 개수 n(12/04 B 요청)은 "내 1인 몫(공통 경비 합계 / 여행 인원)이 바뀌는 항목"이다:
	// 공통·전체 금액·금액 있음인 항목 중, 위 2)로 새 인원에 맞춰 다시 계산되는 항목(1인 몫이 그대로)은 뺀다.
	// 1인당 항목은 1인 몫이 그대로라 세지 않는다. 손으로 고친 인원 곱하기 항목·1억을 넘어 옛 금액을 두는 항목은 1인 몫이 바뀌어 센다.

	/** 새 인원으로 다시 계산할 인원 곱하기 항목과 그 결과 */
	record RuleRecalc(BudgetItem item, RuleResult result) {
	}

	/**
	 * 인원 변경 영향.
	 * - perPersonItems·ruleRecalcs: 저장 뒤 다른 참여자에게 알릴 항목(1인당 항목 + 다시 계산할 1억 이하 인원 곱하기 항목)
	 * - shareChangedItems: 안내 개수 n. 내 1인 몫이 바뀌는 공통·전체 금액 항목(다시 계산되는 인원 곱하기 항목 제외)
	 */
	record PeopleChange(List<BudgetItem> perPersonItems, List<RuleRecalc> ruleRecalcs, List<BudgetItem> shareChangedItems) {
	}

	/**
	 * TRP-03-01 인원 변경 안내의 n (화면 주소용, 저장 전에 새 인원으로 미리 셈).
	 * n = 내 1인 몫이 바뀌는 항목 수(countPeopleChangeItems 참고).
	 * 권한: 로그인한 이 여행의 참여자, 휴지통 여행은 막음. 새 인원은 1~20(TRP-03-01), 아니면 INVALID_INPUT.
	 */
	@Transactional(readOnly = true)
	public PeopleChangeCountResponse getPeopleChangeCount(Long tripId, Integer peopleCount) {
		Long memberId = accountStatusChecker.requireLoginMemberId();
		tripAccessChecker.requireParticipant(tripId, memberId);
		return new PeopleChangeCountResponse(countPeopleChangeItems(tripId, peopleCount));
	}

	/**
	 * TRP-03-01 B가 서버 안에서 바로 부르는 개수 (권한 검사 없음, B가 검사한 뒤 부른다).
	 * n = 공통 경비 중 계산 방식이 전체 금액(TOTAL)이고 금액이 있는 항목.
	 * 단 새 인원으로 다시 계산되는 '여행 인원 곱하기' 항목은 뺀다(총액이 인원과 함께 바뀌어 1인 몫이 그대로).
	 * 1인당(PER_PERSON) 항목·가격 확인 전 항목·개인 경비는 세지 않는다.
	 */
	@Transactional(readOnly = true)
	public long countPeopleChangeItems(Long tripId, Integer peopleCount) {
		return planPeopleChange(tripId, checkPeopleCount(peopleCount)).shareChangedItems().size();
	}

	/**
	 * TRP-03-01·BUD-03 여행 인원이 바뀐 뒤 B가 부른다 (B가 인원을 저장한 같은 트랜잭션 안에서, 새 인원을 넘김).
	 * 인원 곱하기 항목은 새 총액·금액 계산 설명·기준값을 다시 저장하고(1억 넘는 항목은 그대로),
	 * 바뀐 항목(1인당 항목 포함)의 ID로 경비 변경을 알려 다른 참여자의 경비 탭이 다시 불러오게 한다(COL-06-01, 전송은 커밋 뒤).
	 * 돌려주는 값: 금액이 새 인원 기준으로 바뀐 항목 수
	 */
	@Transactional
	public int onPeopleCountChanged(Long tripId, Integer peopleCount, Long memberId) {
		PeopleChange change = planPeopleChange(tripId, checkPeopleCount(peopleCount));
		for (RuleRecalc r : change.ruleRecalcs()) {
			r.item().applyBudgetRule(r.result().total(), r.result().calcNote(), r.result().estimateBasis());
		}
		List<Long> ids = Stream.concat(change.perPersonItems().stream(),
				change.ruleRecalcs().stream().map(RuleRecalc::item))
				.map(BudgetItem::getItemId)
				.sorted()
				.toList();
		if (!ids.isEmpty()) {
			syncService.publishTripChange(tripId, ChangeType.BUDGET_ITEM, ids, memberId);
		}
		return ids.size();
	}

	// TRP-03-01 여행 인원 정수 1~20
	private static int checkPeopleCount(Integer peopleCount) {
		if (peopleCount == null || peopleCount < 1 || peopleCount > 20) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
		return peopleCount;
	}

	private PeopleChange planPeopleChange(Long tripId, int peopleCount) {
		List<BudgetItem> perPerson = new ArrayList<>();
		List<RuleRecalc> recalcs = new ArrayList<>();
		List<BudgetItem> shareChanged = new ArrayList<>();
		Map<String, BigDecimal> rates = null;
		for (BudgetItem item : budgetItemRepository.findByTripIdOrderByItemIdAsc(tripId)) {
			if (item.getScope() != Scope.COMMON) continue;
			if (item.getCalcType() == BudgetItem.CalcType.PER_PERSON) {
				perPerson.add(item);
				continue;
			}
			if (item.getCalcType() != BudgetItem.CalcType.TOTAL || item.getAmount() == null) continue;
			RuleResult result = recalcPeopleRule(item, peopleCount);
			if (result != null) {
				if (rates == null) rates = todayKrwPerOne();
				if (!exceedsMax(result.total(), item.getCurrency().trim(), rates)) {
					recalcs.add(new RuleRecalc(item, result)); // 다시 계산: 1인 몫 그대로라 안 셈
					continue;
				}
				// 1억 초과: 옛 금액 그대로 → 1인 몫이 바뀜
			}
			shareChanged.add(item);
		}
		return new PeopleChange(perPerson, recalcs, shareChanged);
	}

	/**
	 * 인원 곱하기 항목이면 새 인원으로 다시 계산한 결과, 아니면 null.
	 * 대상: 공통·전체 금액·예산 기준(BUDGET_RULE)이고 기준값에 인원이 있는 항목.
	 * 예산 기준으로 넣은 뒤 금액·통화를 손으로 고친 항목(저장된 금액이 기준값 계산과 다름)은 사람이 정한 값이라 건드리지 않는다.
	 */
	static RuleResult recalcPeopleRule(BudgetItem item, int peopleCount) {
		if (item.getCalcType() != BudgetItem.CalcType.TOTAL
				|| item.getAmountSource() != BudgetItem.AmountSource.BUDGET_RULE || item.getAmount() == null) {
			return null;
		}
		RuleBasis basis = RuleBasis.parse(item.getEstimateBasis());
		String currency = item.getCurrency().trim();
		if (basis == null || basis.people() == null || !currency.equals(basis.currency())) {
			return null;
		}
		RuleResult before = computeRule(basis.baseAmount(), currency, basis.people(), basis.days(), basis.times());
		if (before.total().compareTo(item.getAmount()) != 0) {
			return null; // 손으로 고친 금액
		}
		return computeRule(basis.baseAmount(), currency, peopleCount, basis.days(), basis.times());
	}

	// 원화 기준 1억 초과인지 (환율이 없는 통화는 원화로 바꿀 수 없어 검사하지 않음, checkAmount와 같음)
	private static boolean exceedsMax(BigDecimal amount, String currency, Map<String, BigDecimal> krwPerOne) {
		BigDecimal perOne = KRW.equals(currency) ? BigDecimal.ONE : krwPerOne.get(currency);
		return perOne != null && amount.multiply(perOne).compareTo(MAX_AMOUNT_KRW) > 0;
	}

	/** BUD-02-01 저장된 기준값(ESTIMATE_BASIS). 형식은 applyBudgetRule이 쓰는 {"baseAmount":..,"currency":"..","people":..,"days":..,"times":..} */
	record RuleBasis(BigDecimal baseAmount, String currency, Integer people, Integer days, Integer times) {
		private static final Pattern FIELD =
				Pattern.compile("\"(\\w+)\"\\s*:\\s*(\"([^\"]*)\"|[^,}\\s]+)");

		static RuleBasis parse(String json) {
			if (json == null || json.isBlank()) return null;
			Map<String, String> values = new HashMap<>();
			Matcher m = FIELD.matcher(json);
			while (m.find()) {
				values.put(m.group(1), m.group(3) != null ? m.group(3) : m.group(2));
			}
			try {
				String base = values.get("baseAmount");
				if (base == null || "null".equals(base)) return null;
				return new RuleBasis(new BigDecimal(base), values.get("currency"),
						intOrNull(values.get("people")), intOrNull(values.get("days")), intOrNull(values.get("times")));
			} catch (NumberFormatException e) {
				return null; // 기준값이 깨졌으면 다시 계산하지 않음 (금액은 그대로)
			}
		}

		private static Integer intOrNull(String v) {
			return v == null || "null".equals(v) ? null : Integer.valueOf(v);
		}
	}

	// COL-06-01 경비 항목이 바뀌었다고 같은 여행에 들어와 있는 다른 참여자 화면에 알린다.
	// 값은 보내지 않고 화면이 다시 조회한다. 실제 전송은 SyncService가 커밋 뒤에 한다(실패한 저장은 안 보냄).
	private void publishChange(Long tripId, Long itemId, Long memberId) {
		syncService.publishTripChange(tripId, ChangeType.BUDGET_ITEM, List.of(itemId), memberId);
	}

	// BUD-01-04 고칠 수 있는 항목 찾기 (저장 직전에 역할을 다시 확인, ACC-07)
	// 1) 로그인 2) 이 여행의 소유자·편집 참여자(조회 참여자·휴지통 여행 막음) 3) 없거나 다른 여행의 항목이면 "이미 삭제된 경비예요."
	// 4) 개인 경비는 주인 본인만 — 소유자도 남의 개인 경비는 불가, "이 경비를 고칠 권한이 없어요."
	//    (정한 내용 11/26: requireSelf 대신 직접 비교해서 BUD-01-04 문구를 그대로 씀)
	private BudgetItem findEditableItem(Long tripId, Long itemId, Long memberId) {
		tripAccessChecker.requireEditor(tripId, memberId, ErrorCode.BUDGET_EDIT_FORBIDDEN);
		BudgetItem item = budgetItemRepository.findById(itemId)
				.filter(found -> found.getTripId().equals(tripId))
				.orElseThrow(() -> new BusinessException(ErrorCode.BUDGET_ITEM_NOT_FOUND));
		if (item.getScope() == Scope.PERSONAL && !memberId.equals(item.getCreatedBy())) {
			throw new BusinessException(ErrorCode.BUDGET_EDIT_FORBIDDEN);
		}
		return item;
	}

	// 항목명: 필수, 앞뒤 공백 제거 후 1~50자(코드 포인트, 화면 countChars와 같음), 제어문자 불가
	private String checkName(String raw) {
		if (raw == null || raw.isBlank()) {
			throw new BusinessException(ErrorCode.BUDGET_NAME_REQUIRED);
		}
		String name = raw.strip();
		if (hasControlChars(name) || countChars(name) > NAME_MAX) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
		return name;
	}

	// 메모: 공통 경비만 0~200자, 제어문자 불가. 개인 경비에 메모가 오면 거절(화면을 거치지 않은 요청)
	private String checkMemo(boolean common, String raw) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		if (!common) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
		String memo = raw.strip();
		if (hasControlChars(memo) || countChars(memo) > MEMO_MAX) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
		return memo;
	}

	// 계산 방식: 공통이면 꼭 채움, 개인이면 비움 (CK_BUDGET_ITEM_02)
	private void checkCalcType(boolean common, BudgetItem.CalcType calcType) {
		if (common != (calcType != null)) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
	}

	/**
	 * 통화: 원화, 오늘 환율이 있는 통화(환율 API가 지원하는 통화), 또는 이 여행 도시 통화(12/02 결정).
	 * 여행 도시 통화에 환율이 없으면(예: VND) 저장은 되고, 원화 합계에서 "환율 없음"으로 빠진다(BUD-03-04).
	 */
	private String checkCurrency(String raw, Long tripId) {
		if (raw == null || !raw.matches("[A-Z]{3}")) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
		if (KRW.equals(raw) || todayKrwPerOne().containsKey(raw)) {
			return raw;
		}
		if (raw.equals(CountryCurrency.of(tripInfo(tripId).countryCode()))) {
			return raw;
		}
		throw new BusinessException(ErrorCode.INVALID_INPUT);
	}

	// 금액: 입력하거나 '가격 확인 전'(둘 중 하나만), 0 이상, 통화 표준 자릿수까지, 원화 기준 1억 이하
	//   (환율이 없는 여행 도시 통화는 원화로 바꿀 수 없어 1억 검사만 건너뛴다)
	private BigDecimal checkAmount(BigDecimal amount, boolean priceUnknown, String currency) {
		if (priceUnknown) {
			if (amount != null) {
				throw new BusinessException(ErrorCode.INVALID_INPUT); // 금액과 '가격 확인 전'을 함께 보냄
			}
			return null; // 0원으로 저장하지 않음
		}
		if (amount == null) {
			throw new BusinessException(ErrorCode.BUDGET_AMOUNT_REQUIRED);
		}
		if (amount.signum() < 0) {
			throw new BusinessException(ErrorCode.BUDGET_AMOUNT_NEGATIVE);
		}
		if (Math.max(0, amount.stripTrailingZeros().scale()) > BudgetSummaryService.currencyDigits(currency)) {
			throw new BusinessException(ErrorCode.INVALID_INPUT);
		}
		BigDecimal perOne = KRW.equals(currency) ? BigDecimal.ONE : todayKrwPerOne().get(currency);
		if (perOne != null && amount.multiply(perOne).compareTo(MAX_AMOUNT_KRW) > 0) {
			throw new BusinessException(ErrorCode.BUDGET_AMOUNT_TOO_LARGE); // "경비는 원화 기준 1억 원까지 입력할 수 있어요." (12/04)
		}
		return amount;
	}

	// 개수: 공통 경비 여행당 200개, 개인 경비 회원마다 200개
	private void checkLimit(Long tripId, Long memberId, Scope scope) {
		if (scope == Scope.COMMON) {
			if (budgetItemRepository.countByTripIdAndScope(tripId, Scope.COMMON) >= ITEM_LIMIT) {
				throw new BusinessException(ErrorCode.BUDGET_COMMON_LIMIT);
			}
		} else if (budgetItemRepository.countByTripIdAndScopeAndCreatedBy(tripId, Scope.PERSONAL, memberId) >= ITEM_LIMIT) {
			throw new BusinessException(ErrorCode.BUDGET_PERSONAL_LIMIT);
		}
	}

	// BUD-04-01 오늘 환율(표)의 1단위당 원화
	private Map<String, BigDecimal> todayKrwPerOne() {
		return exchangeRateService.getTodayRates().stream()
				.collect(Collectors.toMap(ExchangeRateResponse::currency, ExchangeRateResponse::ratePerOne, (a, b) -> a));
	}

	// 글자 수는 코드 포인트(이모지 1자) — 화면 shared/utils/validation.ts countChars와 같음
	static int countChars(String value) {
		return value.codePointCount(0, value.length());
	}

	// 줄바꿈·탭 같은 제어문자 — 화면 validation.ts \p{Cc}와 같음
	static boolean hasControlChars(String value) {
		return value.codePoints().anyMatch(Character::isISOControl);
	}

}
