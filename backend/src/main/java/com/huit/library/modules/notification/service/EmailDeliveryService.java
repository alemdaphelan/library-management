package com.huit.library.modules.notification.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared plain-text email delivery service supporting Brevo HTTPS API (port 443)
 * with fallback to Spring's {@link JavaMailSender} (SMTP) when {@code BREVO_API_KEY} is blank.
 */
@Service
public class EmailDeliveryService {
    private static final String DEFAULT_SENDER_NAME = "Thư viện HUIT";
    private static final String DEFAULT_BREVO_API_URL = "https://api.brevo.com/v3/smtp/email";

    private final JavaMailSender mailSender;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String fromEmail;
    private final String senderName;
    private final String brevoApiKey;
    private final String brevoApiUrl;
    private final Duration readTimeout;

    @Autowired
    public EmailDeliveryService(
            ObjectProvider<JavaMailSender> mailSenderProvider,
            ObjectMapper objectMapper,
            @Value("${library.mail.from:${spring.mail.username:}}") String fromEmail,
            @Value("${library.mail.sender-name:Thư viện HUIT}") String senderName,
            @Value("${library.mail.brevo.api-key:}") String brevoApiKey,
            @Value("${library.mail.brevo.api-url:https://api.brevo.com/v3/smtp/email}")
                    String brevoApiUrl,
            @Value("${library.mail.brevo.connect-timeout-seconds:5}") int connectTimeoutSeconds,
            @Value("${library.mail.brevo.read-timeout-seconds:10}") int readTimeoutSeconds) {
        this(
                mailSenderProvider.getIfAvailable(),
                objectMapper,
                fromEmail,
                senderName,
                brevoApiKey,
                brevoApiUrl,
                connectTimeoutSeconds,
                readTimeoutSeconds);
    }

    public EmailDeliveryService(
            JavaMailSender mailSender,
            ObjectMapper objectMapper,
            String fromEmail,
            String senderName,
            String brevoApiKey,
            String brevoApiUrl,
            int connectTimeoutSeconds,
            int readTimeoutSeconds) {
        this.mailSender = mailSender;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.fromEmail = trimToEmpty(fromEmail);
        String normalizedSenderName = trimToEmpty(senderName);
        this.senderName = normalizedSenderName.isEmpty() ? DEFAULT_SENDER_NAME : normalizedSenderName;
        this.brevoApiKey = trimToEmpty(brevoApiKey);
        String normalizedBrevoUrl = trimToEmpty(brevoApiUrl);
        this.brevoApiUrl =
                normalizedBrevoUrl.isEmpty() ? DEFAULT_BREVO_API_URL : normalizedBrevoUrl;
        int safeConnectTimeout = Math.max(1, connectTimeoutSeconds);
        int safeReadTimeout = Math.max(1, readTimeoutSeconds);
        this.httpClient =
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(safeConnectTimeout))
                        .build();
        this.readTimeout = Duration.ofSeconds(safeReadTimeout);
    }

    public static EmailDeliveryService smtpOnly(JavaMailSender mailSender, String fromEmail) {
        return new EmailDeliveryService(
                mailSender, new ObjectMapper(), fromEmail, DEFAULT_SENDER_NAME, "", "", 5, 10);
    }

    public void sendTextEmail(String toEmail, String subject, String body) {
        String recipient = trimToEmpty(toEmail);
        if (recipient.isEmpty()) {
            throw new IllegalArgumentException("Địa chỉ email người nhận không được để trống");
        }
        if (!brevoApiKey.isEmpty()) {
            sendViaBrevo(recipient, subject, body);
        } else {
            sendViaSmtp(recipient, subject, body);
        }
    }

    private void sendViaBrevo(String toEmail, String subject, String body) {
        if (fromEmail.isEmpty()) {
            throw new MailSendException("MAIL_FROM chưa được cấu hình cho Brevo API");
        }
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("sender", Map.of("name", senderName, "email", fromEmail));
            payload.put("to", List.of(Map.of("email", toEmail)));
            payload.put("subject", subject == null ? "" : subject);
            payload.put("textContent", body == null ? "" : body);

            String payloadJson = objectMapper.writeValueAsString(payload);
            HttpRequest request =
                    HttpRequest.newBuilder()
                            .uri(URI.create(brevoApiUrl))
                            .timeout(readTimeout)
                            .header("api-key", brevoApiKey)
                            .header("Content-Type", "application/json")
                            .header("Accept", "application/json")
                            .POST(
                                    HttpRequest.BodyPublishers.ofString(
                                            payloadJson, StandardCharsets.UTF_8))
                            .build();

            HttpResponse<String> response =
                    httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                throw new MailSendException(
                        "Brevo API trả về mã lỗi HTTP "
                                + status
                                + ": "
                                + truncate(response.body(), 300));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MailSendException("Gửi email qua Brevo bị gián đoạn", e);
        } catch (IOException | IllegalArgumentException e) {
            throw new MailSendException("Không thể kết nối Brevo API: " + e.getMessage(), e);
        }
    }

    private void sendViaSmtp(String toEmail, String subject, String body) {
        if (mailSender == null) {
            throw new MailSendException("JavaMailSender chưa được cấu hình");
        }
        SimpleMailMessage message = new SimpleMailMessage();
        if (!fromEmail.isEmpty()) {
            message.setFrom(fromEmail);
        }
        message.setTo(toEmail);
        message.setSubject(subject);
        message.setText(body);
        mailSender.send(message);
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }
}
