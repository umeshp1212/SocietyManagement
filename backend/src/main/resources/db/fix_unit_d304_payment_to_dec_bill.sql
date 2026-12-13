-- Fix unit D-304: Cashfree payment 217 (16449) was applied to the Nov bill (6057) BEFORE the
-- carry-forward migration closed Nov. The Dec bill (6224) already counts Nov in its arrears
-- (16449 principal + 341 interest), so Dec still asks for that 16449.
-- This moves payment 217 onto the Dec bill: Dec paid 2667 -> 19116, payable 17073 -> 624.
--
-- Guarded: it changes nothing unless the rows still look EXACTLY like the diagnosis output.
-- Run (production server, project root):
--   docker exec -e MYSQL_PWD=root -i society-mysql mysql -u root society_management < backend/src/main/resources/db/fix_unit_d304_payment_to_dec_bill.sql

START TRANSACTION;

-- Guard: all must be 1 for the updates below to apply.
SET @ok := (
  SELECT COUNT(*) = 1 FROM maintenance_bills n
  JOIN maintenance_bills o ON o.bill_id = 6057
  JOIN maintenance_payments p ON p.payment_id = 217
  WHERE n.bill_id = 6224 AND n.unit_id = 98 AND o.unit_id = 98
    AND n.paid_amount = 2667 AND n.balance_amount = 17073 AND n.status = 'PARTIALLY_PAID'
    AND o.paid_amount = 16449 AND o.status = 'CARRIED_FORWARD' AND o.carried_into_bill_id = 6224
    AND p.bill_id = 6057 AND p.amount = 16449
);
SELECT @ok AS guard_ok_must_be_1;

-- Ledger on Dec (before the balance changes)
INSERT INTO maintenance_ledger (bill_id, unit_id, entry_type, amount, balance_before, balance_after,
                                source, performed_by, performed_on, reason)
SELECT 6224, 98, 'PAYMENT_APPLIED', 16449, 17073, 624, 'ADMIN', 'ADMIN', NOW(),
       'Cashfree payment RCP-202612-00035 moved from Nov bill #6057 (already carried in Dec arrears)'
FROM DUAL WHERE @ok = 1;

-- Payment 217 now belongs to the Dec bill
UPDATE maintenance_payments SET bill_id = 6224 WHERE payment_id = 217 AND @ok = 1;

-- Dec: paid 19116, payable 624
UPDATE maintenance_bills
SET paid_amount = 19116, balance_amount = 624, status = 'PARTIALLY_PAID'
WHERE bill_id = 6224 AND @ok = 1;

-- Nov: stays CARRIED_FORWARD with balance 0; payment taken off it, whole bill carried into Dec
UPDATE maintenance_bills
SET paid_amount = 0, carried_forward_amount = total_amount
WHERE bill_id = 6057 AND @ok = 1;

-- Check the result, then COMMIT (or ROLLBACK if anything looks wrong)
SELECT bill_id, status, total_amount, paid_amount, balance_amount, carried_forward_amount
FROM maintenance_bills WHERE unit_id = 98 ORDER BY bill_year, bill_month;
SELECT payment_id, bill_id, amount, status FROM maintenance_payments WHERE unit_id = 98 ORDER BY payment_id;

COMMIT;
