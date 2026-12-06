package com.payflow.provider;

import com.payflow.identity.domain.Role;
import com.payflow.identity.domain.User;
import com.payflow.identity.repository.UserRepository;
import com.payflow.merchant.domain.Merchant;
import com.payflow.merchant.repository.MerchantRepository;
import com.payflow.payment.domain.PaymentState;
import com.payflow.payment.dto.PaymentDtos.CreatePaymentRequest;
import com.payflow.payment.dto.PaymentDtos.PaymentDetailDto;
import com.payflow.payment.dto.PaymentDtos.PaymentDto;
import com.payflow.payment.service.PaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
public class ProviderAmbiguityAndTimeoutTest {

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private MerchantRepository merchantRepository;

    @Autowired
    private UserRepository userRepository;

    private String merchantId;

    @BeforeEach
    void setUp() {
        Merchant merchant = merchantRepository.findAll().stream().findFirst().orElseGet(() -> {
            User user = userRepository.save(new User("prov-" + UUID.randomUUID() + "@test.local", "hashed", Role.MERCHANT));
            Merchant m = new Merchant(user.getId(), "Provider Test Merchant");
            return merchantRepository.save(m);
        });
        merchantId = merchant.getId();
    }

    @Test
    @DisplayName("F: Provider timeout results in UNKNOWN state without blind failover or double-charging")
    void testProviderTimeoutResultsInUnknownState() {
        // Amount ending in .54 triggers simulated socket timeout in StripeSimulator
        PaymentDto payment = paymentService.processPayment(
                merchantId,
                "idem_timeout_" + UUID.randomUUID(),
                new CreatePaymentRequest(new BigDecimal("120.54"), "USD", "timeout@example.com", "Timeout test", "CARD"),
                "test-user",
                "127.0.0.1"
        );

        // Crucial fintech invariant: DO NOT treat as failed and do not retry blindly
        assertThat(payment.status()).isEqualTo(PaymentState.UNKNOWN);
        assertThat(payment.failureReason()).contains("Ambiguous provider timeout");

        PaymentDetailDto details = paymentService.getPaymentDetail(payment.id(), merchantId);
        assertThat(details.attempts()).hasSize(1);
        assertThat(details.attempts().get(0).getStatus()).isEqualTo("AMBIGUOUS_TIMEOUT");
        assertThat(details.transitions()).anyMatch(t -> t.getToState() == PaymentState.UNKNOWN);
    }

    @Test
    @DisplayName("Card decline is definitively recorded as FAILED and allows safe new attempt")
    void testCardDeclineIsDefinitive() {
        // Amount ending in .99 triggers card decline in StripeSimulator
        PaymentDto payment = paymentService.processPayment(
                merchantId,
                "idem_decline_" + UUID.randomUUID(),
                new CreatePaymentRequest(new BigDecimal("99.99"), "USD", "decline@example.com", "Decline test", "CARD"),
                "test-user",
                "127.0.0.1"
        );

        assertThat(payment.status()).isEqualTo(PaymentState.FAILED);
        assertThat(payment.failureReason()).contains("Card was declined: Insufficient funds");
    }
}

