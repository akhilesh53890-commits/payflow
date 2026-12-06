package com.payflow.reconciliation;

import com.payflow.identity.domain.Role;
import com.payflow.identity.domain.User;
import com.payflow.identity.repository.UserRepository;
import com.payflow.merchant.domain.Merchant;
import com.payflow.merchant.repository.MerchantRepository;
import com.payflow.payment.domain.Payment;
import com.payflow.payment.domain.PaymentState;
import com.payflow.payment.repository.PaymentRepository;
import com.payflow.reconciliation.service.ReconciliationService;
import com.payflow.reconciliation.service.ReconciliationService.RunDetailDto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
public class ReconciliationTest {

    @Autowired
    private ReconciliationService reconciliationService;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private MerchantRepository merchantRepository;

    @Autowired
    private UserRepository userRepository;

    @Test
    @DisplayName("J: Reconciliation detects deliberately introduced discrepancy (orphan payment without ledger)")
    @Transactional
    void testReconciliationDetectsDiscrepancies() {
        User user = userRepository.save(new User("recon-" + UUID.randomUUID() + "@test.local", "hashed", Role.MERCHANT));
        Merchant merchant = merchantRepository.save(new Merchant(user.getId(), "Reconciliation Test Merchant"));

        // Deliberately introduce an orphan succeeded payment WITHOUT posting a ledger journal
        Payment orphanPayment = new Payment(
                merchant.getId(),
                new BigDecimal("999.00"),
                "USD",
                "orphan@example.com",
                "Deliberate test discrepancy",
                "CARD"
        );
        orphanPayment.setStatus(PaymentState.SUCCEEDED);
        paymentRepository.save(orphanPayment);

        // Run reconciliation
        RunDetailDto result = reconciliationService.executeReconciliation();

        assertThat(result.run().getDiscrepanciesFound()).isGreaterThan(0);
        assertThat(result.discrepancies()).anyMatch(d ->
                d.getEntityId().equals(orphanPayment.getId()) && "MISSING_LEDGER".equals(d.getDiscrepancyType()));
    }
}

