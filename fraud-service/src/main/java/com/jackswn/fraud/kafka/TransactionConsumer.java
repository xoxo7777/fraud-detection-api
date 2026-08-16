package com.jackswn.fraud.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jackswn.fraud.dto.ScoringRequest;
import com.jackswn.fraud.service.FraudScoringService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class TransactionConsumer {

    private final FraudScoringService fraudScoringService;
    private final ObjectMapper objectMapper;

    @KafkaListener(
            topics = "${fraud.kafka.topics.payment-events:payment-events}",
            groupId = "${spring.kafka.consumer.group-id:fraud-service}",
            containerFactory = "kafkaListenerContainerFactory"
    )
    public void consume(
            @Payload String message,
            @Header(KafkaHeaders.RECEIVED_TOPIC) String topic,
            @Header(KafkaHeaders.RECEIVED_PARTITION) int partition,
            @Header(KafkaHeaders.OFFSET) long offset
    ) {
        log.info("Received message from topic={} partition={} offset={}", topic, partition, offset);
        try {
            ScoringRequest request = objectMapper.readValue(message, ScoringRequest.class);
            fraudScoringService.score(request);
        } catch (Exception e) {
            log.error("Failed to process payment event: {}", message, e);
            // In production: send to DLQ. For now we log and continue.
        }
    }
}
