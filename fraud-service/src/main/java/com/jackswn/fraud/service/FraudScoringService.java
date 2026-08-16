package com.jackswn.fraud.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jackswn.fraud.domain.FraudCase;
import com.jackswn.fraud.domain.FraudCase.Verdict;
import com.jackswn.fraud.dto.ScoringRequest;
import com.jackswn.fraud.dto.ScoringResponse;
import com.jackswn.fraud.kafka.FraudAlertProducer;
import com.jackswn.fraud.repository.FraudCaseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class FraudScoringService {

    private final RuleEngineService ruleEngineService;
    private final MlScoringService mlScoringService;
    private final FraudCaseRepository fraudCaseRepository;
    private final FraudAlertProducer fraudAlertProducer;
    private final ObjectMapper objectMapper;

    private static final double HIGH_RISK_THRESHOLD = 0.75;
    private static final double MEDIUM_RISK_THRESHOLD = 0.45;

    @Transactional
    public ScoringResponse score(ScoringRequest request) {
        log.info("Starting fraud scoring for transaction {}", request.getTransactionId());

        // 1. Evaluate rules
        List<String> triggeredRules = ruleEngineService.evaluate(request);
        log.info("Rules triggered for {}: {}", request.getTransactionId(), triggeredRules);

        // 2. Call ML service
        MlScoringService.MlScoreResult mlResult = mlScoringService.score(request);

        // 3. Determine final verdict
        Verdict verdict = computeVerdict(triggeredRules, mlResult);
        log.info("Verdict for transaction {}: {} (mlScore={}, rules={})",
                request.getTransactionId(), verdict, mlResult.getScore(), triggeredRules);

        // 4. Persist FraudCase
        String rulesJson = serializeRules(triggeredRules);
        FraudCase fraudCase = FraudCase.builder()
                .transactionId(request.getTransactionId())
                .accountId(request.getAccountId())
                .amount(request.getAmount())
                .currency(request.getCurrency())
                .rulesTriggered(rulesJson)
                .mlScore(mlResult.getScore())
                .finalVerdict(verdict)
                .build();

        fraudCase = fraudCaseRepository.save(fraudCase);

        // 5. Publish to Kafka if high-risk
        if (verdict == Verdict.BLOCKED || verdict == Verdict.FLAGGED) {
            fraudAlertProducer.publishAlert(fraudCase);
        }

        return buildResponse(fraudCase, triggeredRules);
    }

    public Optional<ScoringResponse> findByTransactionId(String transactionId) {
        return fraudCaseRepository.findByTransactionId(transactionId)
                .map(this::buildResponseFromEntity);
    }

    private Verdict computeVerdict(List<String> triggeredRules, MlScoringService.MlScoreResult mlResult) {
        boolean hasBlacklist = triggeredRules.stream()
                .anyMatch(r -> r.toLowerCase().contains("blacklist"));
        boolean hasHighAmount = triggeredRules.stream()
                .anyMatch(r -> r.toLowerCase().contains("amount"));
        boolean hasVelocity = triggeredRules.stream()
                .anyMatch(r -> r.toLowerCase().contains("velocity"));

        double mlScore = mlResult.getScore();

        // Immediate block: blacklisted merchant or extremely high ML score with rules
        if (hasBlacklist || (mlScore >= HIGH_RISK_THRESHOLD && !triggeredRules.isEmpty())) {
            return Verdict.BLOCKED;
        }

        // Flag: any rule triggered OR medium-high ML score
        if (!triggeredRules.isEmpty() || mlScore >= MEDIUM_RISK_THRESHOLD || hasVelocity || hasHighAmount) {
            return Verdict.FLAGGED;
        }

        return Verdict.APPROVED;
    }

    private String serializeRules(List<String> rules) {
        try {
            return objectMapper.writeValueAsString(rules);
        } catch (JsonProcessingException e) {
            log.warn("Could not serialize rules list", e);
            return "[]";
        }
    }

    private ScoringResponse buildResponse(FraudCase fraudCase, List<String> triggeredRules) {
        return ScoringResponse.builder()
                .caseId(fraudCase.getId())
                .transactionId(fraudCase.getTransactionId())
                .accountId(fraudCase.getAccountId())
                .amount(fraudCase.getAmount())
                .currency(fraudCase.getCurrency())
                .rulesTriggered(triggeredRules)
                .mlScore(fraudCase.getMlScore())
                .finalVerdict(fraudCase.getFinalVerdict())
                .createdAt(fraudCase.getCreatedAt())
                .build();
    }

    @SuppressWarnings("unchecked")
    private ScoringResponse buildResponseFromEntity(FraudCase fraudCase) {
        List<String> rules;
        try {
            rules = objectMapper.readValue(fraudCase.getRulesTriggered(), List.class);
        } catch (Exception e) {
            rules = List.of();
        }
        return buildResponse(fraudCase, rules);
    }
}
