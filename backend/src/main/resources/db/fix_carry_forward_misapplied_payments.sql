-- Fixes every unit like D-304 in one go: moves payments that were recorded on an earlier bill AFTER the
-- later bill was generated (and the migration then closed the earlier bill) onto the later bill that
-- really carries those dues. Same rule and safety checks as preview_carry_forward_misapplied_payments.sql
-- - run that FIRST and check section 1 is what you expect. Safe to run twice (moved payments no longer match).
--
-- Run (production server, project root):
--   docker exec -e MYSQL_PWD=root -i society-mysql mysql -u root society_management < backend/src/main/resources/db/fix_carry_forward_misapplied_payments.sql
--
-- Per affected bill: later bill paid += X, balance -= X; earlier bill paid -= X, carried_forward_amount += X
-- (stays CARRIED_FORWARD, balance 0); payment rows re-pointed (receipt numbers unchanged); ledger row written.

DROP TEMPORARY TABLE IF EXISTS tmp_move;
DROP TEMPORARY TABLE IF EXISTS tmp_move_sum;

CREATE TEMPORARY TABLE tmp_move AS
SELECT p.payment_id, p.amount, p.receipt_number, o.bill_id AS old_bill_id, n.bill_id AS new_bill_id, o.unit_id
FROM maintenance_payments p
JOIN maintenance_bills o ON o.bill_id = p.bill_id AND o.status = 'CARRIED_FORWARD'
JOIN maintenance_bills n ON n.bill_id = o.carried_into_bill_id
WHERE p.status IN ('SUCCESS', 'VERIFIED')
  AND p.amount > 0
  AND p.created_on > n.created_on
  AND n.status IN ('UNPAID', 'OVERDUE', 'PARTIALLY_PAID')
  AND COALESCE(n.previous_arrears, 0) + COALESCE(n.interest_arrears, 0) >=
      COALESCE(o.carried_forward_amount, 0) + (
          SELECT SUM(q.amount) FROM maintenance_payments q
          WHERE q.bill_id = o.bill_id AND q.status IN ('SUCCESS', 'VERIFIED') AND q.created_on > n.created_on)
  AND n.balance_amount >= (
          SELECT SUM(q.amount) FROM maintenance_payments q
          WHERE q.bill_id = o.bill_id AND q.status IN ('SUCCESS', 'VERIFIED') AND q.created_on > n.created_on);

CREATE TEMPORARY TABLE tmp_move_sum AS
SELECT old_bill_id, new_bill_id, unit_id, SUM(amount) AS amt FROM tmp_move GROUP BY old_bill_id, new_bill_id, unit_id;

SELECT 'payments to move' AS info, COUNT(*) AS n FROM tmp_move;

START TRANSACTION;

-- Ledger on the later bill (before its balance changes)
INSERT INTO maintenance_ledger (bill_id, unit_id, entry_type, amount, balance_before, balance_after,
                                source, performed_by, performed_on, reason)
SELECT s.new_bill_id, s.unit_id, 'PAYMENT_APPLIED', s.amt, n.balance_amount, n.balance_amount - s.amt,
       'ADMIN', 'ADMIN', NOW(),
       CONCAT('Payment(s) of ', s.amt, ' moved here from carried-forward bill #', s.old_bill_id,
              ' (paid after this bill was generated)')
FROM tmp_move_sum s JOIN maintenance_bills n ON n.bill_id = s.new_bill_id;

-- Re-point the payments
UPDATE maintenance_payments p JOIN tmp_move m ON m.payment_id = p.payment_id
SET p.bill_id = m.new_bill_id;

-- Later (open) bill: credit it
UPDATE maintenance_bills n JOIN tmp_move_sum s ON s.new_bill_id = n.bill_id
SET n.paid_amount    = n.paid_amount + s.amt,
    n.balance_amount = GREATEST(n.total_amount - n.paid_amount, 0),   -- MySQL SET is left-to-right: paid_amount is already updated here
    n.status         = IF(n.balance_amount <= 0, 'PAID', 'PARTIALLY_PAID');

-- Earlier (closed) bill: take the payment off, hand over that much more
UPDATE maintenance_bills o JOIN tmp_move_sum s ON s.old_bill_id = o.bill_id
SET o.paid_amount = GREATEST(o.paid_amount - s.amt, 0),
    o.carried_forward_amount = COALESCE(o.carried_forward_amount, 0) + s.amt;

-- Result
SELECT u.unit_number, m.payment_id, m.receipt_number, m.amount, m.old_bill_id, m.new_bill_id,
       n.status AS new_bill_status, n.paid_amount, n.balance_amount
FROM tmp_move m JOIN maintenance_bills n ON n.bill_id = m.new_bill_id
JOIN units u ON u.unit_id = m.unit_id ORDER BY u.unit_number;

COMMIT;

DROP TEMPORARY TABLE IF EXISTS tmp_move;
DROP TEMPORARY TABLE IF EXISTS tmp_move_sum;
