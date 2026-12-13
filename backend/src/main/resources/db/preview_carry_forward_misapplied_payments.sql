-- READ-ONLY. Finds every unit like D-304: a payment was recorded on an EARLIER bill after the later
-- bill had already been generated (so the later bill's arrears still count money that was paid),
-- and the carry-forward migration then closed the earlier bill.
--
-- Run (production server, project root):
--   docker exec -e MYSQL_PWD=root -i society-mysql mysql -u root society_management < backend/src/main/resources/db/preview_carry_forward_misapplied_payments.sql
--
-- Then run fix_carry_forward_misapplied_payments.sql, which moves exactly these payments.

-- 1) Payments that will be moved (old bill -> bill it was carried into)
SELECT u.unit_number, p.payment_id, p.receipt_number, p.amount, p.payment_date, p.created_on AS payment_created,
       o.bill_id AS from_bill, o.bill_month AS from_m, o.bill_year AS from_y,
       n.bill_id AS to_bill, n.bill_month AS to_m, n.bill_year AS to_y, n.created_on AS to_bill_created,
       n.balance_amount AS to_bill_balance_now, n.balance_amount - p.amount AS to_bill_balance_after
FROM maintenance_payments p
JOIN maintenance_bills o ON o.bill_id = p.bill_id AND o.status = 'CARRIED_FORWARD'
JOIN maintenance_bills n ON n.bill_id = o.carried_into_bill_id
JOIN units u ON u.unit_id = o.unit_id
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
          WHERE q.bill_id = o.bill_id AND q.status IN ('SUCCESS', 'VERIFIED') AND q.created_on > n.created_on)
ORDER BY u.unit_number, p.payment_id;

-- 2) Needs a manual look: payment on a closed earlier bill made after the later bill existed,
--    but the safety checks above did NOT pass (these are NOT touched by the fix script).
SELECT u.unit_number, p.payment_id, p.receipt_number, p.amount, p.created_on AS payment_created,
       o.bill_id AS from_bill, n.bill_id AS to_bill, n.status AS to_status,
       n.balance_amount AS to_balance, o.carried_forward_amount,
       COALESCE(n.previous_arrears, 0) + COALESCE(n.interest_arrears, 0) AS to_arrears
FROM maintenance_payments p
JOIN maintenance_bills o ON o.bill_id = p.bill_id AND o.status = 'CARRIED_FORWARD'
JOIN maintenance_bills n ON n.bill_id = o.carried_into_bill_id
JOIN units u ON u.unit_id = o.unit_id
WHERE p.status IN ('SUCCESS', 'VERIFIED') AND p.amount > 0 AND p.created_on > n.created_on
  AND p.payment_id NOT IN (
      SELECT p2.payment_id FROM maintenance_payments p2
      JOIN maintenance_bills o2 ON o2.bill_id = p2.bill_id AND o2.status = 'CARRIED_FORWARD'
      JOIN maintenance_bills n2 ON n2.bill_id = o2.carried_into_bill_id
      WHERE p2.status IN ('SUCCESS', 'VERIFIED') AND p2.created_on > n2.created_on
        AND n2.status IN ('UNPAID', 'OVERDUE', 'PARTIALLY_PAID')
        AND COALESCE(n2.previous_arrears, 0) + COALESCE(n2.interest_arrears, 0) >=
            COALESCE(o2.carried_forward_amount, 0) + (
                SELECT SUM(q.amount) FROM maintenance_payments q
                WHERE q.bill_id = o2.bill_id AND q.status IN ('SUCCESS', 'VERIFIED') AND q.created_on > n2.created_on)
        AND n2.balance_amount >= (
                SELECT SUM(q.amount) FROM maintenance_payments q
                WHERE q.bill_id = o2.bill_id AND q.status IN ('SUCCESS', 'VERIFIED') AND q.created_on > n2.created_on))
ORDER BY u.unit_number, p.payment_id;

-- 3) Earlier bills still OPEN while a later bill exists (the migration skipped them). Double-count risk.
SELECT u.unit_number, o.bill_id, o.bill_month, o.bill_year, o.status, o.balance_amount
FROM maintenance_bills o
JOIN units u ON u.unit_id = o.unit_id
WHERE o.status IN ('UNPAID', 'OVERDUE', 'PARTIALLY_PAID') AND o.balance_amount > 0
  AND EXISTS (SELECT 1 FROM maintenance_bills x WHERE x.unit_id = o.unit_id
              AND (x.bill_year * 12 + x.bill_month) > (o.bill_year * 12 + o.bill_month))
ORDER BY u.unit_number, o.bill_year, o.bill_month;
