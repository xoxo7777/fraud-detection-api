package com.jackswn.fraud.service;

import com.jackswn.fraud.domain.FraudCase;
import com.jackswn.fraud.domain.FraudRule;
import com.jackswn.fraud.dto.ScoringRequest;
import com.jackswn.fraud.dto.ScoringResponse;
import com.jackswn.fraud.kafka.FraudAlertProducer;
import com.jackswn.fraud.repository.BlacklistedMerchantRepository;
import com.jackswn.fraud.repository.FraudCaseRepository;
import com.jackswn.fraud.repository.FraudRuleRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FraudScoringServiceTest {

    // ---- Rule Engine dependencies ----
    @Mock private FraudRuleRepository ruleRepository;
    @Mock private BlacklistedMerchantRepository blacklistRepository;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOps;

    // ---- Scoring orchestrator dependencies ----
    @Mock private MlScoringService mlScoringService;
    @Mock private FraudCaseRepository fraudCaseRepository;
    @Mock private FraudAlertProducer fraudAlertProducer;

    private RuleEngineService ruleEngineService;
    private FraudScoringService fraudScoringService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        // Wire up Redis mock
        when(redisTemplate.opsForValue()).thenReturn(valueOps);

        ruleEngineService = new RuleEngineService(ruleRepository, blacklistRepository, redisTemplate);
        fraudScoringService = new FraudScoringService(
                ruleEngineService, mlScoringService, fraudCaseRepository, fraudAlertProducer, objectMapper);
    }

    // ============================================================
    // AMOUNT rule tests
    // ============================================================

    @Test
    @DisplayName("AMOUNT rule: triggers when transaction amount exceeds threshold")
    void amountRule_triggersWhenAboveThreshold() {
        FraudRule amountRule = FraudRule.builder()
                .id(1L).name("HIGH_AMOUNT").ruleType(FraudRule.RuleType.AMOUNT)
                .threshold(new BigDecimal("5000")).enabled(true).build();
        when(ruleRepository.findByEnabledTrue()).thenReturn(List.of(amountRule));
        when(blacklistRepository.existsByMerchantId(any())).thenReturn(false);
        when(valueOps.get(anyString())).thenReturn(null);

        ScoringRequest request = buildRequest("txn-001", "acc-1", new BigDecimal("10000"), "USD", "merch-1");
        List<String> triggered = ruleEngineService.evaluate(request);

        assertThat(triggered).contains("HIGH_AMOUNT");
    }

    @Test
    @DisplayName("AMOUNT rule: does not trigger when transaction amount is below threshold")
    void amountRule_doesNotTriggerWhenBelowThreshold() {
        FraudRule amountRule = FraudRule.builder()
                .id(1L).name("HIGH_AMOUNT").ruleType(FraudRule.RuleType.AMOUNT)
                .threshold(new BigDecimal("5000")).enabled(true).build();
        when(ruleRepository.findByEnabledTrue()).thenReturn(List.of(amountRule));
        when(blacklistRepository.existsByMerchantId(any())).thenReturn(false);
        when(valueOps.get(anyString())).thenReturn(null);

        ScoringRequest request = buildRequest("txn-002", "acc-1", new BigDecimal("100"), "USD", "merch-1");
        List<String> triggered = ruleEngineService.evaluate(request);

        assertThat(triggered).doesNotContain("HIGH_AMOUNT");
    }

    // ============================================================
    // VELOCITY rule tests
    // ============================================================

    @Test
    @DisplayName("VELOCITY rule: triggers when account has more than 5 transactions in window")
    void velocityRule_triggersWhenCountExceedsThreshold() {
        FraudRule velocityRule = FraudRule.builder()
                .id(2L).name("HIGH_VELOCITY").ruleType(FraudRule.RuleType.VELOCITY)
                .enabled(true).build();
        when(ruleRepository.findByEnabledTrue()).thenReturn(List.of(velocityRule));
        when(blacklistRepository.existsByMerchantId(any())).thenReturn(false);
        // Counter shows 6 prior transactions
        when(valueOps.get(contains("velocity:"))).thenReturn("6");

        ScoringRequest request = buildRequest("txn-003", "acc-rapid", new BigDecimal("50"), "USD", "merch-1");
        List<String> triggered = ruleEngineService.evaluate(request);

        assertThat(triggered).contains("HIGH_VELOCITY");
    }

    @Test
    @DisplayName("VELOCITY rule: does not trigger when count is within threshold")
    void velocityRule_doesNotTriggerWhenCountBelowThreshold() {
        FraudRule velocityRule = FraudRule.builder()
                .id(2L).name("HIGH_VELOCITY").ruleType(FraudRule.RuleType.VELOCITY)
                .enabled(true).build();
        when(ruleRepository.findByEnabledTrue()).thenReturn(List.of(velocityRule));
        when(blacklistRepository.existsByMerchantId(any())).thenReturn(false);
        when(valueOps.get(anyString())).thenReturn("2");

        ScoringRequest request = buildRequest("txn-004", "acc-normal", new BigDecimal("50"), "USD", "merch-1");
        List<String> triggered = ruleEngineService.evaluate(request);

        assertThat(triggered).doesNotContain("HIGH_VELOCITY");
    }

    // ============================================================
    // BLACKLIST rule tests
    // ============================================================

    @Test
    @DisplayName("BLACKLIST rule: triggers when merchant is blacklisted")
    void blacklistRule_triggersForBlacklistedMerchant() {
        FraudRule blacklistRule = FraudRule.builder()
                .id(3L).name("BLACKLIST_CHECK").ruleType(FraudRule.RuleType.BLACKLIST)
                .enabled(true).build();
        when(ruleRepository.findByEnabledTrue()).thenReturn(List.of(blacklistRule));
        when(blacklistRepository.existsByMerchantId("bad-merchant")).thenReturn(true);
        when(valueOps.get(anyString())).thenReturn(null);

        ScoringRequest request = buildRequest("txn-005", "acc-1", new BigDecimal("200"), "USD", "bad-merchant");
        List<String> triggered = ruleEngineService.evaluate(request);

        assertThat(triggered).contains("BLACKLIST_CHECK");
    }

    @Test
    @DisplayName("BLACKLIST rule: does not trigger for clean merchant")
    void blacklistRule_doesNotTriggerForCleanMerchant() {
        FraudRule blacklistRule = FraudRule.builder()
                .id(3L).name("BLACKLIST_CHECK").ruleType(FraudRule.RuleType.BLACKLIST)
                .enabled(true).build();
        when(ruleRepository.findByEnabledTrue()).thenReturn(List.of(blacklistRule));
        when(blacklistRepository.existsByMerchantId("clean-merchant")).thenReturn(false);
        when(valueOps.get(anyString())).thenReturn(null);

        ScoringRequest request = buildRequest("txn-006", "acc-1", new BigDecimal("200"), "USD", "clean-merchant");
        List<String> triggered = ruleEngineService.evaluate(request);

        assertThat(triggered).doesNotContain("BLACKLIST_CHECK");
    }

    // ============================================================
    // ML fallback tests
    // ============================================================

    @Test
    @DisplayName("ML fallback: returns APPROVED for low-amount transaction when ML is down")
    void mlFallback_lowAmountApproved() {
        MlScoringService realMl = new MlScoringService(null);
        ScoringRequest request = buildRequest("txn-007", "acc-1", new BigDecimal("50"), "USD", "merch-1");
        MlScoringService.MlScoreResult result = realMl.fallbackScore(request, new RuntimeException("ML down"));

        assertThat(result.isFallback()).isTrue();
        assertThat(result.getRiskLevel()).isEqualTo("LOW");
        assertThat(result.getScore()).isLessThan(0.45);
    }

    @Test
    @DisplayName("ML fallback: returns HIGH risk for large amount when ML is down")
    void mlFallback_highAmountFlagged() {
        MlScoringService realMl = new MlScoringService(null);
        ScoringRequest request = buildRequest("txn-008", "acc-1", new BigDecimal("50000"), "USD", "merch-1");
        MlScoringService.MlScoreResult result = realMl.fallbackScore(request, new RuntimeException("ML down"));

        assertThat(result.isFallback()).isTrue();
        assertThat(result.getRiskLevel()).isEqualTo("HIGH");
        assertThat(result.getScore()).isGreaterThanOrEqualTo(0.75);
    }

    // ============================================================
    // Verdict logic tests
    // ============================================================

    @Test
    @DisplayName("Verdict: BLOCKED when blacklist rule triggers")
    void verdict_blockedWhenBlacklistTriggered() {
        FraudRule blacklistRule = FraudRule.builder()
                .id(3L).name("BLACKLIST_CHECK").ruleType(FraudRule.RuleType.BLACKLIST)
                .enabled(true).build();
        when(ruleRepository.findByEnabledTrue()).thenReturn(List.of(blacklistRule));
        when(blacklistRepository.existsByMerchantId("bad-merchant")).thenReturn(true);
        when(valueOps.get(anyString())).thenReturn(null);

        when(mlScoringService.score(any())).thenReturn(
                new MlScoringService.MlScoreResult(0.2, "LOW", false));

        FraudCase saved = buildSavedCase("txn-009", FraudCase.Verdict.BLOCKED);
        when(fraudCaseRepository.save(any())).thenReturn(saved);

        ScoringRequest request = buildRequest("txn-009", "acc-1", new BigDecimal("200"), "USD", "bad-merchant");
        ScoringResponse response = fraudScoringService.score(request);

        assertThat(response.getFinalVerdict()).isEqualTo(FraudCase.Verdict.BLOCKED);
        verify(fraudAlertProducer).publishAlert(any());
    }

    @Test
    @DisplayName("Verdict: APPROVED when no rules trigger and ML score is low")
    void verdict_approvedWhenClean() {
        when(ruleRepository.findByEnabledTrue()).thenReturn(List.of());
        when(valueOps.get(anyString())).thenReturn(null);

        when(mlScoringService.score(any())).thenReturn(
                new MlScoringService.MlScoreResult(0.05, "LOW", false));

        FraudCase saved = buildSavedCase("txn-010", FraudCase.Verdict.APPROVED);
        when(fraudCaseRepository.save(any())).thenReturn(saved);

        ScoringRequest request = buildRequest("txn-010", "acc-1", new BigDecimal("50"), "USD", "clean-merch");
        ScoringResponse response = fraudScoringService.score(request);

        assertThat(response.getFinalVerdict()).isEqualTo(FraudCase.Verdict.APPROVED);
        verify(fraudAlertProducer, never()).publishAlert(any());
    }

    @Test
    @DisplayName("Verdict: FLAGGED when amount rule triggers but ML score is medium")
    void verdict_flaggedWhenAmountRuleAndMediumMlScore() {
        FraudRule amountRule = FraudRule.builder()
                .id(1L).name("HIGH_AMOUNT").ruleType(FraudRule.RuleType.AMOUNT)
                .threshold(new BigDecimal("1000")).enabled(true).build();
        when(ruleRepository.findByEnabledTrue()).thenReturn(List.of(amountRule));
        when(blacklistRepository.existsByMerchantId(any())).thenReturn(false);
        when(valueOps.get(anyString())).thenReturn(null);

        when(mlScoringService.score(any())).thenReturn(
                new MlScoringService.MlScoreResult(0.55, "MEDIUM", false));

        FraudCase saved = buildSavedCase("txn-011", FraudCase.Verdict.FLAGGED);
        when(fraudCaseRepository.save(any())).thenReturn(saved);

        ScoringRequest request = buildRequest("txn-011", "acc-1", new BigDecimal("5000"), "USD", "merch-1");
        ScoringResponse response = fraudScoringService.score(request);

        assertThat(response.getFinalVerdict()).isEqualTo(FraudCase.Verdict.FLAGGED);
        verify(fraudAlertProducer).publishAlert(any());
    }

    // ============================================================
    // Helpers
    // ============================================================

    private ScoringRequest buildRequest(String txnId, String accountId, BigDecimal amount,
                                         String currency, String merchantId) {
        return ScoringRequest.builder()
                .transactionId(txnId)
                .accountId(accountId)
                .amount(amount)
                .currency(currency)
                .merchantId(merchantId)
                .hour(14)
                .build();
    }

    private FraudCase buildSavedCase(String txnId, FraudCase.Verdict verdict) {
        return FraudCase.builder()
                .id(UUID.randomUUID())
                .transactionId(txnId)
                .accountId("acc-1")
                .amount(new BigDecimal("200"))
                .currency("USD")
                .rulesTriggered("[]")
                .mlScore(0.5)
                .finalVerdict(verdict)
                .build();
    }
}
