-- Fix unit C-703, December 2026 bill, to match the accountant's bill:
--   Net Charges 2983 | Previous Balance (Principal 14445 + Interest 231) = 14676 |
--   Add: Interest 144 | Gross Total / Payable 17803 | no "Less: Receipt" line.
-- The 11547 suspense receipt (09-08-2026) is already deducted on the November bill, so December
-- must not show it again (last_receipt_amount = 0).
-- An earlier accountant upload set this bill to total 29350 (P 25992, I 375); this overwrites it.
--
-- Guarded: changes nothing unless the Dec bill is unpaid, still the latest bill, charges 2983.
-- Run (production server, project root):
--   docker exec -e MYSQL_PWD=root -i society-mysql mysql -u root society_management -t < backend/src/main/resources/db/fix_unit_c703_dec_accountant.sql

START TRANSACTION;

SET @u := (SELECT unit_id FROM units WHERE REPLACE(REPLACE(unit_number,'-',''),' ','') = 'C703' LIMIT 1);
SET @b := (SELECT bill_id FROM maintenance_bills WHERE unit_id = @u AND bill_month = 12 AND bill_year = 2026);

-- Before
SELECT bill_id, bill_month, status, amount, principal_arrears, interest_arrears, new_interest,
       last_receipt_amount, adjustment, credit_applied, late_fee, total_amount, paid_amount, balance_amount
FROM maintenance_bills WHERE unit_id = @u ORDER BY bill_year, bill_month;

SET @ok := (
  SELECT COUNT(*) = 1 FROM maintenance_bills
  WHERE bill_id = @b AND paid_amount = 0 AND amount = 2983
    AND carried_into_bill_id IS NULL AND status <> 'CARRIED_FORWARD'
    AND IFNULL(credit_applied, 0) = 0 AND IFNULL(late_fee, 0) = 0
    AND NOT EXISTS (SELECT 1 FROM maintenance_bills l WHERE l.unit_id = @u
                    AND (l.bill_year > 2026 OR (l.bill_year = 2026 AND l.bill_month > 12)))
);
SELECT @u AS unit_id, @b AS dec_bill_id, @ok AS guard_ok_must_be_1;

SET @before := (SELECT balance_amount FROM maintenance_bills WHERE bill_id = @b);

INSERT INTO maintenance_ledger (bill_id, unit_id, entry_type, amount, balance_before, balance_after,
                                source, performed_by, performed_on, reference, reason)
SELECT @b, @u, 'ACCOUNTANT_CORRECTION', 17803 - @before, @before, 17803, 'ADMIN', 'ADMIN', NOW(),
       'SQL_FIX', 'C-703 Dec 2026 set to accountant bill: P 14445, I 231 + 144, payable 17803; receipt 11547 already on Nov'
FROM DUAL WHERE @ok = 1;

UPDATE maintenance_bills
SET principal_arrears = 14445, previous_arrears = 14445,
    interest_arrears = 375, interest_on_arrears = 375, new_interest = 144,
    last_receipt_amount = 0, adjustment = 0,
    total_amount = 17803, balance_amount = 17803,
    status = IF(status = 'OVERDUE', 'OVERDUE', 'UNPAID')
WHERE bill_id = @b AND @ok = 1;

-- After: Dec should be P 14445, I 375 (new 144), receipt 0, total 17803, balance 17803
SELECT bill_id, bill_month, status, amount, principal_arrears, interest_arrears, new_interest,
       last_receipt_amount, adjustment, total_amount, paid_amount, balance_amount
FROM maintenance_bills WHERE unit_id = @u ORDER BY bill_year, bill_month;

COMMIT;
