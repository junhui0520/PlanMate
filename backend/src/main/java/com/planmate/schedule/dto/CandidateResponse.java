package com.planmate.schedule.dto;

import com.planmate.place.dto.PlaceResponse;
import com.planmate.schedule.entity.TripCandidate;

import java.math.BigDecimal;
import java.util.Map;

/**
 * PLC-05-02 공동 후보 카드 한 장 (contracts/schedule.yaml CandidateResponse).
 * 카드: 장소명 앞 별(필수 방문), 장소명, 카테고리, 주소, 추가한 사람("지은 추가"). 일정에 없는 후보(scheduled = false)는 흐리게.
 * 추가한 사람 닉네임은 A MemberService.findNicknames로 채운다. 탈퇴 등으로 없으면 null -> 화면 "탈퇴한 회원 추가".
 *
 * 구글 장소는 이름·주소·카테고리를 저장하지 않아서 후보 목록에서는 null이다(11/30 결정).
 * 화면은 보이는 카드만 GET .../candidates/places로 다시 받아 채운다. 그 응답에서도 null이면 받아 오지 못한 것
 * ("장소 정보를 불러오지 못했어요." + [다시 시도]).
 */
public record CandidateResponse(
        Long candidateId,
        PlaceResponse.Provider provider, // KAKAO / GOOGLE
        String placeId,
        String placeName, // 카카오는 저장값, 구글은 다시 받은 값(목록에서는 null)
        String address,
        BigDecimal lat,
        BigDecimal lng,
        PlaceResponse.Category category,
        boolean required, // 필수 방문 (PLC-05-03)
        Long addedBy, // 추가한 사람 회원 ID. 탈퇴 등으로 비면 null
        String addedByNickname, // 추가한 사람 닉네임("지은 추가"). 탈퇴 처리 중·없는 회원이면 null
        boolean scheduled) { // 이 후보로 만든 방문 항목이 시간표에 1개 이상 있는지 (PLC-05-02 배치 상태)

    /** 닉네임 없이 만들기 (복제·시험 등 닉네임이 필요 없는 곳, 예전 모양 그대로) */
    public CandidateResponse(Long candidateId, PlaceResponse.Provider provider, String placeId, String placeName,
                             String address, BigDecimal lat, BigDecimal lng, PlaceResponse.Category category,
                             boolean required, Long addedBy, boolean scheduled) {
        this(candidateId, provider, placeId, placeName, address, lat, lng, category, required, addedBy, null,
                scheduled);
    }

    /** 닉네임 채우기 (회원 ID -> 닉네임, MemberService.findNicknames 결과) */
    public CandidateResponse withNickname(Map<Long, String> nicknames) {
        return new CandidateResponse(candidateId, provider, placeId, placeName, address, lat, lng, category, required,
                addedBy, addedBy == null ? null : nicknames.get(addedBy), scheduled);
    }

    /** 저장된 값으로 만든 카드 (카카오는 이름까지, 구글은 장소 ID·좌표만) */
    public static CandidateResponse of(TripCandidate candidate, boolean scheduled) {
        return new CandidateResponse(candidate.getCandidateId(),
                PlaceResponse.Provider.valueOf(candidate.getProvider()), candidate.getPlaceId(),
                candidate.getPlaceName(), candidate.getAddress(), candidate.getLat(), candidate.getLng(),
                candidate.getCategory() == null ? null : PlaceResponse.Category.valueOf(candidate.getCategory()),
                Boolean.TRUE.equals(candidate.getRequired()), candidate.getAddedBy(), scheduled);
    }

    /** 구글에서 다시 받은 이름·주소·카테고리를 채운 카드 (받아 오지 못했으면 place의 값이 null이라 그대로 null) */
    public static CandidateResponse withGooglePlace(TripCandidate candidate, boolean scheduled, PlaceResponse place) {
        return new CandidateResponse(candidate.getCandidateId(), PlaceResponse.Provider.GOOGLE, candidate.getPlaceId(),
                place.placeName(), place.address(), candidate.getLat(), candidate.getLng(), place.category(),
                Boolean.TRUE.equals(candidate.getRequired()), candidate.getAddedBy(), scheduled);
    }
}
