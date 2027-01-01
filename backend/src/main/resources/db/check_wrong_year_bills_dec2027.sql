-- Read-only: bills generated for DECEMBER 2027 (wrong year; meant December 2026) and what
-- references them. Changes nothing.
-- Run: docker exec -e MYSQL_PWD='...' -i society-mysql mysql -u society_app society_management < backend/src/main/resources/db/check_wrong_year_bills_dec2027.sql
SELECT bill_year, bill_month, COUNT(*) AS bills, MIN(created_on) AS first_created, MAX(created_on) AS last_created
FROM maintenance_bills WHERE bill_year >= 2027 GROUP BY bill_year, bill_month;
-- Per bill: unit, figures, and blockers (payments / credit / penalties / suspense refs)
SELECT b.bill_id, u.unit_number, b.total_amount, b.paid_amount, b.credit_applied,
       (SELECT COUNT(*) FROM maintenance_payments p WHERE p.bill_id = b.bill_id) AS payment_rows,
       (SELECT COUNT(*) FROM penalties pe WHERE pe.unit_id = b.unit_id AND pe.bill_month = b.bill_month
          AND pe.bill_year = b.bill_year) AS penalties,
       (SELECT COUNT(*) FROM suspense_entries s WHERE s.interest_refund_bill_id = b.bill_id) AS suspense_refs,
       (SELECT COUNT(*) FROM unit_advance_credits c WHERE c.source_bill_id = b.bill_id) AS credit_refs,
       (SELECT GROUP_CONCAT(o.bill_id, ':', o.bill_month, '/', o.bill_year, '=', o.carried_forward_amount)
          FROM maintenance_bills o WHERE o.carried_into_bill_id = b.bill_id) AS carried_from
FROM maintenance_bills b JOIN units u ON u.unit_id = b.unit_id
WHERE b.bill_year = 2027 AND b.bill_month = 12
ORDER BY u.unit_number;
