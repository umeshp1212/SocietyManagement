package com.society.module.owner.repository;

import com.society.enums.OwnerStatus;
import com.society.module.owner.entity.Owner;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface OwnerRepository extends JpaRepository<Owner, Long> {

    // NOTE: Recipient resolution for the Owner Email feature relies on two entry points
    // exposed by this repository:
    //  - ALL scope: findByStatusOrderByFullNameAsc(OwnerStatus.ACTIVE) resolves the active-owner set
    //    (same query already used by OwnerService.getActiveOwnersList()).
    //  - SELECTED scope: findAllById(Iterable<Long>) resolves owners by id
    //    (inherited from CrudRepository/JpaRepository; no explicit declaration needed).

    Page<Owner> findByStatus(OwnerStatus status, Pageable pageable);

    // Only owners who currently own at least one unit (have entries in unit_owners table)
    @Query("SELECT DISTINCT o FROM Owner o JOIN UnitOwner uo ON uo.owner.ownerId = o.ownerId WHERE o.status = :status AND " +
           "(LOWER(o.fullName) LIKE LOWER(CONCAT('%', :search, '%')) OR " +
           "o.contactNumber LIKE CONCAT('%', :search, '%') OR " +
           "LOWER(uo.unit.unitNumber) LIKE LOWER(CONCAT('%', :search, '%')) OR " +
           "LOWER(o.email) LIKE LOWER(CONCAT('%', :search, '%')))")
    Page<Owner> searchOwnersWithUnits(@Param("status") OwnerStatus status,
                                      @Param("search") String search,
                                      Pageable pageable);

    @Query("SELECT DISTINCT o FROM Owner o JOIN UnitOwner uo ON uo.owner.ownerId = o.ownerId WHERE " +
           "LOWER(o.fullName) LIKE LOWER(CONCAT('%', :search, '%')) OR " +
           "o.contactNumber LIKE CONCAT('%', :search, '%') OR " +
           "LOWER(uo.unit.unitNumber) LIKE LOWER(CONCAT('%', :search, '%')) OR " +
           "LOWER(o.email) LIKE LOWER(CONCAT('%', :search, '%'))")
    Page<Owner> searchAllOwnersWithUnits(@Param("search") String search, Pageable pageable);

    @Query("SELECT o FROM Owner o WHERE " +
           "LOWER(o.fullName) LIKE LOWER(CONCAT('%', :search, '%')) OR " +
           "o.contactNumber LIKE CONCAT('%', :search, '%') OR " +
           "LOWER(o.email) LIKE LOWER(CONCAT('%', :search, '%'))")
    Page<Owner> searchAllOwners(@Param("search") String search, Pageable pageable);

    List<Owner> findByStatusOrderByFullNameAsc(OwnerStatus status);

    boolean existsByContactNumber(String contactNumber);

    @Query("SELECT o FROM Owner o WHERE o.contactNumber = :phone OR o.alternateNumber = :phone")
    List<Owner> findByContactNumberOrAlternateNumber(@Param("phone") String phone);
}
