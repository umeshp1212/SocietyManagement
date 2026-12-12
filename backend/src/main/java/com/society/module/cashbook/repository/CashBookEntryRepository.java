package com.society.module.cashbook.repository;

import com.society.module.cashbook.entity.CashBookEntry;
import com.society.module.cashbook.entity.CashBookEntryType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface CashBookEntryRepository extends JpaRepository<CashBookEntry, Long> {

    /** Paged, filtered list (newest first). Null params are ignored. */
    @Query("SELECT e FROM CashBookEntry e WHERE "
            + "(:type IS NULL OR e.entryType = :type) AND "
            + "(:status IS NULL OR e.status = :status) AND "
            + "(:startDate IS NULL OR e.entryDate >= :startDate) AND "
            + "(:endDate IS NULL OR e.entryDate <= :endDate) AND "
            + "(:search IS NULL OR LOWER(e.entryNumber) LIKE :search "
            + "   OR LOWER(COALESCE(e.description, '')) LIKE :search "
            + "   OR LOWER(COALESCE(e.payeeName, '')) LIKE :search "
            + "   OR LOWER(COALESCE(e.billNumber, '')) LIKE :search "
            + "   OR LOWER(COALESCE(e.referenceNumber, '')) LIKE :search) "
            + "ORDER BY e.entryDate DESC, e.entryId DESC")
    Page<CashBookEntry> findWithFilters(@Param("type") CashBookEntryType type,
                                        @Param("status") CashBookEntry.Status status,
                                        @Param("startDate") LocalDate startDate,
                                        @Param("endDate") LocalDate endDate,
                                        @Param("search") String search,
                                        Pageable pageable);

    /** Every entry with the given status in book order (date, then id). */
    List<CashBookEntry> findByStatusOrderByEntryDateAscEntryIdAsc(CashBookEntry.Status status);

    List<CashBookEntry> findByStatusAndEntryDateBetweenOrderByEntryDateAscEntryIdAsc(
            CashBookEntry.Status status, LocalDate start, LocalDate end);

    Optional<CashBookEntry> findFirstByEntryTypeAndStatus(CashBookEntryType type, CashBookEntry.Status status);

    /** Highest sequence number already used in a financial year (self-heals a stale counter). */
    @Query(value = "SELECT COALESCE(MAX(CAST(SUBSTRING_INDEX(entry_number, '/', -1) AS UNSIGNED)), 0) "
            + "FROM cash_book_entries WHERE financial_year = :fy", nativeQuery = true)
    int findMaxSequenceNumberByFinancialYear(@Param("fy") String financialYear);
}
