package com.jackswn.fraud.repository;

import com.jackswn.fraud.domain.BlacklistedMerchant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface BlacklistedMerchantRepository extends JpaRepository<BlacklistedMerchant, Long> {
    Optional<BlacklistedMerchant> findByMerchantId(String merchantId);
    boolean existsByMerchantId(String merchantId);
}
