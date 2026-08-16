package com.jackswn.fraud.dto;

import com.jackswn.fraud.domain.FraudCase;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScoringResponse {

    private UUID caseId;
    private String transactionId;
    private String accountId;
    private BigDecimal amount;
    private String currency;
    private List<String> rulesTriggered;
    private Double mlScore;
    private FraudCase.Verdict finalVerdict;
    private Instant createdAt;
}
