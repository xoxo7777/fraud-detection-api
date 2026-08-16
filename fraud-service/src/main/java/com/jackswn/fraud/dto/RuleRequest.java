package com.jackswn.fraud.dto;

import com.jackswn.fraud.domain.FraudRule;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RuleRequest {

    @NotBlank(message = "name is required")
    private String name;

    private String description;

    private BigDecimal threshold;

    @Builder.Default
    private boolean enabled = true;

    @NotNull(message = "ruleType is required")
    private FraudRule.RuleType ruleType;
}
