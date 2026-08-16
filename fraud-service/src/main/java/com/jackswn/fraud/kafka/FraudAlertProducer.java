package com.jackswn.fraud.kafka;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jackswn.fraud.domain.FraudCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

@Slf4j
@Component
@RequiredArgsConstructor
public class FraudAlertProducer {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    @Value("${fraud.kafka.topics.fraud-alerts:fraud-alerts}")
    private String fraudAlertsTopic;

    public void publishAlert(FraudCase fraudCase) {
        Map<String, Object> alert = new HashMap<>();
        alert.put("caseId", fraudCase.getId().toString());
        alert.put("transactionId", fraudCase.getTransactionId());
        alert.put("accountId", fraudCase.getAccountId());
        alert.put("amount", fraudCase.getAmount());
        alert.put("currency", fraudCase.getCurrency());
        alert.put("verdict", fraudCase.getFinalVerdict().name());
        alert.put("mlScore", fraudCase.getMlScore());
        alert.put("createdAt", fraudCase.getCreatedAt() != null ? fraudCase.getCreatedAt().toString() : null);

        try {
            String payload = objectMapper.writeValueAsString(alert);
            CompletableFuture<SendResult<String, String>> future =
                    kafkaTemplate.send(fraudAlertsTopic, fraudCase.getTransactionId(), payload);

            future.whenComplete((result, ex) -> {
                if (ex != null) {
                    log.error("Failed to publish fraud alert for transaction {}",
                            fraudCase.getTransactionId(), ex);
                } else {
                    log.info("Published fraud alert for transaction {} to topic {} partition {} offset {}",
                            fraudCase.getTransactionId(),
                            result.getRecordMetadata().topic(),
                            result.getRecordMetadata().partition(),
                            result.getRecordMetadata().offset());
                }
            });
        } catch (JsonProcessingException e) {
            log.error("Could not serialize fraud alert for transaction {}", fraudCase.getTransactionId(), e);
        }
    }
}
