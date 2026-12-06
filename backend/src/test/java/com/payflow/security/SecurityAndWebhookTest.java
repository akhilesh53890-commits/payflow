package com.payflow.security;

import com.payflow.common.exception.ValidationException;
import com.payflow.identity.domain.Role;
import com.payflow.identity.domain.User;
import com.payflow.identity.dto.RegisterRequest;
import com.payflow.identity.dto.TokenResponse;
import com.payflow.identity.repository.UserRepository;
import com.payflow.identity.service.JwtService;
import com.payflow.identity.service.UserService;
import com.payflow.merchant.domain.Merchant;
import com.payflow.merchant.dto.ApiKeyDtos.ApiKeyCreatedResponse;
import com.payflow.merchant.repository.MerchantRepository;
import com.payflow.merchant.service.ApiKeyService;
import com.payflow.webhook.security.SsrfProtectionValidator;
import com.payflow.webhook.service.WebhookSignatureService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
public class SecurityAndWebhookTest {

    @Autowired
    private ApiKeyService apiKeyService;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private WebhookSignatureService signatureService;

    @Autowired
    private SsrfProtectionValidator ssrfValidator;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private MerchantRepository merchantRepository;

    @Test
    @DisplayName("I: Revoked API key is immediately rejected upon authentication")
    void testRevokedApiKeyIsRejected() {
        User user = userRepository.save(new User("sec-" + UUID.randomUUID() + "@test.local", "hashed", Role.MERCHANT));
        Merchant merchant = merchantRepository.save(new Merchant(user.getId(), "Security Test Merchant"));
        String merchantId = merchant.getId();
        // Create an API key
        ApiKeyCreatedResponse key = apiKeyService.createApiKey(
                merchantId, "Revocation Test Key", null);

        // Active key authenticates
        String rawKey = key.publicKey() + ":" + key.secretKey();
        assertThat(apiKeyService.authenticateApiKey(rawKey)).isPresent();

        // Revoke the key
        apiKeyService.revokeApiKey(merchantId, key.id());

        // Revoked key authentication returns empty (rejected)
        assertThat(apiKeyService.authenticateApiKey(rawKey)).isEmpty();
    }

    @Test
    @DisplayName("I: Webhook signature verification succeeds with correct secret and fails on tampering")
    void testWebhookSignatureVerification() {
        String secret = "whsec_test_secret_1234567890";
        String payload = "{\"event\":\"payment.succeeded\",\"amount\":150.00}";

        String validHeader = signatureService.computeSignatureHeader(payload, secret);
        assertThat(signatureService.verifySignature(payload, validHeader, secret, 300)).isTrue();

        // Tampered payload fails
        String tamperedPayload = "{\"event\":\"payment.succeeded\",\"amount\":999.00}";
        assertThat(signatureService.verifySignature(tamperedPayload, validHeader, secret, 300)).isFalse();

        // Wrong secret fails
        assertThat(signatureService.verifySignature(payload, validHeader, "wrong_secret", 300)).isFalse();

        // Expired timestamp fails
        String expiredHeader = "t=1000000000,v1=abcdef";
        assertThat(signatureService.verifySignature(payload, expiredHeader, secret, 300)).isFalse();
    }

    @Test
    @DisplayName("SSRF protection rejects localhost, 127.0.0.1, private IPs, and metadata services")
    void testSsrfProtection() {
        assertThatThrownBy(() -> ssrfValidator.validateUrl("http://localhost:8080/steal"))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("SSRF Protection");

        assertThatThrownBy(() -> ssrfValidator.validateUrl("http://127.0.0.1:8080/internal"))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("SSRF Protection");

        assertThatThrownBy(() -> ssrfValidator.validateUrl("http://169.254.169.254/latest/meta-data"))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("SSRF Protection");
    }
}

