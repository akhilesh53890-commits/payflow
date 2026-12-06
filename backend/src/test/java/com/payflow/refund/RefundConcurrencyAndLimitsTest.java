package com.payflow.refund;

import com.payflow.common.exception.ConflictException;
import com.payflow.identity.domain.Role;
import com.payflow.identity.domain.User;
import com.payflow.identity.repository.UserRepository;
import com.payflow.merchant.domain.Merchant;
import com.payflow.merchant.repository.MerchantRepository;
import com.payflow.payment.domain.PaymentState;
import com.payflow.payment.dto.PaymentDtos.CreatePaymentRequest;
import com.payflow.payment.dto.PaymentDtos.PaymentDto;
import com.payflow.payment.service.PaymentService;
import com.payflow.refund.dto.RefundDtos.CreateRefundRequest;
import com.payflow.refund.dto.RefundDtos.RefundDto;
import com.payflow.refund.service.RefundService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
public class RefundConcurrencyAndLimitsTest {

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private RefundService refundService;

    @Autowired
    private MerchantRepository merchantRepository;

    @Autowired
    private UserRepository userRepository;

    private String merchantId;

    @BeforeEach
    void setUp() {
        Merchant merchant = merchantRepository.findAll().stream().findFirst().orElseGet(() -> {
            User user = userRepository.save(new User("refund-" + UUID.randomUUID() + "@test.local", "hashed", Role.MERCHANT));
            Merchant m = new Merchant(user.getId(), "Refund Test Merchant");
            return merchantRepository.save(m);
        });
        merchantId = merchant.getId();
    }

    @Test
    @DisplayName("E: Refunds cannot exceed captured payment amount; partial refunds track accurately")
    void testRefundsCannotExceedCapturedAmount() {
        // Create payment of $100.00
        PaymentDto payment = paymentService.processPayment(
                merchantId,
                "idem_pay_" + UUID.randomUUID(),
                new CreatePaymentRequest(new BigDecimal("100.00"), "USD", "refund_test@example.com", "Refund Test", "CARD"),
                "test-user",
                "127.0.0.1"
        );
        assertThat(payment.status()).isEqualTo(PaymentState.SUCCEEDED);

        // 1. First partial refund of $40.00 -> succeeds, status PARTIALLY_REFUNDED
        RefundDto r1 = refundService.processRefund(
                merchantId,
                "idem_ref_1_" + UUID.randomUUID(),
                new CreateRefundRequest(payment.id(), new BigDecimal("40.00"), "Partial 1"),
                "test-user",
                "127.0.0.1"
        );
        assertThat(r1.amount()).isEqualByComparingTo("40.0000");

        // 2. Attempting refund of $60.01 while PARTIALLY_REFUNDED ($60.00 remaining) -> rejected by over-refund guard
        assertThatThrownBy(() -> refundService.processRefund(
                merchantId,
                "idem_ref_over_" + UUID.randomUUID(),
                new CreateRefundRequest(payment.id(), new BigDecimal("60.01"), "Over refund check"),
                "test-user",
                "127.0.0.1"
        ))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("exceeds remaining refundable amount");

        // 3. Second partial refund of $60.00 -> succeeds, status becomes fully REFUNDED
        RefundDto r2 = refundService.processRefund(
                merchantId,
                "idem_ref_2_" + UUID.randomUUID(),
                new CreateRefundRequest(payment.id(), new BigDecimal("60.00"), "Partial 2"),
                "test-user",
                "127.0.0.1"
        );
        assertThat(r2.amount()).isEqualByComparingTo("60.0000");

        // 4. Fourth refund attempt of even $0.01 on fully REFUNDED payment -> rejected!
        assertThatThrownBy(() -> refundService.processRefund(
                merchantId,
                "idem_ref_3_" + UUID.randomUUID(),
                new CreateRefundRequest(payment.id(), new BigDecimal("0.01"), "Already fully refunded"),
                "test-user",
                "127.0.0.1"
        ))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("cannot be refunded");
    }
}

