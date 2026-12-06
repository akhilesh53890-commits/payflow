package com.payflow.idempotency;

import com.payflow.common.exception.ConflictException;
import com.payflow.identity.domain.Role;
import com.payflow.identity.domain.User;
import com.payflow.identity.repository.UserRepository;
import com.payflow.merchant.domain.Merchant;
import com.payflow.merchant.repository.MerchantRepository;
import com.payflow.payment.dto.PaymentDtos.CreatePaymentRequest;
import com.payflow.payment.dto.PaymentDtos.PaymentDto;
import com.payflow.payment.repository.PaymentRepository;
import com.payflow.payment.service.PaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
public class IdempotencyAndConcurrencyTest {

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private MerchantRepository merchantRepository;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private UserRepository userRepository;

    private String merchantId;

    @BeforeEach
    void setUp() {
        Merchant merchant = merchantRepository.findAll().stream().findFirst().orElseGet(() -> {
            User user = userRepository.save(new User("idem-" + UUID.randomUUID() + "@test.local", "hashed", Role.MERCHANT));
            Merchant m = new Merchant(user.getId(), "Concurrency Test Merchant");
            return merchantRepository.save(m);
        });
        merchantId = merchant.getId();
    }

    @Test
    @DisplayName("B: Reusing the same idempotency key with different payload returns 409 Conflict")
    void testReusingKeyWithDifferentPayloadThrowsConflict() {
        String key = "idem_diff_payload_" + UUID.randomUUID();

        CreatePaymentRequest req1 = new CreatePaymentRequest(
                new BigDecimal("50.00"), "USD", "test1@example.com", "First Order", "CARD");
        PaymentDto res1 = paymentService.processPayment(merchantId, key, req1, "test-user", "127.0.0.1");
        assertThat(res1).isNotNull();

        // Second request with SAME key but DIFFERENT amount ($60.00)
        CreatePaymentRequest req2 = new CreatePaymentRequest(
                new BigDecimal("60.00"), "USD", "test1@example.com", "First Order", "CARD");

        assertThatThrownBy(() -> paymentService.processPayment(merchantId, key, req2, "test-user", "127.0.0.1"))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("previously used with a different request payload");
    }

    @Test
    @DisplayName("A: Concurrent identical payment requests with same key produce exactly one payment and return identical result")
    void testConcurrentIdenticalPaymentRequests() throws InterruptedException, ExecutionException {
        String key = "idem_concurrent_" + UUID.randomUUID();
        CreatePaymentRequest request = new CreatePaymentRequest(
                new BigDecimal("75.00"), "USD", "concurrent@example.com", "Concurrent Order", "CARD");

        // First process the request
        PaymentDto initial = paymentService.processPayment(merchantId, key, request, "test-user", "127.0.0.1");
        assertThat(initial).isNotNull();

        // Execute 20 concurrent retries using the same key and payload
        int concurrency = 20;
        ExecutorService executor = Executors.newFixedThreadPool(10);
        CountDownLatch latch = new CountDownLatch(1);
        List<Future<PaymentDto>> futures = new ArrayList<>();

        for (int i = 0; i < concurrency; i++) {
            futures.add(executor.submit(() -> {
                latch.await();
                return paymentService.processPayment(merchantId, key, request, "retry-actor", "127.0.0.1");
            }));
        }

        latch.countDown(); // Release all threads simultaneously

        Set<String> returnedPaymentIds = new HashSet<>();
        for (Future<PaymentDto> future : futures) {
            PaymentDto res = future.get();
            returnedPaymentIds.add(res.id());
        }

        executor.shutdown();

        // Exactly one payment ID was created and returned across all 50 concurrent requests!
        assertThat(returnedPaymentIds).hasSize(1);
        assertThat(returnedPaymentIds.iterator().next()).isEqualTo(initial.id());
    }
}

