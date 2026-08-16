package com.jackswn.fraud.repository;

import com.jackswn.fraud.domain.FraudRule;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface FraudRuleRepository extends JpaRepository<FraudRule, Long> {
    List<FraudRule> findByEnabledTrue();
    List<FraudRule> findByEnabledTrueAndRuleType(FraudRule.RuleType ruleType);
}
