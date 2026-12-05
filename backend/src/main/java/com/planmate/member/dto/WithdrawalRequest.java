package com.planmate.member.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * ACC-06-03 탈퇴 확정 입력값.
 *
 * @param confirmText   최종 확인 창의 확인 문구. '탈퇴하는 것에 동의합니다.'와 정확히 같아야 한다(화면과 같은 문구, Figma A-25)
 * @param deleteTripIds 탈퇴 화면에서 [삭제]를 고른 소유 여행 ID(활성·휴지통). 없으면 빈 목록
 */
public record WithdrawalRequest(
        @NotNull(message = "확인 문구를 입력해 주세요.")
        @Pattern(regexp = "^탈퇴하는 것에 동의합니다\\.$", message = "확인 문구를 입력해 주세요.")
        String confirmText,
        @Size(max = 100, message = "입력값을 확인해 주세요.")
        List<@NotNull(message = "입력값을 확인해 주세요.") Long> deleteTripIds
) {

    /** 비어 있으면 빈 목록 */
    public List<Long> deleteTripIdsOrEmpty() {
        return deleteTripIds == null ? List.of() : deleteTripIds;
    }
}
