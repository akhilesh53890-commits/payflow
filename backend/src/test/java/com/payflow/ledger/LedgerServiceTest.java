package com.payflow.ledger;

import com.payflow.common.exception.ValidationException;
import com.payflow.ledger.domain.AccountType;
import com.payflow.ledger.domain.EntryType;
import com.payflow.ledger.domain.ReferenceType;
import com.payflow.ledger.dto.LedgerDtos.*;
import com.payflow.ledger.service.LedgerService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
public class LedgerServiceTest {

    @Autowired
    private LedgerService ledgerService;

    @Test
    @DisplayName("D: Every posted journal balances per currency; unbalanced journals are strictly rejected")
    @Transactional
    void testUnbalancedJournalRejected() {
        String merchId = UUID.randomUUID().toString();
        String debitAcct = "1010-TEST-CUST-USD";
        String creditAcct = "2010-TEST-MERCH-USD";

        ledgerService.getOrCreateAccount(null, debitAcct, "Customer Transit", AccountType.ASSET, "USD");
        ledgerService.getOrCreateAccount(merchId, creditAcct, "Merchant Account", AccountType.LIABILITY, "USD");

        // Attempt unbalanced journal: Debit $100.00, Credit $90.00
        PostJournalCommand unbalanced = new PostJournalCommand(
                ReferenceType.PAYMENT,
                UUID.randomUUID().toString(),
                "Unbalanced Test",
                "USD",
                List.of(
                        new EntryRequest(debitAcct, EntryType.DEBIT, new BigDecimal("100.00"), "USD"),
                        new EntryRequest(creditAcct, EntryType.CREDIT, new BigDecimal("90.00"), "USD")
                )
        );

        assertThatThrownBy(() -> ledgerService.postJournal(unbalanced))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Ledger journal is unbalanced");
    }

    @Test
    @DisplayName("D: Balanced journal succeeds and maintains correct derived balances")
    @Transactional
    void testBalancedJournalSucceeds() {
        String merchId = UUID.randomUUID().toString();
        String debitAcct = "1010-BALANCED-CUST-USD";
        String creditAcct = "2010-BALANCED-MERCH-USD";

        ledgerService.getOrCreateAccount(null, debitAcct, "Customer Transit", AccountType.ASSET, "USD");
        ledgerService.getOrCreateAccount(merchId, creditAcct, "Merchant Account", AccountType.LIABILITY, "USD");

        PostJournalCommand balanced = new PostJournalCommand(
                ReferenceType.PAYMENT,
                UUID.randomUUID().toString(),
                "Balanced Journal Post",
                "USD",
                List.of(
                        new EntryRequest(debitAcct, EntryType.DEBIT, new BigDecimal("250.00"), "USD"),
                        new EntryRequest(creditAcct, EntryType.CREDIT, new BigDecimal("250.00"), "USD")
                )
        );

        LedgerTransactionDto tx = ledgerService.postJournal(balanced);
        assertThat(tx).isNotNull();
        assertThat(tx.entries()).hasSize(2);

        AccountBalanceDto debitBal = ledgerService.getAccountBalance(debitAcct);
        AccountBalanceDto creditBal = ledgerService.getAccountBalance(creditAcct);

        assertThat(debitBal.netBalance()).isEqualByComparingTo("250.0000");
        assertThat(creditBal.netBalance()).isEqualByComparingTo("250.0000");
    }

    @Test
    @DisplayName("Currency mismatch between entry and transaction currency is rejected")
    @Transactional
    void testCurrencyMismatchRejected() {
        String debitAcct = "1010-CURR-CUST-USD";
        String creditAcct = "2010-CURR-MERCH-USD";

        ledgerService.getOrCreateAccount(null, debitAcct, "Customer Transit", AccountType.ASSET, "USD");
        ledgerService.getOrCreateAccount(null, creditAcct, "Merchant Account", AccountType.LIABILITY, "USD");

        PostJournalCommand mismatch = new PostJournalCommand(
                ReferenceType.PAYMENT,
                UUID.randomUUID().toString(),
                "Currency Mismatch",
                "USD",
                List.of(
                        new EntryRequest(debitAcct, EntryType.DEBIT, new BigDecimal("100.00"), "EUR"), // EUR != USD
                        new EntryRequest(creditAcct, EntryType.CREDIT, new BigDecimal("100.00"), "USD")
                )
        );

        assertThatThrownBy(() -> ledgerService.postJournal(mismatch))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("does not match transaction currency");
    }

    @Test
    @DisplayName("Reversal journal posts exact inverted balancing entries")
    @Transactional
    void testReversalJournal() {
        String debitAcct = "1010-REV-CUST-USD";
        String creditAcct = "2010-REV-MERCH-USD";

        ledgerService.getOrCreateAccount(null, debitAcct, "Customer Transit", AccountType.ASSET, "USD");
        ledgerService.getOrCreateAccount(null, creditAcct, "Merchant Account", AccountType.LIABILITY, "USD");

        PostJournalCommand original = new PostJournalCommand(
                ReferenceType.PAYMENT,
                UUID.randomUUID().toString(),
                "Original Journal",
                "USD",
                List.of(
                        new EntryRequest(debitAcct, EntryType.DEBIT, new BigDecimal("100.00"), "USD"),
                        new EntryRequest(creditAcct, EntryType.CREDIT, new BigDecimal("100.00"), "USD")
                )
        );

        LedgerTransactionDto originalTx = ledgerService.postJournal(original);
        LedgerTransactionDto reversalTx = ledgerService.reverseJournal(originalTx.id(), "Chargeback dispute");

        assertThat(reversalTx).isNotNull();
        assertThat(reversalTx.referenceType()).isEqualTo(ReferenceType.ADJUSTMENT);
        assertThat(reversalTx.entries()).hasSize(2);

        // After reversal, net balances should return to 0.00
        AccountBalanceDto debitBal = ledgerService.getAccountBalance(debitAcct);
        AccountBalanceDto creditBal = ledgerService.getAccountBalance(creditAcct);

        assertThat(debitBal.netBalance()).isEqualByComparingTo("0.0000");
        assertThat(creditBal.netBalance()).isEqualByComparingTo("0.0000");
    }
}

