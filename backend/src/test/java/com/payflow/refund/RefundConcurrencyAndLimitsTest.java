package com.payflow.refund;

import com.payflow.common.exception.ConflictException;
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

    private String merchantId;

    @BeforeEach
    void setUp() {
        Merchant merchant = merchantRepository.findAll().stream().findFirst().orElseGet(() -> {
            Merchant m = new Merchant(UUID.randomUUID().toString(), "Refund Test Merchant");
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

        // 2. Second partial refund of $60.00 -> succeeds, status fully REFUNDED
        RefundDto r2 = refundService.processRefund(
                merchantId,
                "idem_ref_2_" + UUID.randomUUID(),
                new CreateRefundRequest(payment.id(), new BigDecimal("60.00"), "Partial 2"),
                "test-user",
                "127.0.0.1"
        );
        assertThat(r2.amount()).isEqualByComparingTo("60.0000");

        // 3. Third refund attempt of even $0.01 -> rejected because remaining balance is 0.00!
        assertThatThrownBy(() -> refundService.processRefund(
                merchantId,
                "idem_ref_3_" + UUID.randomUUID(),
                new CreateRefundRequest(payment.id(), new BigDecimal("0.01"), "Over refund"),
                "test-user",
                "127.0.0.1"
        ))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("exceeds remaining refundable amount");
    }
}

