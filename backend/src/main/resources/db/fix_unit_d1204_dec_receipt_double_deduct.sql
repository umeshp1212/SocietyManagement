-- Fix unit D-1204, Dec 2026 bill: the Nov receipt 3350 is deducted twice.
-- The bill total 13099 is already net of the receipt ("Less: Receipt 3350"), and the same 3350 is
-- also a payment row on this Dec bill (Paid 3350), so payable shows 9749 instead of the
-- accountant's 13099.
-- Fix (same as the Accountant bill upload row D-1204,16449,13597,102): add the 3350 back into
-- the bill's principal and total, so total 16449 - paid 3350 = payable 13099.
--
-- Guarded: changes nothing unless the Dec bill still has EXACTLY the figures below
-- (total 13099, paid 3350, balance 9749, principal 10247, interest 102, adjustment 0, no later bill).
-- guard_ok_must_be_1 = 0 means nothing was changed: send the output of the first SELECT.
-- Run (production server, project root):
--   docker exec -e MYSQL_PWD='...' -i society-mysql mysql -u society_app society_management < backend/src/main/resources/db/fix_unit_d1204_dec_receipt_double_deduct.sql
SET @u := (SELECT unit_id FROM units WHERE REPLACE(REPLACE(unit_number,'-',''),' ','') = 'D1204' LIMIT 1);
SET @b := (SELECT bill_id FROM maintenance_bills WHERE unit_id = @u AND bill_month = 12 AND bill_year = 2026);

-- Before
SELECT @u AS unit_id, bill_id, bill_month, bill_year, status, amount, principal_arrears, interest_arrears,
       new_interest, last_receipt_amount, adjustment, total_amount, paid_amount, balance_amount
FROM maintenance_bills WHERE unit_id = @u ORDER BY bill_year, bill_month;
SELECT payment_id, bill_id, amount, applied_amount, payment_date, status FROM maintenance_payments
WHERE unit_id = @u ORDER BY payment_id;

START TRANSACTION;
SET @ok := (
  SELECT COUNT(*) = 1 FROM maintenance_bills
  WHERE bill_id = @b AND unit_id = @u
    AND total_amount = 13099 AND paid_amount = 3350 AND balance_amount = 9749
    AND principal_arrears = 10247 AND interest_arrears = 102
    AND COALESCE(adjustment, 0) = 0 AND carried_into_bill_id IS NULL
    AND status IN ('PARTIALLY_PAID', 'OVERDUE')
) AND NOT EXISTS (
  SELECT 1 FROM maintenance_bills WHERE unit_id = @u AND (bill_year > 2026 OR (bill_year = 2026 AND bill_month > 12))
);
SELECT @ok AS guard_ok_must_be_1;

INSERT INTO maintenance_ledger (bill_id, unit_id, entry_type, amount, balance_before, balance_after,
                                source, reference, performed_by, performed_on, reason)
SELECT @b, @u, 'ACCOUNTANT_CORRECTION', 3350, 9749, 13099, 'ADMIN', 'SQL_FIX', 'ADMIN', NOW(),
       'Nov receipt 3350 was deducted twice (Less: Receipt and paid on Dec bill) | total 13099 -> 16449, principal 10247 -> 13597, interest 102 -> 102, adjustment 0 -> 0'
FROM DUAL WHERE @ok = 1;

UPDATE maintenance_bills
SET principal_arrears = 13597, previous_arrears = 13597,
    total_amount = 16449, balance_amount = 13099, status = 'PARTIALLY_PAID'
WHERE bill_id = @b AND @ok = 1;

-- After: expect total 16449, paid 3350, balance 13099
SELECT bill_id, status, principal_arrears, interest_arrears, total_amount, paid_amount, balance_amount
FROM maintenance_bills WHERE bill_id = @b;
COMMIT;
