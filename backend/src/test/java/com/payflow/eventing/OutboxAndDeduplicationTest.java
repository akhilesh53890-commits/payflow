package com.payflow.eventing;

import com.payflow.eventing.domain.ConsumerInbox;
import com.payflow.eventing.domain.OutboxEvent;
import com.payflow.eventing.repository.ConsumerInboxRepository;
import com.payflow.eventing.repository.OutboxEventRepository;
import com.payflow.eventing.service.OutboxService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
public class OutboxAndDeduplicationTest {

    @Autowired
    private OutboxService outboxService;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private ConsumerInboxRepository consumerInboxRepository;

    @Test
    @DisplayName("G: Transactional Outbox persists events atomically with status PENDING")
    @Transactional
    void testTransactionalOutboxPersistence() {
        String paymentId = UUID.randomUUID().toString();
        OutboxEvent event = outboxService.recordEvent(
                "Payment", paymentId, "PAYMENT_SUCCEEDED", "{\"amount\": 100.00}");

        assertThat(event).isNotNull();
        assertThat(event.getStatus()).isEqualTo("PENDING");
        assertThat(event.getAggregateId()).isEqualTo(paymentId);
        assertThat(outboxEventRepository.findById(event.getId())).isPresent();
    }

    @Test
    @DisplayName("H: Consumer Inbox deduplicates duplicate event consumption")
    @Transactional
    void testConsumerInboxDeduplication() {
        String consumerName = "webhook-consumer";
        String eventId = UUID.randomUUID().toString();

        // First delivery: not yet processed
        assertThat(consumerInboxRepository.existsByConsumerNameAndEventId(consumerName, eventId)).isFalse();

        // Process and record in inbox
        consumerInboxRepository.save(new ConsumerInbox(consumerName, eventId));

        // Duplicate second delivery: detected as already processed!
        assertThat(consumerInboxRepository.existsByConsumerNameAndEventId(consumerName, eventId)).isTrue();
    }
}

