-- Fix unit C-205 (unit_id 11). The Nov bill 5981 was fully covered by advance credit (total 0),
-- but the Cashfree webhook "unit allocation" ignored credit_applied and put the 13-12-2026
-- payment 234 (2121, meant for December) on it. Dec bill 6574 was then regenerated without the
-- payment and charged 21 "late" interest on it (Nov "paid" 13-12, after its 30-11 due date).
-- This moves payment 234 to Dec, removes the 21 interest and the "Less: Receipt 2121" line:
-- Dec = charges 2721 - advance credit 600 = 2121, paid 2121, payable 0.
--
-- Guarded: changes nothing unless the rows still look EXACTLY like the diagnosis.
-- The last SELECT (read-only) lists other units where a bill holds more paid than its total.
-- Run (production server, project root):
--   docker exec -e MYSQL_PWD='...' -i society-mysql mysql -u society_app society_management < backend/src/main/resources/db/fix_unit_c205_payment_to_dec_bill.sql
START TRANSACTION;
SET @ok := (
  SELECT COUNT(*) = 1 FROM maintenance_bills d
  JOIN maintenance_bills n ON n.bill_id = 5981
  JOIN maintenance_payments p ON p.payment_id = 234
  WHERE d.bill_id = 6574 AND d.unit_id = 11 AND n.unit_id = 11
    AND d.amount = 2721 AND d.credit_applied = 600 AND d.principal_arrears = 0
    AND d.interest_arrears = 21 AND d.new_interest = 21 AND d.last_receipt_amount = 2121
    AND d.total_amount = 2142 AND d.paid_amount = 0 AND d.balance_amount = 2142 AND d.status = 'UNPAID'
    AND COALESCE(d.adjustment, 0) = 0
    AND n.total_amount = 0 AND n.paid_amount = 2121 AND n.balance_amount = 0 AND n.carried_into_bill_id IS NULL
    AND p.bill_id = 5981 AND p.amount = 2121 AND p.status = 'SUCCESS'
) AND NOT EXISTS (SELECT 1 FROM maintenance_payments WHERE bill_id IN (5981, 6574) AND payment_id <> 234);
SELECT @ok AS guard_ok_must_be_1;

INSERT INTO maintenance_ledger (bill_id, unit_id, payment_id, entry_type, amount, balance_before, balance_after,
                                source, reference, performed_by, performed_on, reason)
SELECT 6574, 11, 234, 'ACCOUNTANT_CORRECTION', -21, 2142, 2121, 'ADMIN', 'SQL_FIX', 'ADMIN', NOW(),
       'Removed 21 interest: Nov bill was fully covered by advance credit, nothing was paid late'
FROM DUAL WHERE @ok = 1;
INSERT INTO maintenance_ledger (bill_id, unit_id, payment_id, entry_type, amount, balance_before, balance_after,
                                source, reference, performed_by, performed_on, reason)
SELECT 6574, 11, 234, 'PAYMENT_APPLIED', 2121, 2121, 0, 'ADMIN', 'SQL_FIX', 'ADMIN', NOW(),
       'Cashfree payment 13-12-2026 moved from Nov bill #5981 (total 0, covered by advance credit)'
FROM DUAL WHERE @ok = 1;

UPDATE maintenance_payments SET bill_id = 6574 WHERE payment_id = 234 AND @ok = 1;
UPDATE maintenance_bills
SET interest_arrears = 0, interest_on_arrears = 0, new_interest = 0, last_receipt_amount = 0,
    total_amount = 2121, paid_amount = 2121, balance_amount = 0, status = 'PAID'
WHERE bill_id = 6574 AND @ok = 1;
UPDATE maintenance_bills SET paid_amount = 0, balance_amount = 0, status = 'PAID'
WHERE bill_id = 5981 AND @ok = 1;

SELECT bill_id, bill_month, status, amount, credit_applied, interest_arrears, last_receipt_amount,
       total_amount, paid_amount, balance_amount
FROM maintenance_bills WHERE unit_id = 11 ORDER BY bill_year, bill_month;
SELECT payment_id, bill_id, amount, payment_date, status FROM maintenance_payments WHERE unit_id = 11;
COMMIT;

-- Read-only: other units with the same problem (a bill holding more paid than its total)
SELECT u.unit_number, b.bill_id, b.bill_month, b.bill_year, b.status, b.total_amount, b.credit_applied, b.paid_amount
FROM maintenance_bills b JOIN units u ON u.unit_id = b.unit_id
WHERE b.paid_amount > b.total_amount
ORDER BY u.unit_number, b.bill_year, b.bill_month;
