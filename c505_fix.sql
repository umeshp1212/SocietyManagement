-- C-505 December 2026: match accountant payable 2214 (portal 2248).
-- Takes October's interest refund (34) off the Dec bill and voids the 39 interest-refund credit (id 38)
-- so it is not applied again in January.
-- BACKUP FIRST: docker exec -e MYSQL_PWD=root society-mysql mysqldump -u root society_management > backup_before_c505.sql
-- Not tested locally (the data exists only on production). Guards in WHERE make it a no-op if values differ.

START TRANSACTION;

-- Dec bill 6155: principal 6262 -> 6228, total 9076 -> 9042, balance 2248 -> 2214 (paid 6828 unchanged)
UPDATE maintenance_bills
SET principal_arrears = 6228,
    previous_arrears  = 6228,
    total_amount      = 9042,
    balance_amount    = 2214
WHERE bill_id = 6155
  AND principal_arrears = 6262
  AND total_amount = 9076
  AND balance_amount = 2248
  AND status = 'PARTIALLY_PAID';

-- Void the unused 39 interest-refund credit
UPDATE unit_advance_credits
SET status = 'REVERSED',
    balance_amount = 0,
    remarks = CONCAT(IFNULL(remarks, ''), ' [Voided: Oct interest 34 deducted on Dec bill to match accountant, 5 excess dropped]')
WHERE advance_credit_id = 38
  AND status = 'AVAILABLE'
  AND balance_amount = 39
  AND applied_amount = 0;

-- Verify: expect 1 row each (balance 2214; credit REVERSED/0)
SELECT bill_id, principal_arrears, interest_arrears, total_amount, paid_amount, balance_amount, status
FROM maintenance_bills WHERE bill_id = 6155;
SELECT advance_credit_id, status, balance_amount FROM unit_advance_credits WHERE advance_credit_id = 38;

-- If both look right: COMMIT;  otherwise: ROLLBACK;
