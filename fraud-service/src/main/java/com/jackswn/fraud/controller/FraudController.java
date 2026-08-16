package com.jackswn.fraud.controller;

import com.jackswn.fraud.domain.BlacklistedMerchant;
import com.jackswn.fraud.domain.FraudRule;
import com.jackswn.fraud.dto.BlacklistRequest;
import com.jackswn.fraud.dto.RuleRequest;
import com.jackswn.fraud.dto.ScoringRequest;
import com.jackswn.fraud.dto.ScoringResponse;
import com.jackswn.fraud.repository.BlacklistedMerchantRepository;
import com.jackswn.fraud.repository.FraudRuleRepository;
import com.jackswn.fraud.service.FraudScoringService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@RestController
@RequestMapping("/api/v1/fraud")
@RequiredArgsConstructor
public class FraudController {

    private final FraudScoringService fraudScoringService;
    private final FraudRuleRepository ruleRepository;
    private final BlacklistedMerchantRepository blacklistRepository;

    /**
     * Synchronous fraud scoring endpoint.
     */
    @PostMapping("/score")
    public ResponseEntity<ScoringResponse> score(@Valid @RequestBody ScoringRequest request) {
        log.info("POST /api/v1/fraud/score for transaction {}", request.getTransactionId());
        ScoringResponse response = fraudScoringService.score(request);
        return ResponseEntity.ok(response);
    }

    /**
     * Retrieve a fraud case by transaction ID.
     */
    @GetMapping("/cases/{transactionId}")
    public ResponseEntity<ScoringResponse> getCaseByTransactionId(@PathVariable String transactionId) {
        return fraudScoringService.findByTransactionId(transactionId)
                .map(ResponseEntity::ok)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "No fraud case found for transactionId: " + transactionId
                ));
    }

    /**
     * Add a new fraud detection rule.
     */
    @PostMapping("/rules")
    public ResponseEntity<FraudRule> addRule(@Valid @RequestBody RuleRequest request) {
        FraudRule rule = FraudRule.builder()
                .name(request.getName())
                .description(request.getDescription())
                .threshold(request.getThreshold())
                .enabled(request.isEnabled())
                .ruleType(request.getRuleType())
                .build();
        FraudRule saved = ruleRepository.save(rule);
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    /**
     * Disable (soft-delete) a fraud rule.
     */
    @DeleteMapping("/rules/{id}")
    public ResponseEntity<Void> disableRule(@PathVariable Long id) {
        FraudRule rule = ruleRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Rule not found: " + id));
        rule.setEnabled(false);
        ruleRepository.save(rule);
        return ResponseEntity.noContent().build();
    }

    /**
     * Add a merchant to the blacklist.
     */
    @PostMapping("/blacklist")
    public ResponseEntity<BlacklistedMerchant> blacklistMerchant(@Valid @RequestBody BlacklistRequest request) {
        if (blacklistRepository.existsByMerchantId(request.getMerchantId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Merchant already blacklisted: " + request.getMerchantId());
        }
        BlacklistedMerchant merchant = BlacklistedMerchant.builder()
                .merchantId(request.getMerchantId())
                .reason(request.getReason())
                .build();
        BlacklistedMerchant saved = blacklistRepository.save(merchant);
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }
}
