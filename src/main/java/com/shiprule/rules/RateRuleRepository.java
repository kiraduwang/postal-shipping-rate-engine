package com.shiprule.rules;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface RateRuleRepository extends JpaRepository<RateRule, Long> {

    List<RateRule> findAllByOrderByServiceCodeAsc();

    Optional<RateRule> findByServiceCode(String serviceCode);
}
