package com.jackswn.fraud.service;

import com.jackswn.fraud.domain.FraudRule;
import com.jackswn.fraud.dto.ScoringRequest;
import com.jackswn.fraud.repository.BlacklistedMerchantRepository;
import com.jackswn.fraud.repository.FraudRuleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class RuleEngineService {

    private final FraudRuleRepository ruleRepository;
    private final BlacklistedMerchantRepository blacklistRepository;
    private final StringRedisTemplate redisTemplate;

    private static final String VELOCITY_KEY_PREFIX = "velocity:";
    private static final int VELOCITY_WINDOW_SECONDS = 60;
    private static final int VELOCITY_THRESHOLD = 5;

    /**
     * Evaluates all active rules against the transaction.
     * Returns a list of triggered rule names.
     */
    public List<String> evaluate(ScoringRequest request) {
        List<String> triggered = new ArrayList<>();

        List<FraudRule> activeRules = ruleRepository.findByEnabledTrue();
        for (FraudRule rule : activeRules) {
            switch (rule.getRuleType()) {
                case AMOUNT -> {
                    if (evaluateAmountRule(request.getAmount(), rule.getThreshold())) {
                        log.debug("AMOUNT rule '{}' triggered for transaction {}",
                                rule.getName(), request.getTransactionId());
                        triggered.add(rule.getName());
                    }
                }
                case VELOCITY -> {
                    if (evaluateVelocityRule(request.getAccountId())) {
                        log.debug("VELOCITY rule '{}' triggered for account {}",
                                rule.getName(), request.getAccountId());
                        triggered.add(rule.getName());
                    }
                }
                case BLACKLIST -> {
                    if (evaluateBlacklistRule(request.getMerchantId())) {
                        log.debug("BLACKLIST rule '{}' triggered for merchant {}",
                                rule.getName(), request.getMerchantId());
                        triggered.add(rule.getName());
                    }
                }
            }
        }

        // Increment velocity counter regardless of rule outcome
        incrementVelocityCounter(request.getAccountId());

        return triggered;
    }

    private boolean evaluateAmountRule(BigDecimal amount, BigDecimal threshold) {
        if (threshold == null) return false;
        return amount.compareTo(threshold) > 0;
    }

    private boolean evaluateVelocityRule(String accountId) {
        String key = VELOCITY_KEY_PREFIX + accountId;
        String countStr = redisTemplate.opsForValue().get(key);
        if (countStr == null) return false;
        int count = Integer.parseInt(countStr);
        return count > VELOCITY_THRESHOLD;
    }

    private void incrementVelocityCounter(String accountId) {
        String key = VELOCITY_KEY_PREFIX + accountId;
        Long newCount = redisTemplate.opsForValue().increment(key);
        if (newCount != null && newCount == 1) {
            // Key just created — set expiry
            redisTemplate.expire(key, Duration.ofSeconds(VELOCITY_WINDOW_SECONDS));
        }
    }

    private boolean evaluateBlacklistRule(String merchantId) {
        if (merchantId == null || merchantId.isBlank()) return false;
        return blacklistRepository.existsByMerchantId(merchantId);
    }
}
