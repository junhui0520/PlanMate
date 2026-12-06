package com.planmate.member.dto;

import com.planmate.admin.entity.MemberRestriction;

import java.time.LocalDateTime;

/**
 * ADM-01-04 내 커뮤니티 이용 제한 (커뮤니티 맨 위 안내 띠, Figma A-17).
 * 본인 화면에는 사유·기간만 준다. 관리자 메모·조치한 관리자·신고자 정보는 담지 않는다.
 *
 * @param restrictionId [1:1 문의하기]로 넘길 제한 ID
 * @param reasonCode    사유 (화면 이름은 화면이 붙인다)
 * @param startsAt      시작 시각 (서버 시각 = KST)
 * @param endsAt        종료 시각 (없으면 null)
 */
public record MyRestrictionResponse(Long restrictionId, MemberRestriction.Reason reasonCode,
                                    LocalDateTime startsAt, LocalDateTime endsAt) {

    public static MyRestrictionResponse from(MemberRestriction restriction) {
        return new MyRestrictionResponse(restriction.getRestrictionId(), restriction.getReasonCode(),
                restriction.getStartsAt(), restriction.getEndsAt());
    }
}
