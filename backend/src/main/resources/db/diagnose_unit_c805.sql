-- Read-only diagnosis for unit C-805 (Dec bill shows Add: Interest 26 after an offline payment
-- of 2659 dated 20-11-2026 was entered). Changes nothing.
-- Run: docker exec -e MYSQL_PWD=root -i society-mysql mysql -u root society_management -t < backend/src/main/resources/db/diagnose_unit_c805.sql
SET @u = (SELECT unit_id FROM units WHERE REPLACE(REPLACE(unit_number,'-',''),' ','') = 'C805' LIMIT 1);
SELECT @u AS unit_id;

SELECT bill_id, bill_month, bill_year, status, due_date, amount, principal_arrears, interest_arrears,
       new_interest, last_receipt_amount, total_amount, paid_amount, balance_amount,
       carried_into_bill_id, carried_forward_amount, created_on
FROM maintenance_bills WHERE unit_id=@u ORDER BY bill_year, bill_month;

SELECT payment_id, bill_id, amount, applied_amount, payment_date, payment_mode, status, created_on, remarks
FROM maintenance_payments WHERE unit_id=@u ORDER BY payment_id;

SELECT advance_credit_id, amount, applied_amount, balance_amount, payment_mode, status
FROM unit_advance_credits WHERE unit_id=@u;

SELECT bill_due_day, interest_rate_percent FROM society_settings;
