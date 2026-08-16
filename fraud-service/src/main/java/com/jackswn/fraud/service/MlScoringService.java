package com.jackswn.fraud.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.jackswn.fraud.dto.ScoringRequest;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class MlScoringService {

    private final RestTemplate restTemplate;

    @Value("${ml-service.url:http://ml-service:5000}")
    private String mlServiceUrl;

    /**
     * Calls the Python ML service to get a fraud probability score.
     * Falls back to a rule-based heuristic if the ML service is unavailable.
     */
    @CircuitBreaker(name = "ml-service", fallbackMethod = "fallbackScore")
    public MlScoreResult score(ScoringRequest request) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("transactionId", request.getTransactionId());
        payload.put("accountId", request.getAccountId());
        payload.put("amount", request.getAmount());
        payload.put("currency", request.getCurrency());
        payload.put("merchantId", request.getMerchantId());
        payload.put("hour", request.getHour());

        ResponseEntity<MlScoreResponse> response = restTemplate.postForEntity(
                mlServiceUrl + "/score",
                payload,
                MlScoreResponse.class
        );

        MlScoreResponse body = response.getBody();
        if (body == null) {
            throw new IllegalStateException("Empty response from ML service");
        }

        log.info("ML score for transaction {}: {} ({})", request.getTransactionId(), body.getScore(), body.getRiskLevel());
        return new MlScoreResult(body.getScore(), body.getRiskLevel(), false);
    }

    /**
     * Fallback: simple heuristic when ML service is down.
     * Scores based purely on amount tiers.
     */
    public MlScoreResult fallbackScore(ScoringRequest request, Throwable ex) {
        log.warn("ML service unavailable ({}). Using heuristic fallback for transaction {}",
                ex.getMessage(), request.getTransactionId());

        double score;
        String riskLevel;
        BigDecimal amount = request.getAmount();

        if (amount.compareTo(BigDecimal.valueOf(10_000)) > 0) {
            score = 0.85;
            riskLevel = "HIGH";
        } else if (amount.compareTo(BigDecimal.valueOf(1_000)) > 0) {
            score = 0.45;
            riskLevel = "MEDIUM";
        } else {
            score = 0.15;
            riskLevel = "LOW";
        }

        return new MlScoreResult(score, riskLevel, true);
    }

    @Data
    public static class MlScoreResult {
        private final double score;
        private final String riskLevel;
        private final boolean isFallback;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class MlScoreResponse {
        private double score;
        private String riskLevel;
    }
}
