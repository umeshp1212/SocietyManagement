-- Fix unit C-805 (unit_id 46): Nov bill 6014 was closed CARRIED_FORWARD with carried_into_bill_id NULL
-- (the "bill #null" bug). The offline payment 311 (2659, 20 Nov) found no open bill, so it was stored
-- as unit advance credit 45 (AVAILABLE 2659) and never reduced Dec bill 6349, which still shows 5318.
-- This links Nov -> Dec, moves payment 311 onto Dec and consumes the advance credit:
-- Dec payable 5318 -> 2659.
--
-- Guarded: changes nothing unless rows look EXACTLY like the diagnosis output.
-- Run (production server, project root), after verifying on a local copy:
--   docker exec -e MYSQL_PWD='...' -i society-mysql mysql -u society_app society_management < backend/src/main/resources/db/fix_unit_c805_payment_to_dec_bill.sql
START TRANSACTION;
SET @ok := (
  SELECT COUNT(*) = 1 FROM maintenance_bills d
  JOIN maintenance_bills n ON n.bill_id = 6014
  JOIN maintenance_payments p ON p.payment_id = 311
  JOIN unit_advance_credits c ON c.advance_credit_id = 45
  WHERE d.bill_id = 6349 AND d.unit_id = 46 AND n.unit_id = 46
    AND d.total_amount = 5318 AND d.paid_amount = 0 AND d.balance_amount = 5318 AND d.status = 'UNPAID'
    AND n.status = 'CARRIED_FORWARD' AND n.carried_into_bill_id IS NULL AND n.paid_amount = 0
    AND p.bill_id = 6014 AND p.amount = 2659 AND p.applied_amount = 0 AND p.status = 'VERIFIED'
    AND c.amount = 2659 AND c.applied_amount = 0 AND c.balance_amount = 2659 AND c.status = 'AVAILABLE'
);
SELECT @ok AS guard_ok_must_be_1;
INSERT INTO maintenance_ledger (bill_id, unit_id, entry_type, amount, balance_before, balance_after,
                                source, performed_by, performed_on, reason)
SELECT 6349, 46, 'PAYMENT_APPLIED', 2659, 5318, 2659, 'ADMIN', 'ADMIN', NOW(),
       'Offline payment 20 Nov moved from Nov bill #6014 (already carried in Dec arrears); advance credit 45 consumed'
FROM DUAL WHERE @ok = 1;
UPDATE maintenance_payments
SET bill_id = 6349, applied_amount = 2659,
    remarks = 'offline bank transfer [moved from Nov bill to Dec bill; carried in Dec arrears]'
WHERE payment_id = 311 AND @ok = 1;
UPDATE maintenance_bills
SET paid_amount = 2659, balance_amount = 2659, status = 'PARTIALLY_PAID'
WHERE bill_id = 6349 AND @ok = 1;
UPDATE maintenance_bills
SET carried_into_bill_id = 6349, carried_forward_amount = total_amount, balance_amount = 0
WHERE bill_id = 6014 AND @ok = 1;
UPDATE unit_advance_credits
SET applied_amount = 2659, balance_amount = 0, status = 'APPLIED'
WHERE advance_credit_id = 45 AND @ok = 1;
SELECT bill_id, status, total_amount, paid_amount, balance_amount, carried_into_bill_id, carried_forward_amount
FROM maintenance_bills WHERE unit_id = 46 ORDER BY bill_year, bill_month;
SELECT payment_id, bill_id, amount, applied_amount, status FROM maintenance_payments WHERE unit_id = 46 ORDER BY payment_id;
SELECT advance_credit_id, amount, applied_amount, balance_amount, status FROM unit_advance_credits WHERE unit_id = 46;
-- Check the result, then COMMIT (or ROLLBACK if anything looks wrong)
COMMIT;
