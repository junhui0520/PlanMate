package com.planmate.ai.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;

/**
 * AI 서비스 호출 (AGENTS_C: AI 호출은 이 클래스에서만, 키는 환경 변수 AI_API_KEY).
 * 지금 쓰는 서비스: LG EXAONE API Platform, 모델 k-exaone_v2.5 (12/04 결정).
 *
 * EXAONE API Platform 문서(docs.exaone.ai) 기준
 * - POST https://api.exaone.ai/v1/chat/completions, 헤더 Authorization: Bearer {키}. OpenAI Chat Completions와 같은 모양
 * - 요청 model·messages(role system/user)·max_tokens(추론 토큰 포함)·stream·reasoning_effort(low/high/max, 기본 max)
 * - 응답 choices[0].message.content(앞에 빈 줄이 붙을 수 있음), usage.prompt_tokens·completion_tokens·total_tokens
 * - 한도를 넘으면 429. JSON으로만 답하게 하는 옵션은 문서에 없어 답을 읽는 쪽(AiOrderService)이 형식을 검사한다
 * 같은 모양을 쓰는 다른 서비스로 바꿀 때는 주소·모델만 설정(AI_BASE_URL·AI_MODEL)에서 바꾼다.
 *
 * 요청·답 원문은 로그에 남기지 않는다(AIT-01-02). 실패 종류와 사용량만 남긴다.
 */
@Slf4j
@Component
public class AiClient {

    static final String CHAT_PATH = "/chat/completions";
    /** 주소·모델을 비워 두면 쓰는 값 (EXAONE API Platform) */
    static final String DEFAULT_BASE_URL = "https://api.exaone.ai/v1";
    static final String DEFAULT_MODEL = "k-exaone_v2.5";

    /** 추론 토큰까지 포함한 답의 최대 길이 (문서: max_tokens에 추론 토큰이 들어감) */
    static final int MAX_TOKENS = 8192;
    /** 추론 정도. 기본값(max)은 오래 걸려서 낮게 둔다 */
    static final String REASONING_EFFORT = "low";
    /** 답을 기다리는 시간 (확정 필요: 기능정의서에 값 없음) */
    static final Duration READ_TIMEOUT = Duration.ofSeconds(300);

    private static final int TOO_MANY_REQUESTS = 429;

    private final RestClient restClient;
    private final String baseUrl;
    private final String model;
    private final String apiKey;

    /** 스프링이 쓰는 생성자. 키가 없는 컴퓨터에서도 서버가 켜지게 기본값은 빈 값(AI를 부르지 않음) */
    @Autowired
    public AiClient(@Value("${planmate.ai.api-key:}") String apiKey,
                    @Value("${planmate.ai.base-url:}") String baseUrl,
                    @Value("${planmate.ai.model:}") String model) {
        this(defaultRestClientBuilder(), apiKey, baseUrl, model);
    }

    /** 테스트용 (MockRestServiceServer.bindTo(builder)로 묶은 builder를 받는다). 주소·모델이 비어 있으면 기본값 */
    AiClient(RestClient.Builder restClientBuilder, String apiKey, String baseUrl, String model) {
        this.restClient = restClientBuilder.build();
        this.apiKey = apiKey == null ? "" : apiKey.strip();
        String url = baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl.strip();
        this.baseUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        this.model = model == null || model.isBlank() ? DEFAULT_MODEL : model.strip();
    }

    // 다른 외부 호출과 같은 방식: 연결 5초. 읽기는 AI 답이 오래 걸려 READ_TIMEOUT
    private static RestClient.Builder defaultRestClientBuilder() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(READ_TIMEOUT);
        return RestClient.builder().requestFactory(requestFactory);
    }

    /** 키가 설정돼 있는지. 없으면 AI를 부르지 않는다 */
    public boolean isConfigured() {
        return !apiKey.isEmpty();
    }

    /**
     * 지시문(system)과 질문(user)을 보내고 답 글을 받는다. 실패하면 실패 종류를 담아 돌려준다(던지지 않음).
     * 답 글이 비어 있으면 FORMAT(형식 오류, 부르는 쪽이 1번 다시 부름)
     */
    public Reply chat(String system, String user) {
        if (!isConfigured()) {
            log.warn("AI 호출 실패: reason=KEY_MISSING");
            return Reply.failed(Status.FAILED);
        }
        ChatRequest request = new ChatRequest(model,
                List.of(new Message("system", system), new Message("user", user)),
                MAX_TOKENS, false, REASONING_EFFORT);
        ChatResponse response;
        try {
            response = restClient.post()
                    .uri(baseUrl + CHAT_PATH)
                    .header("Authorization", "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(ChatResponse.class);
        } catch (RestClientException e) {
            // 실패 종류만 기록하고 원래 예외는 붙이지 않는다(예외 메시지에 요청·키·응답 본문이 들어갈 수 있음)
            Status status = statusOf(e);
            log.warn("AI 호출 실패: reason={}", reason(e));
            return Reply.failed(status);
        }
        if (response == null || response.choices() == null || response.choices().isEmpty()) {
            log.warn("AI 호출 실패: reason=EMPTY_BODY");
            return Reply.failed(Status.FAILED);
        }
        Choice choice = response.choices().getFirst();
        String content = choice == null || choice.message() == null ? null : choice.message().content();
        Integer totalTokens = response.usage() == null ? null : response.usage().totalTokens();
        if (content == null || content.isBlank()) {
            log.warn("AI 답 형식 오류: reason=EMPTY_CONTENT, totalTokens={}", totalTokens);
            return new Reply(Status.FORMAT, null, totalTokens);
        }
        return new Reply(Status.OK, content.strip(), totalTokens);
    }

    static Status statusOf(RestClientException e) {
        if (e instanceof RestClientResponseException response) {
            return response.getStatusCode().value() == TOO_MANY_REQUESTS ? Status.RATE_LIMITED : Status.FAILED;
        }
        if (e instanceof ResourceAccessException && isTimeout(e)) {
            return Status.TIMEOUT;
        }
        return Status.FAILED;
    }

    // 원인 사슬에 시간 초과가 있는지 (JDK HttpClient는 HttpTimeoutException, 그 밖은 SocketTimeoutException)
    private static boolean isTimeout(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }

    private static String reason(RestClientException e) {
        if (e instanceof RestClientResponseException response) {
            return "HTTP_" + response.getStatusCode().value();
        }
        if (e instanceof ResourceAccessException) {
            return isTimeout(e) ? "TIMEOUT" : "CONNECTION";
        }
        return "UNKNOWN";
    }

    /** 호출 결과 종류: 성공 / AI 서비스 오류 / 시간 초과 / 호출 한도 초과 / 답이 비어 있음(형식 오류) */
    public enum Status { OK, FAILED, TIMEOUT, RATE_LIMITED, FORMAT }

    /** 호출 결과. content = 답 글(성공일 때만), totalTokens = 사용량(응답에 없으면 null) */
    public record Reply(Status status, String content, Integer totalTokens) {

        public static Reply failed(Status status) {
            return new Reply(status, null, null);
        }
    }

    // ===== 요청·응답 모양 (쓰는 칸만) =====

    public record ChatRequest(String model, List<Message> messages, @JsonProperty("max_tokens") int maxTokens,
                       boolean stream, @JsonProperty("reasoning_effort") String reasoningEffort) {
    }

    public record Message(String role, String content) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ChatResponse(List<Choice> choices, Usage usage) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Choice(ResponseMessage message) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ResponseMessage(String content) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Usage(@JsonProperty("total_tokens") Integer totalTokens) {
    }
}
