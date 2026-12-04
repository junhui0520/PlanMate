package com.planmate.ai.client;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** AI 서비스 호출 (EXAONE API Platform, OpenAI 호환 chat/completions): 요청 모양·답 읽기·실패 종류 (가짜 서버) */
class AiClientTest {

    private static final String URL = "https://api.exaone.ai/v1/chat/completions";

    private MockRestServiceServer server;
    private RestClient.Builder builder;
    private AiClient client;

    @BeforeEach
    void setUp() {
        builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new AiClient(builder, "test-key", "", "");
    }

    @Test
    void 주소_모델을_비워_두면_EXAONE_기본값으로_부르고_답_글을_돌려준다() {
        server.expect(requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-key"))
                .andExpect(jsonPath("$.model").value("k-exaone_v2.5"))
                .andExpect(jsonPath("$.messages[0].role").value("system"))
                .andExpect(jsonPath("$.messages[0].content").value("지시"))
                .andExpect(jsonPath("$.messages[1].role").value("user"))
                .andExpect(jsonPath("$.messages[1].content").value("질문"))
                .andExpect(jsonPath("$.max_tokens").value(AiClient.MAX_TOKENS))
                .andExpect(jsonPath("$.stream").value(false))
                .andExpect(jsonPath("$.reasoning_effort").value("low"))
                .andRespond(withSuccess("""
                        {
                          "id": "chatcmpl-1",
                          "model": "k-exaone_v2.5",
                          "choices": [
                            { "index": 0, "finish_reason": "stop",
                              "message": { "role": "assistant", "content": "\\n\\n{\\"days\\":[]}",
                                           "reasoning_content": "생각" } }
                          ],
                          "usage": { "prompt_tokens": 10, "completion_tokens": 20, "total_tokens": 30,
                                     "reasoning_tokens": 15 }
                        }
                        """, MediaType.APPLICATION_JSON));

        AiClient.Reply reply = client.chat("지시", "질문");

        server.verify();
        assertThat(reply.status()).isEqualTo(AiClient.Status.OK);
        assertThat(reply.content()).isEqualTo("{\"days\":[]}"); // 앞의 빈 줄은 뗀다
        assertThat(reply.totalTokens()).isEqualTo(30);
    }

    @Test
    void 다른_주소와_모델을_설정하면_그것을_쓴다() {
        AiClient other = new AiClient(builder, "test-key", "https://example.test/v1/", "other-model");
        server.expect(requestTo("https://example.test/v1/chat/completions"))
                .andExpect(jsonPath("$.model").value("other-model"))
                .andRespond(withSuccess("""
                        { "choices": [ { "message": { "content": "ok" } } ] }
                        """, MediaType.APPLICATION_JSON));

        assertThat(other.chat("지시", "질문").status()).isEqualTo(AiClient.Status.OK);
        server.verify();
    }

    @Test
    void 키가_없으면_부르지_않고_실패() {
        AiClient noKey = new AiClient(builder, " ", null, null);

        assertThat(noKey.isConfigured()).isFalse();
        assertThat(noKey.chat("지시", "질문").status()).isEqualTo(AiClient.Status.FAILED);
        server.verify(); // 호출 없음
    }

    @Test
    void 한도를_넘으면_호출_한도_초과() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

        assertThat(client.chat("지시", "질문").status()).isEqualTo(AiClient.Status.RATE_LIMITED);
    }

    @Test
    void 서버_오류는_AI_서비스_오류() {
        server.expect(requestTo(URL)).andRespond(withServerError());

        assertThat(client.chat("지시", "질문").status()).isEqualTo(AiClient.Status.FAILED);
    }

    @Test
    void 답을_기다리다_시간이_지나면_시간_초과() {
        server.expect(requestTo(URL)).andRespond(request -> {
            throw new SocketTimeoutException("read timed out"); // 읽기 시간 초과 흉내
        });

        assertThat(client.chat("지시", "질문").status()).isEqualTo(AiClient.Status.TIMEOUT);
    }

    @Test
    void 답_글이_비어_있으면_형식_오류() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                { "choices": [ { "message": { "content": "  " } } ], "usage": { "total_tokens": 5 } }
                """, MediaType.APPLICATION_JSON));

        AiClient.Reply reply = client.chat("지시", "질문");

        assertThat(reply.status()).isEqualTo(AiClient.Status.FORMAT);
        assertThat(reply.totalTokens()).isEqualTo(5);
    }

    @Test
    void 답에_choices가_없으면_AI_서비스_오류() {
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                { "choices": [] }
                """, MediaType.APPLICATION_JSON));

        assertThat(client.chat("지시", "질문").status()).isEqualTo(AiClient.Status.FAILED);
    }
}
