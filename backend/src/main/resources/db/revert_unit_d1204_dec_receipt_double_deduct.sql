-- Revert fix_unit_d1204_dec_receipt_double_deduct.sql on the D-1204 Dec 2026 bill (6665):
-- principal 13597 -> 10247, total 16449 -> 13099, balance back to total - paid.
-- Use ONLY if the bank statement decides it (see chat): then either reverse the duplicate payment
-- 339 in the admin portal (payable becomes 13099) or leave both payments (payable 9749).
--
-- Guarded: changes nothing unless bill 6665 still has the figures the fix script set.
-- Run (production server, project root):
--   docker exec -e MYSQL_PWD='...' -i society-mysql mysql -u society_app society_management < backend/src/main/resources/db/revert_unit_d1204_dec_receipt_double_deduct.sql
START TRANSACTION;
SET @ok := (
  SELECT COUNT(*) = 1 FROM maintenance_bills
  WHERE bill_id = 6665 AND total_amount = 16449 AND principal_arrears = 13597
    AND interest_arrears = 102 AND COALESCE(adjustment, 0) = 0 AND carried_into_bill_id IS NULL
);
SELECT @ok AS guard_ok_must_be_1;

INSERT INTO maintenance_ledger (bill_id, unit_id, entry_type, amount, balance_before, balance_after,
                                source, reference, performed_by, performed_on, reason)
SELECT bill_id, unit_id, 'ACCOUNTANT_CORRECTION', -3350, balance_amount, 13099 - paid_amount,
       'ADMIN', 'SQL_FIX', 'ADMIN', NOW(),
       'Revert D-1204 Dec receipt fix | total 16449 -> 13099, principal 13597 -> 10247'
FROM maintenance_bills WHERE bill_id = 6665 AND @ok = 1;

UPDATE maintenance_bills
SET principal_arrears = 10247, previous_arrears = 10247, total_amount = 13099,
    balance_amount = 13099 - paid_amount,
    status = CASE WHEN paid_amount > 0 THEN 'PARTIALLY_PAID' ELSE 'UNPAID' END
WHERE bill_id = 6665 AND @ok = 1;

SELECT bill_id, status, principal_arrears, interest_arrears, total_amount, paid_amount, balance_amount
FROM maintenance_bills WHERE bill_id = 6665;
SELECT payment_id, bill_id, amount, payment_date, status FROM maintenance_payments WHERE unit_id = 151 ORDER BY payment_id;
COMMIT;
