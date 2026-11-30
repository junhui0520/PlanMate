package com.planmate.schedule.controller;

import com.planmate.common.exception.BusinessException;
import com.planmate.common.exception.ErrorCode;
import com.planmate.common.security.AccountStatusChecker;
import com.planmate.place.dto.PlaceResponse.Category;
import com.planmate.place.dto.PlaceResponse.Provider;
import com.planmate.schedule.dto.CandidateAddRequest;
import com.planmate.schedule.dto.CandidateResponse;
import com.planmate.schedule.service.CandidateService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * PLC-05 공동 후보 API 확인 (contracts/schedule.yaml).
 */
@WebMvcTest(CandidateController.class)
class CandidateControllerTest {

    private static final Long MEMBER_ID = 1L;

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CandidateService candidateService;

    @MockitoBean
    private AccountStatusChecker accountStatusChecker;

    private final CandidateResponse jeju = new CandidateResponse(301L, Provider.KAKAO, "kakao-1", "성산일출봉", "제주 서귀포시",
            new BigDecimal("33.4580000"), new BigDecimal("126.9420000"), Category.ATTRACTION, true, MEMBER_ID, false);

    @Test
    @WithMockUser
    void 후보_목록을_공통_응답으로_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(candidateService.getCandidates(12L, MEMBER_ID)).willReturn(List.of(jeju));

        mockMvc.perform(get("/api/trips/12/candidates"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].candidateId").value(301))
                .andExpect(jsonPath("$.data[0].provider").value("KAKAO"))
                .andExpect(jsonPath("$.data[0].category").value("ATTRACTION"))
                .andExpect(jsonPath("$.data[0].required").value(true))
                .andExpect(jsonPath("$.data[0].scheduled").value(false));
    }

    @Test
    @WithMockUser
    void 보이는_카드의_장소_정보는_후보_ID_목록으로_받는다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(candidateService.getPlaces(12L, MEMBER_ID, List.of(301L, 302L))).willReturn(List.of(jeju));

        mockMvc.perform(get("/api/trips/12/candidates/places").param("candidateIds", "301,302"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].placeName").value("성산일출봉"));
    }

    @Test
    @WithMockUser
    void 후보를_추가하면_만든_후보를_돌려준다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(candidateService.add(eq(12L), eq(MEMBER_ID), any(CandidateAddRequest.class))).willReturn(jeju);

        mockMvc.perform(post("/api/trips/12/candidates").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"provider":"KAKAO","placeId":"kakao-1","placeName":"성산일출봉","address":"제주 서귀포시",
                                 "lat":33.4580000,"lng":126.9420000,"category":"ATTRACTION"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.candidateId").value(301));
    }

    @Test
    @WithMockUser
    void 좌표가_없으면_입력값_오류() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);

        mockMvc.perform(post("/api/trips/12/candidates").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"provider":"KAKAO","placeId":"kakao-1","placeName":"성산일출봉"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.code").value("INVALID_INPUT"));
    }

    @Test
    @WithMockUser
    void 이미_후보면_409와_중복_안내() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        given(candidateService.add(eq(12L), eq(MEMBER_ID), any(CandidateAddRequest.class)))
                .willThrow(new BusinessException(ErrorCode.CANDIDATE_DUPLICATE));

        mockMvc.perform(post("/api/trips/12/candidates").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"provider":"KAKAO","placeId":"kakao-1","placeName":"성산일출봉","lat":33.45,"lng":126.94}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("이미 이 여행 후보에 있는 장소예요."));
    }

    @Test
    @WithMockUser
    void 시간표에_있는_후보를_지우면_409와_안내() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);
        willThrow(new BusinessException(ErrorCode.CANDIDATE_IN_SCHEDULE)).given(candidateService).delete(12L, MEMBER_ID, 301L);

        mockMvc.perform(delete("/api/trips/12/candidates/301").with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.data.code").value("CANDIDATE_IN_SCHEDULE"));
    }

    @Test
    @WithMockUser
    void 별을_채우고_비우는_주소가_따로_있다() throws Exception {
        given(accountStatusChecker.requireLoginMemberId()).willReturn(MEMBER_ID);

        mockMvc.perform(put("/api/trips/12/candidates/301/required").with(csrf())).andExpect(status().isOk());
        mockMvc.perform(delete("/api/trips/12/candidates/301/required").with(csrf())).andExpect(status().isOk());

        then(candidateService).should().changeRequired(12L, MEMBER_ID, 301L, true);
        then(candidateService).should().changeRequired(12L, MEMBER_ID, 301L, false);
    }
}
