-- Migration: close earlier open bills that a later bill already carries as arrears
-- ============================================================
-- Each bill's arrears already include every earlier unpaid balance, so an earlier bill that
-- is still open is counted twice (e.g. Nov 15707 + Dec 18611 [= 15707 + 2747 + 157] shown as
-- Total Outstanding 34318 instead of 18611).
--
-- New code closes the earlier bill (status CARRIED_FORWARD, balance 0) when a later bill is
-- generated. This script applies the same rule to bills generated BEFORE that code existed.
--
-- KNOWN GAP: if a payment was recorded on the EARLIER bill after the later bill was generated
-- (e.g. D-304, Dec 2026), the later bill's arrears still include the paid amount. After running
-- this script, ALWAYS run preview_carry_forward_misapplied_payments.sql and then
-- fix_carry_forward_misapplied_payments.sql. Best practice: run this migration while no member is paying.
--
-- Run order: 1) deploy the new backend once (ddl-auto=update adds the columns), 2) run this.
-- Safe to run more than once. Run the PREVIEW first and check it.
-- ============================================================

-- Make sure status / entry_type accept the new value (Hibernate may have created native ENUMs).
SET @st := (SELECT DATA_TYPE FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'maintenance_bills' AND COLUMN_NAME = 'status');
SET @ddl := IF(@st = 'enum',
    'ALTER TABLE maintenance_bills MODIFY COLUMN status VARCHAR(20) NOT NULL',
    'SELECT ''status already varchar'' AS info');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @et := (SELECT DATA_TYPE FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'maintenance_ledger' AND COLUMN_NAME = 'entry_type');
SET @ddl := IF(@et = 'enum',
    'ALTER TABLE maintenance_ledger MODIFY COLUMN entry_type VARCHAR(30) NOT NULL',
    'SELECT ''entry_type already varchar'' AS info');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

-- Each open bill is handed to the NEXT later bill of the same unit, but only when that bill's
-- arrears (principal previous_arrears + interest_arrears) are at least the open balance
-- (i.e. it really did absorb it).
DROP TEMPORARY TABLE IF EXISTS tmp_carry;
CREATE TEMPORARY TABLE tmp_carry AS
SELECT o.bill_id AS old_bill_id, o.balance_amount AS amount, n.bill_id AS new_bill_id,
       o.unit_id, o.bill_month AS old_month, o.bill_year AS old_year,
       n.bill_month AS new_month, n.bill_year AS new_year
FROM maintenance_bills o
JOIN maintenance_bills n
  ON n.unit_id = o.unit_id
 AND n.bill_id = (SELECT x.bill_id FROM maintenance_bills x
                  WHERE x.unit_id = o.unit_id
                    AND (x.bill_year * 12 + x.bill_month) > (o.bill_year * 12 + o.bill_month)
                  ORDER BY x.bill_year, x.bill_month LIMIT 1)
WHERE o.status IN ('UNPAID', 'OVERDUE', 'PARTIALLY_PAID')
  AND o.balance_amount > 0
  AND COALESCE(n.previous_arrears, 0) + COALESCE(n.interest_arrears, 0) >= o.balance_amount;

-- PREVIEW: what will be closed
SELECT * FROM tmp_carry ORDER BY unit_id, old_year, old_month;

-- Audit trail
INSERT INTO maintenance_ledger (bill_id, unit_id, entry_type, amount, balance_before, balance_after,
                                source, performed_by, performed_on, reason)
SELECT t.old_bill_id, t.unit_id, 'CARRIED_FORWARD', -t.amount, t.amount, 0,
       'SYSTEM', 'SYSTEM', NOW(),
       CONCAT('Balance carried forward to ', t.new_month, '/', t.new_year, ' bill #', t.new_bill_id,
              ' (migration)')
FROM tmp_carry t;

-- Close the earlier bills
UPDATE maintenance_bills b
JOIN tmp_carry t ON t.old_bill_id = b.bill_id
SET b.carried_forward_amount = t.amount,
    b.carried_into_bill_id   = t.new_bill_id,
    b.balance_amount         = 0,
    b.status                 = 'CARRIED_FORWARD';

DROP TEMPORARY TABLE IF EXISTS tmp_carry;
