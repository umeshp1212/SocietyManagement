package com.society.module.cashbook.repository;

import com.society.module.cashbook.entity.CashBookSequence;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface CashBookSequenceRepository extends JpaRepository<CashBookSequence, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM CashBookSequence s WHERE s.financialYear = :fy")
    Optional<CashBookSequence> findByFinancialYearForUpdate(@Param("fy") String financialYear);
}
