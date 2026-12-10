package com.huit.library.modules.notification.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.huit.library.core.security.JwtUtils;
import com.huit.library.core.security.TokenService;
import com.huit.library.modules.auth.entity.UserEntity;
import com.huit.library.modules.auth.exception.OtpDeliveryException;
import com.huit.library.modules.auth.repository.UserRepository;
import com.huit.library.modules.auth.service.AuthService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EmailDeliveryServiceTest {
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    @Test
    void sendsViaBrevoHttpApiWhenApiKeyConfigured() throws Exception {
        AtomicReference<String> methodRef = new AtomicReference<>();
        AtomicReference<String> apiKeyHeaderRef = new AtomicReference<>();
        AtomicReference<String> bodyRef = new AtomicReference<>();

        String endpoint =
                startServer(
                        201,
                        "{\"messageId\":\"<test-msg-id@brevo>\"}",
                        (exchange, body) -> {
                            methodRef.set(exchange.getRequestMethod());
                            apiKeyHeaderRef.set(exchange.getRequestHeaders().getFirst("api-key"));
                            bodyRef.set(body);
                        });

        JavaMailSender mailSender = mock(JavaMailSender.class);
        EmailDeliveryService service =
                new EmailDeliveryService(
                        mailSender,
                        OBJECT_MAPPER,
                        "library@huit.edu.vn",
                        "Thư viện HUIT",
                        "xkeysib-test-secret-key",
                        endpoint,
                        5,
                        10);

        service.sendTextEmail(
                "student@huit.edu.vn",
                "Mã xác nhận khôi phục mật khẩu – Thư viện HUIT",
                "Xin chào Bảo Hân, mã OTP của bạn là 123456.");

        verifyNoInteractions(mailSender);
        assertThat(methodRef.get()).isEqualTo("POST");
        assertThat(apiKeyHeaderRef.get()).isEqualTo("xkeysib-test-secret-key");

        JsonNode json = OBJECT_MAPPER.readTree(bodyRef.get());
        assertThat(json.path("sender").path("email").asText()).isEqualTo("library@huit.edu.vn");
        assertThat(json.path("sender").path("name").asText()).isEqualTo("Thư viện HUIT");
        assertThat(json.path("to").get(0).path("email").asText()).isEqualTo("student@huit.edu.vn");
        assertThat(json.path("subject").asText())
                .isEqualTo("Mã xác nhận khôi phục mật khẩu – Thư viện HUIT");
        assertThat(json.path("textContent").asText())
                .isEqualTo("Xin chào Bảo Hân, mã OTP của bạn là 123456.");
    }

    @Test
    void throwsMailSendExceptionWhenBrevoReturnsErrorWithoutLeakingApiKey() throws Exception {
        String apiKey = "xkeysib-super-secret-do-not-leak";
        String endpoint =
                startServer(
                        401,
                        "{\"code\":\"unauthorized\",\"message\":\"Key not found\"}",
                        (exchange, body) -> {});

        JavaMailSender mailSender = mock(JavaMailSender.class);
        EmailDeliveryService service =
                new EmailDeliveryService(
                        mailSender,
                        OBJECT_MAPPER,
                        "library@huit.edu.vn",
                        "Thư viện HUIT",
                        apiKey,
                        endpoint,
                        5,
                        10);

        assertThatThrownBy(
                        () ->
                                service.sendTextEmail(
                                        "student@huit.edu.vn", "Subject", "Body content"))
                .isInstanceOf(MailSendException.class)
                .hasMessageContaining("401")
                .satisfies(
                        ex -> assertThat(ex.getMessage()).doesNotContain(apiKey));
        verifyNoInteractions(mailSender);
    }

    @Test
    void failsFastWhenBrevoConfiguredWithoutFromEmail() {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        EmailDeliveryService service =
                new EmailDeliveryService(
                        mailSender,
                        OBJECT_MAPPER,
                        "   ",
                        "Thư viện HUIT",
                        "xkeysib-test-key",
                        "http://127.0.0.1:1/unreachable",
                        5,
                        10);

        assertThatThrownBy(
                        () -> service.sendTextEmail("student@huit.edu.vn", "Subject", "Body"))
                .isInstanceOf(MailSendException.class)
                .hasMessageContaining("MAIL_FROM");
        verifyNoInteractions(mailSender);
    }

    @Test
    void fallsBackToSmtpWhenBrevoApiKeyIsBlank() {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        EmailDeliveryService service =
                new EmailDeliveryService(
                        mailSender,
                        OBJECT_MAPPER,
                        "no-reply@huit.edu.vn",
                        "Thư viện HUIT",
                        "   ",
                        "http://127.0.0.1:1/unused",
                        5,
                        10);

        service.sendTextEmail("reader@huit.edu.vn", "Tiêu đề thử nghiệm", "Nội dung thử nghiệm");

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        SimpleMailMessage sent = captor.getValue();
        assertThat(sent.getFrom()).isEqualTo("no-reply@huit.edu.vn");
        assertThat(sent.getTo()).containsExactly("reader@huit.edu.vn");
        assertThat(sent.getSubject()).isEqualTo("Tiêu đề thử nghiệm");
        assertThat(sent.getText()).isEqualTo("Nội dung thử nghiệm");
    }

    @Test
    void authServiceForgotPasswordAndVerifyOtpEndToEndWithBrevoHttpServer() throws Exception {
        AtomicReference<String> receivedBody = new AtomicReference<>();
        String endpoint =
                startServer(
                        201,
                        "{\"messageId\":\"<otp-msg@brevo>\"}",
                        (exchange, body) -> receivedBody.set(body));

        Map<String, String> redisStore = new ConcurrentHashMap<>();
        StringRedisTemplate redisTemplate = inMemoryRedisTemplate(redisStore);

        UserRepository userRepository = mock(UserRepository.class);
        UserEntity user = new UserEntity();
        user.setEmail("lamto20050505@gmail.com");
        user.setFullName("Tô Khiết Lâm");
        when(userRepository.findFirstByEmailOrMssv(
                        "lamto20050505@gmail.com", "lamto20050505@gmail.com"))
                .thenReturn(Optional.of(user));

        EmailDeliveryService emailDeliveryService =
                new EmailDeliveryService(
                        (JavaMailSender) null,
                        OBJECT_MAPPER,
                        "lamto20050505@gmail.com",
                        "Thư viện HUIT",
                        "xkeysib-e2e-key",
                        endpoint,
                        5,
                        10);

        AuthService authService =
                new AuthService(
                        mock(AuthenticationManager.class),
                        mock(JwtUtils.class),
                        userRepository,
                        mock(PasswordEncoder.class),
                        mock(TokenService.class),
                        redisTemplate,
                        emailDeliveryService);

        authService.forgotPassword("lamto20050505@gmail.com");

        assertThat(receivedBody.get()).isNotBlank();
        JsonNode json = OBJECT_MAPPER.readTree(receivedBody.get());
        String textContent = json.path("textContent").asText();
        Matcher matcher = Pattern.compile("(\\d{6})").matcher(textContent);
        assertThat(matcher.find()).isTrue();
        String extractedOtp = matcher.group(1);

        boolean verified = authService.verifyOtp("lamto20050505@gmail.com", extractedOtp);
        assertThat(verified).isTrue();
        assertThat(redisStore).containsEntry("auth:otp:lamto20050505@gmail.com", extractedOtp);
    }

    @Test
    void authServiceForgotPasswordCleansRedisWhenBrevoHttpFails() throws Exception {
        String endpoint =
                startServer(
                        500,
                        "{\"message\":\"Internal error\"}",
                        (exchange, body) -> {});

        Map<String, String> redisStore = new ConcurrentHashMap<>();
        StringRedisTemplate redisTemplate = inMemoryRedisTemplate(redisStore);

        UserRepository userRepository = mock(UserRepository.class);
        UserEntity user = new UserEntity();
        user.setEmail("lamto20050505@gmail.com");
        user.setFullName("Tô Khiết Lâm");
        when(userRepository.findFirstByEmailOrMssv(
                        "lamto20050505@gmail.com", "lamto20050505@gmail.com"))
                .thenReturn(Optional.of(user));

        EmailDeliveryService emailDeliveryService =
                new EmailDeliveryService(
                        (JavaMailSender) null,
                        OBJECT_MAPPER,
                        "lamto20050505@gmail.com",
                        "Thư viện HUIT",
                        "xkeysib-e2e-key",
                        endpoint,
                        5,
                        10);

        AuthService authService =
                new AuthService(
                        mock(AuthenticationManager.class),
                        mock(JwtUtils.class),
                        userRepository,
                        mock(PasswordEncoder.class),
                        mock(TokenService.class),
                        redisTemplate,
                        emailDeliveryService);

        assertThatThrownBy(() -> authService.forgotPassword("lamto20050505@gmail.com"))
                .isInstanceOf(OtpDeliveryException.class)
                .hasMessage("Không thể gửi mã OTP lúc này. Vui lòng thử lại sau.");

        assertThat(redisStore).doesNotContainKey("auth:otp:lamto20050505@gmail.com");
        assertThat(redisStore).doesNotContainKey("auth:otp:resend:lamto20050505@gmail.com");
        assertThat(redisStore).doesNotContainKey("auth:otp:attempts:lamto20050505@gmail.com");
        assertThat(redisStore).doesNotContainKey("auth:otp:lock:lamto20050505@gmail.com");
    }

    @FunctionalInterface
    private interface RequestCapture {
        void accept(com.sun.net.httpserver.HttpExchange exchange, String body);
    }

    private String startServer(int statusCode, String responseBody, RequestCapture capture)
            throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/v3/smtp/email",
                exchange -> {
                    String requestBody =
                            new String(
                                    exchange.getRequestBody().readAllBytes(),
                                    StandardCharsets.UTF_8);
                    capture.accept(exchange, requestBody);
                    byte[] responseBytes = responseBody.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(statusCode, responseBytes.length);
                    try (var os = exchange.getResponseBody()) {
                        os.write(responseBytes);
                    }
                });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v3/smtp/email";
    }

    @SuppressWarnings("unchecked")
    private static StringRedisTemplate inMemoryRedisTemplate(Map<String, String> store) {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        doAnswer(
                        invocation -> {
                            store.put(invocation.getArgument(0), invocation.getArgument(1));
                            return null;
                        })
                .when(valueOps)
                .set(anyString(), anyString(), anyLong(), any(TimeUnit.class));

        when(valueOps.setIfAbsent(anyString(), anyString(), anyLong(), any(TimeUnit.class)))
                .thenAnswer(
                        invocation -> {
                            String key = invocation.getArgument(0);
                            String value = invocation.getArgument(1);
                            return store.putIfAbsent(key, value) == null;
                        });

        when(valueOps.get(anyString()))
                .thenAnswer(invocation -> store.get(invocation.<String>getArgument(0)));

        when(valueOps.increment(anyString()))
                .thenAnswer(
                        invocation -> {
                            String key = invocation.getArgument(0);
                            String updated =
                                    store.compute(
                                            key,
                                            (k, v) ->
                                                    v == null
                                                            ? "1"
                                                            : String.valueOf(
                                                                    Long.parseLong(v) + 1L));
                            return Long.parseLong(updated);
                        });

        when(redisTemplate.hasKey(anyString()))
                .thenAnswer(invocation -> store.containsKey(invocation.<String>getArgument(0)));

        when(redisTemplate.delete(anyString()))
                .thenAnswer(
                        invocation -> store.remove(invocation.<String>getArgument(0)) != null);

        when(redisTemplate.expire(anyString(), anyLong(), any(TimeUnit.class))).thenReturn(true);
        return redisTemplate;
    }
}
