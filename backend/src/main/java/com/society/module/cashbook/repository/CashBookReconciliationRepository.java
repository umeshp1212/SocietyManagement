package com.society.module.cashbook.repository;

import com.society.module.cashbook.entity.CashBookReconciliation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface CashBookReconciliationRepository extends JpaRepository<CashBookReconciliation, Long> {

    List<CashBookReconciliation> findAllByOrderByReconDateDescReconciliationIdDesc();

    List<CashBookReconciliation> findByReconDateBetweenOrderByReconDateAscReconciliationIdAsc(
            LocalDate start, LocalDate end);

    Optional<CashBookReconciliation> findFirstByOrderByReconDateDescReconciliationIdDesc();
}
