package com.planmate.common.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/*
 * 에러 코드·안내 문구 목록.
 * 각 파트는 기능정의서 '예외·오류 안내 문구'를 그대로 자기 구역에 추가한다. 공통 파일이라 팀에 공유 후 수정.
 * 응답의 code에는 enum 이름(name())을 쓴다.
 */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    // ===== 공통 =====
    INVALID_INPUT(HttpStatus.BAD_REQUEST, "입력값을 확인해 주세요."),
    API_NOT_FOUND(HttpStatus.NOT_FOUND, "요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요."),
    DUPLICATE_REQUEST(HttpStatus.CONFLICT, "이미 처리된 요청이에요."),
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요."),
    // SCH·RTE·SUP·TRP 여러 기능의 '권한 없음' 공통 문구 (조회 참여자가 편집하려 할 때)
    EDIT_PERMISSION_DENIED(HttpStatus.FORBIDDEN, "편집 권한이 없어요."),
    // CSRF 토큰이 없거나 맞지 않음 (사용자 확정 11/26)
    CSRF_TOKEN_INVALID(HttpStatus.FORBIDDEN, "요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요."),
    // 사진 올리기 (common/file, 12/04 팀 결정: jpg·png·webp, 1장 5MB. 게시글 사진·프로필 사진 공통)
    IMAGE_INVALID_TYPE(HttpStatus.BAD_REQUEST, "jpg·png·webp 사진만 올릴 수 있어요."),
    IMAGE_TOO_LARGE(HttpStatus.BAD_REQUEST, "사진은 5MB까지 올릴 수 있어요."),

    // ===== 공통 접근 제어 (ACC-07) — 판정은 common/security 체커 =====
    // ACC-07-01 로그인·계정 상태
    LOGIN_REQUIRED(HttpStatus.UNAUTHORIZED, "로그인이 필요해요."),
    COMMUNITY_RESTRICTED(HttpStatus.FORBIDDEN, "이용 제한 중에는 커뮤니티 활동을 할 수 없어요."),
    ACCOUNT_UNAVAILABLE(HttpStatus.FORBIDDEN, "이용할 수 없는 계정이에요."),
    // ACC-07-02 여행·개인 자료 접근
    RESOURCE_NOT_ACCESSIBLE(HttpStatus.NOT_FOUND, "이미 삭제되었거나 볼 수 없는 내용이에요."),
    // 화면을 연 채 역할이 바뀐 경우(B 실시간 전파용)
    EDIT_PERMISSION_CHANGED(HttpStatus.FORBIDDEN, "편집 권한이 변경됐어요. 최신 상태를 확인해 주세요."),
    // ACC-07-03 관리자 검사
    ADMIN_ONLY(HttpStatus.FORBIDDEN, "관리자만 사용할 수 있어요."),
    ADMIN_REAUTH_REQUIRED(HttpStatus.FORBIDDEN, "보안을 위해 본인 확인을 다시 진행해 주세요."),

    // ===== A 파트 (auth·member·participant·notification·admin) =====
    // ACC-01-02·ACC-04-02 인증번호 발송
    VERIFICATION_SEND_FAILED(HttpStatus.BAD_GATEWAY, "인증번호를 보내지 못했어요. 다시 시도해 주세요."),
    VERIFICATION_REQUEST_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 요청해 주세요."),
    // ACC-01-03·ACC-04-02 인증번호 확인
    VERIFICATION_CODE_MISMATCH(HttpStatus.BAD_REQUEST, "인증번호가 일치하지 않아요."),
    VERIFICATION_EXPIRED(HttpStatus.BAD_REQUEST, "인증 시간이 지났어요. 번호를 다시 받아 주세요."),
    VERIFICATION_ATTEMPTS_EXCEEDED(HttpStatus.BAD_REQUEST, "입력 횟수를 초과했어요. 인증번호를 다시 받아 주세요."),
    // ACC-01-04 이메일 가입 완료 (이메일 소유 확인 뒤에만 안내)
    EMAIL_ALREADY_REGISTERED(HttpStatus.CONFLICT, "이미 이메일로 가입한 계정이에요. 로그인하거나 비밀번호를 재설정해 주세요."),
    // ACC-02-01 이메일 로그인 (잘못된 이메일·비밀번호는 같은 오류, 제한 시각은 화면에 안 보여 Retry-After 없음)
    LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호를 확인해 주세요."),
    LOGIN_ATTEMPTS_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "로그인 시도가 많아요. 잠시 후 다시 시도해 주세요."),
    // ACC-03-01 소셜 로그인 (제공자마다 따로. 키가 없는 제공자도 이 문구). 취소 문구는 화면이 처리
    KAKAO_LOGIN_FAILED(HttpStatus.BAD_REQUEST, "카카오 로그인에 실패했어요. 다시 시도해 주세요."),
    NAVER_LOGIN_FAILED(HttpStatus.BAD_REQUEST, "네이버 로그인에 실패했어요. 다시 시도해 주세요."),
    GOOGLE_LOGIN_FAILED(HttpStatus.BAD_REQUEST, "구글 로그인에 실패했어요. 다시 시도해 주세요."),
    // ACC-03-02 소셜 최초 가입 (가입 대기 정보가 없거나 10분이 지남)
    SOCIAL_SIGNUP_EXPIRED(HttpStatus.BAD_REQUEST, "가입 확인 시간이 지났어요. 로그인을 다시 진행해 주세요."),
    // ACC-04-01 비밀번호 변경 (소셜 회원도 같은 문구, 사용자 확정)
    CURRENT_PASSWORD_MISMATCH(HttpStatus.BAD_REQUEST, "현재 비밀번호가 일치하지 않아요."),
    // ACC-04-01·03 현재 비밀번호와 같은 값 금지 (A-P09)
    PASSWORD_SAME_AS_CURRENT(HttpStatus.BAD_REQUEST, "현재 비밀번호와 다른 비밀번호를 입력해 주세요."),
    // ACC-04-02 재설정 메일 설정 없음 (누구에게나 같은 응답). 요청 제한은 VERIFICATION_REQUEST_LIMITED를 같이 쓴다
    RESET_MAIL_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "현재 인증 메일을 보내기 어려워요. 잠시 후 다시 시도해 주세요."),
    // ACC-04-03 재설정 인증 확인·새 비밀번호 저장
    RESET_CODE_MISMATCH(HttpStatus.BAD_REQUEST, "인증번호를 확인해 주세요."),
    RESET_EXPIRED(HttpStatus.BAD_REQUEST, "인증 시간이 지났어요. 처음부터 다시 진행해 주세요."),
    // 확인값은 맞는데 그 이메일의 활성 이메일 회원이 없음 (그사이 탈퇴 등)
    PASSWORD_CHANGE_FAILED(HttpStatus.CONFLICT, "비밀번호를 변경하지 못했어요. 다시 시도해 주세요."),
    // ACC-05-02 집 주소 (가입 ACC-01-04·ACC-03-02도 같이 씀)
    HOME_ADDRESS_NOT_LOCATED(HttpStatus.BAD_REQUEST, "주소의 위치를 찾지 못했어요. 다시 입력해 주세요."),
    // 위치 확인 호출 실패·키 없음·한도 초과. 가입 화면은 5xx로 받아 "가입을 완료하지 못했어요. 다시 시도해 주세요."를 보여 줌
    HOME_ADDRESS_SAVE_FAILED(HttpStatus.BAD_GATEWAY, "저장하지 못했어요. 다시 시도해 주세요."),
    // COL-01-01 초대 링크 발급·다시 보여 주기 (암호화 키 없음·암호문 풀기 실패 포함)
    INVITE_OWNER_ONLY(HttpStatus.FORBIDDEN, "소유자만 초대할 수 있어요."),
    INVITE_CREATE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "초대 링크를 만들지 못했어요."),
    // COL-01-02 초대 링크 폐기 (이미 폐기·만료·다른 링크면 ALREADY_REVOKED)
    INVITE_REVOKE_OWNER_ONLY(HttpStatus.FORBIDDEN, "소유자만 링크를 폐기할 수 있어요."),
    INVITE_ALREADY_REVOKED(HttpStatus.CONFLICT, "이미 만료되었거나 폐기된 링크예요."),
    // COL-02-01·02 초대 접속·참여 (없는·만료·폐기된 링크, 휴지통·없는 여행은 모두 같은 문구)
    INVITE_UNAVAILABLE(HttpStatus.NOT_FOUND, "초대 링크가 만료되었거나 사용할 수 없어요. 소유자에게 새 링크를 요청해 주세요."),
    INVITE_TRIP_LIMIT_EXCEEDED(HttpStatus.CONFLICT, "이미 여행이 3개라 참여할 수 없어요. 다른 여행을 나가거나 삭제한 뒤 참여해 주세요."),
    PARTICIPANT_FULL(HttpStatus.CONFLICT, "여행 참여 인원이 가득 찼어요."),
    // COL-03-02 역할 변경 (OWNER로 바꾸기·소유자 자신 바꾸기 / 소유자가 아니거나 대상이 없음·바뀜·탈퇴 처리 중)
    ROLE_OWNER_VIA_TRANSFER(HttpStatus.BAD_REQUEST, "소유권은 이전 메뉴에서 변경해 주세요."),
    PARTICIPANT_STATE_CHANGED(HttpStatus.CONFLICT, "참여자 상태가 바뀌었어요. 목록을 다시 확인해 주세요."),
    // COL-04-01 나가기 (소유자는 나갈 수 없음, COL-04-02 소유자 자신 내보내기도 같은 문구)
    OWNER_CANNOT_LEAVE(HttpStatus.CONFLICT, "소유자는 먼저 소유권을 이전하거나 여행을 삭제해 주세요."),
    // COL-04-02 내보내기
    KICK_OWNER_ONLY(HttpStatus.FORBIDDEN, "소유자만 참여자를 내보낼 수 있어요."),
    PARTICIPANT_ALREADY_LEFT(HttpStatus.CONFLICT, "이미 참여가 종료된 회원이에요."),
    // COL-05-01 소유권 이전 요청 (대상은 지금 편집 참여자, 여행당 대기 1건)
    TRANSFER_EDITOR_ONLY(HttpStatus.BAD_REQUEST, "편집 참여자에게만 소유권을 이전할 수 있어요."),
    TRANSFER_PENDING_EXISTS(HttpStatus.CONFLICT, "진행 중인 이전 요청이 있어요."),
    // COL-05-02 수락 (만료·취소 / 역할·참여가 바뀜)
    TRANSFER_EXPIRED(HttpStatus.CONFLICT, "이전 요청이 만료되었거나 취소됐어요."),
    TRANSFER_ROLE_CHANGED(HttpStatus.CONFLICT, "참여 권한이 바뀌어 이전할 수 없어요."),
    // COL-05-03 취소·거절이 수락·만료와 겹침 (ACC-06-01 [요청 취소]도 같은 문구)
    TRANSFER_ALREADY_RESOLVED(HttpStatus.CONFLICT, "이미 처리된 이전 요청이에요. 최신 상태를 확인해 주세요."),
    // ACC-06-01·03 탈퇴 (소유 여행 미처리 / 보낸 이전 대기 / 같은 회원 탈퇴가 겹침 / 정리 실패로 되돌림)
    WITHDRAWAL_TRIPS_UNRESOLVED(HttpStatus.CONFLICT, "아직 처리하지 않은 소유 여행이 있어요."),
    WITHDRAWAL_TRANSFER_PENDING(HttpStatus.CONFLICT, "소유권 이전이 아직 완료되지 않았어요."),
    WITHDRAWAL_IN_PROGRESS(HttpStatus.CONFLICT, "탈퇴 처리를 진행 중이에요."),
    WITHDRAWAL_INCOMPLETE(HttpStatus.INTERNAL_SERVER_ERROR, "탈퇴 처리가 아직 완료되지 않았어요. 처리를 확인하고 있어요."),
    // ACC-06-04 네이버·구글 회원 탈퇴 제공자 확인 (다른 계정으로 돌아옴 / 탈퇴 대기가 없거나 10분 지남)
    WITHDRAWAL_ACCOUNT_MISMATCH(HttpStatus.FORBIDDEN, "가입할 때 쓴 계정으로 확인해야 탈퇴할 수 있어요."),
    WITHDRAWAL_CONFIRM_EXPIRED(HttpStatus.BAD_REQUEST, "탈퇴 확인 시간이 지났어요. 다시 시도해 주세요."),
    // ADM-01-02 이용 제한 설정 (대상이 관리자 — 자기 자신 포함 / 활성 제한이 이미 있음)
    RESTRICTION_ADMIN_TARGET(HttpStatus.FORBIDDEN, "관리자 계정은 이 화면에서 제한할 수 없어요."),
    RESTRICTION_ALREADY_ACTIVE(HttpStatus.CONFLICT, "이미 이용 제한 중인 회원이에요."),
    // ADM-01-03 이용 제한 해제 (기간이 이미 끝남 / 다른 관리자가 먼저 해제함)
    RESTRICTION_ALREADY_ENDED(HttpStatus.CONFLICT, "이미 종료된 이용 제한이에요."),
    RESTRICTION_ALREADY_PROCESSED(HttpStatus.CONFLICT, "다른 관리자가 먼저 처리했어요. 최신 상태를 확인해 주세요."),
    // ADM-02-03 신고 처리 (이미 처리 완료 — ADM-01-03과 같은 문구 / 대상 내용이 바뀜·없어짐 / 저장 중 예상 못한 실패)
    REPORT_ALREADY_PROCESSED(HttpStatus.CONFLICT, "다른 관리자가 먼저 처리했어요. 최신 상태를 확인해 주세요."),
    REPORT_TARGET_CHANGED(HttpStatus.CONFLICT, "대상 내용이 바뀌었어요. 다시 확인한 뒤 처리해 주세요."),
    REPORT_PROCESS_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "신고 처리를 완료하지 못했어요. 상태를 확인해 주세요."),
    // ADM-02-04 관리자 비공개 해제 (게시물이 지워짐 / 관리자 비공개가 아님)
    UNHIDE_TARGET_GONE(HttpStatus.CONFLICT, "삭제된 콘텐츠는 복구할 수 없어요."),
    UNHIDE_STATE_CHANGED(HttpStatus.CONFLICT, "콘텐츠 상태가 바뀌었어요. 다시 확인해 주세요."),

    // ===== B 파트 (trip·schedule·collab) =====
    // TRP-01-01·03 여행 생성
    TRIP_LIMIT_EXCEEDED(HttpStatus.CONFLICT, "참여 중인 여행을 포함해 여행은 최대 3개까지 가질 수 있어요. 기존 여행을 삭제하거나 나가면 더 만들 수 있어요."),
    TRIP_END_DATE_BEFORE_START(HttpStatus.BAD_REQUEST, "종료일은 시작일과 같거나 이후여야 해요."),
    TRIP_PERIOD_TOO_LONG(HttpStatus.BAD_REQUEST, "여행 기간은 최대 7일까지 만들 수 있어요."),
    TRIP_START_DATE_OUT_OF_RANGE(HttpStatus.BAD_REQUEST, "시작일은 오늘부터 1년 후까지 고를 수 있어요."),
    TRIP_CREATE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "여행을 만들지 못했어요. 잠시 후 다시 시도해 주세요."),
    // TRP-02-02 여행 상세 진입: 휴지통 여행 (참여 중이 아니면 휴지통인지 알려 주지 않고 RESOURCE_NOT_ACCESSIBLE)
    // 소유자는 안내 창 없이 바로 휴지통 화면으로 가서 문구는 화면에 보이지 않는다 (11/30 A와 정함, 기능정의서 다음 버전에 반영)
    TRIP_IN_TRASH(HttpStatus.NOT_FOUND, "휴지통에 있는 여행이에요."),
    TRIP_DELETED_BY_OWNER(HttpStatus.NOT_FOUND, "소유자가 삭제한 여행이에요."),
    // TRP-01-02 도시 검색·선택
    CITY_SEARCH_FAILED(HttpStatus.BAD_GATEWAY, "도시를 검색하지 못했어요. 다시 시도해 주세요."),
    CITY_INFO_FAILED(HttpStatus.BAD_GATEWAY, "도시 정보를 불러오지 못했어요. 다시 시도해 주세요."),
    // TRP-03-03 기간 변경 확정 (일정은 그대로)
    TRIP_PERIOD_CHANGE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "기간을 바꾸지 못했어요. 다시 시도해 주세요."),
    // TRP-05-01 여행 삭제(휴지통 이동)
    TRIP_DELETE_OWNER_ONLY(HttpStatus.FORBIDDEN, "여행 삭제는 소유자만 할 수 있어요."),
    TRIP_DELETE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "삭제하지 못했어요. 다시 시도해 주세요."),
    // TRP-05-03 여행 복원
    TRIP_RESTORE_EXPIRED(HttpStatus.CONFLICT, "보관 기간이 지나 복원할 수 없어요."),
    TRIP_RESTORE_LIMIT_EXCEEDED(HttpStatus.CONFLICT, "참여 중인 여행을 포함해 여행은 최대 3개까지 가질 수 있어요. 다른 여행을 삭제하거나 나간 뒤 복원해 주세요."),
    // PLC-05-01 공동 후보 추가·삭제 (기능정의서 문구 그대로)
    CANDIDATE_DUPLICATE(HttpStatus.CONFLICT, "이미 이 여행 후보에 있는 장소예요."),
    CANDIDATE_LIMIT_EXCEEDED(HttpStatus.CONFLICT, "후보는 최대 100개까지 추가할 수 있어요."),
    CANDIDATE_IN_SCHEDULE(HttpStatus.CONFLICT, "이 장소의 일정이 시간표에 있어서 후보에서 삭제할 수 없어요. 시간표에서 일정을 먼저 삭제해 주세요."),
    // SCH-06-01 일정 저장 (기능정의서 문구 그대로). 한 번에 보낸 변경 중 하나라도 걸리면 전체를 저장하지 않는다
    // - SCHEDULE_INVALID·VISIT_PINNED는 문제 항목을 fieldErrors로 준다(field = "changes[순번]", message = 그 항목의 안내 문구)
    // - SCHEDULE_INVALID 문구의 n은 화면이 fieldErrors 개수로 바꿔 보인다
    SCHEDULE_INVALID(HttpStatus.BAD_REQUEST, "확인이 필요한 일정이 n개 있어요. 아무 변경도 저장되지 않았어요."),
    VISIT_PINNED(HttpStatus.CONFLICT, "다른 참여자가 고정한 일정이 있어 저장하지 못했어요. 표시된 일정을 확인해 주세요."),
    VISIT_ALREADY_DELETED(HttpStatus.CONFLICT, "이미 삭제된 일정이라 저장할 수 없어요."),
    SCHEDULE_EDIT_PERMISSION_CHANGED(HttpStatus.FORBIDDEN, "편집 권한이 바뀌어 저장할 수 없어요."),
    // TRP-05-05 휴지통 비우기·개별 영구 삭제 (일부만 지워졌으면 다시 시도할 때 이어서 삭제)
    TRASH_EMPTY_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "휴지통을 비우지 못했어요. 다시 시도해 주세요."),
    TRIP_PURGE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "삭제하지 못했어요. 다시 시도해 주세요."),

    // ===== C 파트 (place·ai·route) =====
    // PLC-01-01 장소 검색·자동완성 (기능정의서 '예외·오류 안내 문구' 그대로. 결과 없음은 오류가 아니라 빈 목록)
    PLACE_SEARCH_FAILED(HttpStatus.BAD_GATEWAY, "장소를 검색하지 못했어요. 잠시 후 다시 시도해 주세요."),
    PLACE_SEARCH_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "검색 요청이 많아요. 잠시 후 다시 시도해 주세요."),
    PLACE_SEARCH_UNSUPPORTED_CITY(HttpStatus.BAD_REQUEST, "이 도시는 장소 검색을 지원하지 않아요."),
    ROUTE_LINK_FAILED(HttpStatus.BAD_GATEWAY, "지도 서비스를 열지 못했어요. 잠시 후 다시 시도해 주세요."),
    PERSONAL_TRANSFER_SAVE_FAILED(HttpStatus.CONFLICT, "저장하지 못했어요. 다시 시도해 주세요."),
    // AIT-02-01 공동 후보로 일정 짜기: 공동 후보가 하나도 없음 (기능정의서 문구 그대로)
    AI_NO_CANDIDATES(HttpStatus.CONFLICT, "추천할 후보 장소를 먼저 추가해 주세요."),
    // AIT-01-02 추천 데이터 구성 실패: 여행·후보·일정을 읽거나 계산 재료를 만들지 못함 (기능정의서 문구 그대로)
    AI_PREPARE_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "추천 준비 중 문제가 생겼어요. 다시 시도해 주세요."),
    // AIT-07-01 (기능정의서 문구 그대로). AI_REQUEST_TOO_SOON의 n은 화면이 Retry-After(남은 초)로 바꿔 보인다
    AI_REQUEST_TOO_SOON(HttpStatus.TOO_MANY_REQUESTS, "1분에 한 번만 추천받을 수 있어요. n초 뒤에 다시 시도해 주세요."),
    AI_RECOMMEND_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "추천을 만들지 못했어요. 기존 일정은 그대로예요."),
    // AIT-07-01 AI 서비스 응답을 기다리다 시간 초과 / AI 서비스 호출 한도 초과 (기능정의서 문구 그대로)
    // 한도 초과는 1분 간격 안내(AI_REQUEST_TOO_SOON, 429)와 헷갈리지 않게 503
    AI_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "추천이 오래 걸려 중단했어요. 다시 시도해 주세요."),
    AI_RATE_LIMITED(HttpStatus.SERVICE_UNAVAILABLE, "AI 추천 요청이 많아요. 잠시 후 다시 시도해 주세요."),
    // AIT-06-01 추천 적용 (기능정의서 문구 그대로). 적용은 B 일정 저장(SCH-06-01)으로 한다
    AI_PLAN_OUTDATED(HttpStatus.CONFLICT, "추천 이후 일정이 바뀌었어요. 다시 추천받아 주세요."),
    AI_EDIT_PERMISSION_CHANGED(HttpStatus.FORBIDDEN, "편집 권한이 바뀌어 적용할 수 없어요."),
    AI_APPLY_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "추천 일정을 적용하지 못했어요. 기존 일정은 그대로예요."),
    AI_ALREADY_APPLIED(HttpStatus.CONFLICT, "이미 적용한 추천이에요."),
    // AIT-05-01·06-01 검토 필요 추천안은 적용 불가. AI_REQUIRED_MISSING의 n은 화면이 fieldErrors 개수로 바꿔 보인다
    AI_REQUIRED_MISSING(HttpStatus.CONFLICT, "필수 방문 n곳이 빠져 있어 적용할 수 없어요."),
    AI_TRAVEL_UNCONFIRMED(HttpStatus.CONFLICT, "이동시간을 확인하지 못한 구간이 있어 적용할 수 없어요."),
    AI_PIN_CONFLICT(HttpStatus.CONFLICT, "고정 일정과 겹쳐 적용할 수 없어요."),
    // RTE-03-02 교통비 경비 반영 (기능정의서 문구 그대로). 권한 없음은 EDIT_PERMISSION_DENIED("편집 권한이 없어요.")
    FARE_NOTHING_TO_REFLECT(HttpStatus.CONFLICT, "반영할 수 있는 확인된 교통비가 없어요."),
    FARE_REFLECT_FAILED(HttpStatus.INTERNAL_SERVER_ERROR, "경비에 반영하지 못했어요. 다시 시도해 주세요."),

    // ===== D 파트 (community·budget·savedplace·weather·checklist·cs) =====
    // BUD-01-02 경비 항목 추가 (기능정의서 '예외·오류 안내 문구' 그대로)
    BUDGET_NAME_REQUIRED(HttpStatus.BAD_REQUEST, "항목명을 입력해 주세요."),
    BUDGET_AMOUNT_REQUIRED(HttpStatus.BAD_REQUEST, "금액을 입력하거나 '가격 확인 전'을 선택해 주세요."),
    BUDGET_AMOUNT_NEGATIVE(HttpStatus.BAD_REQUEST, "0 이상으로 입력해 주세요."),
    BUDGET_COMMON_LIMIT(HttpStatus.CONFLICT, "공통 경비는 최대 200개까지 추가할 수 있어요."),
    BUDGET_PERSONAL_LIMIT(HttpStatus.CONFLICT, "개인 경비는 최대 200개까지 추가할 수 있어요."),
    BUDGET_COMMON_EDIT_FORBIDDEN(HttpStatus.FORBIDDEN, "공통 경비는 편집 권한이 있어야 추가할 수 있어요."),
    // BUD-01-04 경비 항목 수정·삭제
    BUDGET_ITEM_NOT_FOUND(HttpStatus.NOT_FOUND, "이미 삭제된 경비예요."),
    BUDGET_EDIT_FORBIDDEN(HttpStatus.FORBIDDEN, "이 경비를 고칠 권한이 없어요."),
    // BUD-02-01 예산 기준 계산
    BUDGET_BASE_AMOUNT_REQUIRED(HttpStatus.BAD_REQUEST, "기준 금액을 입력해 주세요."),
    // BUD-01-02 금액 최대 1억(원화 기준) 초과 (정의서에 문구 없음, 12/04 팀 결정)
    BUDGET_AMOUNT_TOO_LARGE(HttpStatus.BAD_REQUEST, "경비는 원화 기준 1억 원까지 입력할 수 있어요."),
    // BUD-04-03 환율 위젯: 그 통화의 저장된 환율이 없음
    EXCHANGE_RATE_NOT_FOUND(HttpStatus.NOT_FOUND, "환율 정보를 불러오지 못했어요."),
    // SUP-01-01 날씨: Open-Meteo 조회 실패 (일정은 그대로 사용)
    WEATHER_LOAD_FAILED(HttpStatus.BAD_GATEWAY, "날씨 정보를 불러오지 못했어요."),
    // PUB-04-01 공개 상세: 비공개·관리자 숨김·원래 여행 휴지통·없는 게시물
    PUBLIC_POST_NOT_VISIBLE(HttpStatus.NOT_FOUND, "볼 수 없는 게시물이에요."),
    // PUB-05-01 좋아요: 이용 제한 회원
    LIKE_RESTRICTED(HttpStatus.FORBIDDEN, "이용 제한 중에는 좋아요를 누를 수 없어요."),
    // PUB-02-02 비공개 전환·PUB-02-05 제목 수정·PUB-05-02 좋아요 취소·PUB-06-01 북마크·PUB-08-04 댓글 삭제·PUB-09-01 신고: 이용 제한 회원
    //   (공통 COMMUNITY_RESTRICTED와 문구가 달라 따로 둠)
    COMMUNITY_FEATURE_RESTRICTED(HttpStatus.FORBIDDEN, "이용 제한 중에는 커뮤니티 기능을 쓸 수 없어요."),
    // PUB-06-01 북마크 회원당 200개
    BOOKMARK_LIMIT_EXCEEDED(HttpStatus.CONFLICT, "북마크는 최대 200개까지 담을 수 있어요."),
    // PUB-01-01·02·03 공유하기·미리보기·게시, PUB-02-05 제목 수정
    POST_TITLE_REQUIRED(HttpStatus.BAD_REQUEST, "공개용 제목을 입력해 주세요."),
    POST_RESTRICTED(HttpStatus.FORBIDDEN, "이용 제한 중에는 게시할 수 없어요."),
    POST_OWNER_ONLY(HttpStatus.FORBIDDEN, "여행 소유자만 공개할 수 있어요."),
    POST_ALREADY_PUBLIC(HttpStatus.CONFLICT, "이미 공개한 여행이에요."),
    POST_TRIP_TRASHED(HttpStatus.CONFLICT, "휴지통에 있는 여행은 게시할 수 없어요."),
    // PUB-01-02·03 시간표에 방문 일정이 하나도 없으면 공유 불가
    POST_SCHEDULE_EMPTY(HttpStatus.CONFLICT, "일정을 추가한 뒤 공유할 수 있어요."),
    // PUB-01-01·02·03 겹침(5분 초과)·자정 넘김 방문이 있으면 공유 불가 (12/07 B·D 결정, B ScheduleWarningService).
    // 일차를 넣은 문장("2·4일차 일정에 …")은 fieldErrors[0](field "dayNos")에 담는다
    POST_SCHEDULE_WARNING(HttpStatus.CONFLICT, "일정에 겹치거나 자정을 넘는 방문이 있어 공유할 수 없어요. 일정을 고친 뒤 다시 시도해 주세요."),
    // PUB-02-03 관리자가 비공개로 바꾼 게시물은 소유자가 다시 공유할 수 없음
    POST_ADMIN_HIDDEN(HttpStatus.FORBIDDEN, "관리자가 비공개로 바꾼 게시물이라 다시 공유할 수 없어요."),
    // PUB-08-01·03·04 공개 댓글
    COMMENT_RESTRICTED(HttpStatus.FORBIDDEN, "이용 제한 중에는 댓글을 쓸 수 없어요."),
    COMMENT_EDIT_RESTRICTED(HttpStatus.FORBIDDEN, "이용 제한 중에는 댓글을 고칠 수 없어요."),
    COMMENT_TOO_FAST(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 등록해 주세요."),
    COMMENT_EDIT_FORBIDDEN(HttpStatus.FORBIDDEN, "내가 쓴 댓글만 고칠 수 있어요."),
    COMMENT_DELETE_FORBIDDEN(HttpStatus.FORBIDDEN, "내가 쓴 댓글만 지울 수 있어요."),
    // PUB-07-01·02 내 여행으로 복제: 이용 제한 회원
    CLONE_RESTRICTED(HttpStatus.FORBIDDEN, "이용 제한 중에는 복제할 수 없어요."),
    // PUB-07-02 복제 실패 (원래 여행 도시·이동수단·일정을 읽지 못함, 공동 후보 추가·일정 저장 실패. 전부 되돌림)
    CLONE_FAILED(HttpStatus.SERVICE_UNAVAILABLE, "여행을 복제하지 못했어요. 다시 시도해 주세요."),
    // PUB-09-01 같은 회원이 같은 대상을 처리 전에 다시 신고
    REPORT_DUPLICATE(HttpStatus.CONFLICT, "이미 접수된 신고예요."),
    // PLC-04-01 장소 보관함: 회원당 최대 500개
    SAVED_PLACE_LIMIT(HttpStatus.CONFLICT, "보관함에는 최대 500개까지 담을 수 있어요."),
    // ADM-05-01·02 1:1 문의 (같은 회원 1분에 1건, 답변 뒤 수정·삭제 불가, 남의 문의)
    INQUIRY_TOO_FAST(HttpStatus.TOO_MANY_REQUESTS, "잠시 후 다시 등록해 주세요."),
    INQUIRY_ANSWERED(HttpStatus.CONFLICT, "답변이 달린 문의는 고칠 수 없어요."),
    INQUIRY_FORBIDDEN(HttpStatus.FORBIDDEN, "볼 수 없는 문의예요."),
    // SUP-02-02·04 체크리스트 (공동 여행당 200개, 개인 1인당 200개, 개인 항목은 주인만)
    CHECKLIST_SHARED_LIMIT(HttpStatus.CONFLICT, "체크리스트는 최대 200개까지 만들 수 있어요."),
    CHECKLIST_PERSONAL_LIMIT(HttpStatus.CONFLICT, "개인 체크리스트는 200개까지 만들 수 있어요."),
    CHECKLIST_NOT_OWNER(HttpStatus.FORBIDDEN, "본인 체크리스트만 바꿀 수 있어요."),

    ;

    private final HttpStatus status;
    private final String message;
}
