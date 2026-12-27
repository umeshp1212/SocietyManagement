-- Read-only diagnosis for unit D-1401: Nov bill (45418) shows payable 0 although unpaid, and the
-- Dec bill does not carry it. Also lists OTHER units with the same symptom. Changes nothing.
-- Run: docker exec -e MYSQL_PWD=root -i society-mysql mysql -u root society_management -t < backend/src/main/resources/db/diagnose_unit_d1401.sql
SET @u = (SELECT unit_id FROM units WHERE REPLACE(REPLACE(unit_number,'-',''),' ','') = 'D1401' LIMIT 1);
SELECT @u AS unit_id;

SELECT bill_id, bill_month, bill_year, status, amount, principal_arrears, interest_arrears, new_interest,
       last_receipt_amount, adjustment, credit_applied, total_amount, paid_amount, balance_amount,
       carried_into_bill_id, carried_forward_amount, created_on, modified_on
FROM maintenance_bills WHERE unit_id=@u ORDER BY bill_year, bill_month;

SELECT payment_id, bill_id, amount, applied_amount, payment_date, payment_mode, status, created_on, remarks
FROM maintenance_payments WHERE unit_id=@u ORDER BY payment_id;

-- Full history of both bills (what changed them, in order)
SELECT ledger_id, bill_id, entry_type, amount, balance_before, balance_after, source, performed_by,
       performed_on, reference, LEFT(reason, 140) AS reason
FROM maintenance_ledger WHERE unit_id=@u ORDER BY ledger_id;

SELECT advance_credit_id, amount, applied_amount, balance_amount, payment_mode, status
FROM unit_advance_credits WHERE unit_id=@u;

-- Other units: a bill closed as CARRIED_FORWARD into a bill that no longer exists, or into a bill
-- whose arrears are smaller than what was carried (dues lost).
SELECT u.unit_number, o.bill_id AS closed_bill, o.bill_month, o.carried_forward_amount,
       o.carried_into_bill_id, n.bill_id AS target_exists,
       n.principal_arrears + n.interest_arrears AS target_arrears
FROM maintenance_bills o
JOIN units u ON u.unit_id = o.unit_id
LEFT JOIN maintenance_bills n ON n.bill_id = o.carried_into_bill_id
WHERE o.status = 'CARRIED_FORWARD'
  AND (n.bill_id IS NULL
       OR IFNULL(n.principal_arrears,0) + IFNULL(n.interest_arrears,0) < IFNULL(o.carried_forward_amount,0))
ORDER BY u.unit_number;
