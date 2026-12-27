-- Read-only diagnosis for unit C-1003: Dec "Previous Balance" shows interest 116 in the system
-- but 233 on the accountant bill. Changes nothing.
-- Run: docker exec -e MYSQL_PWD='...' -i society-mysql mysql -u society_app society_management -t < backend/src/main/resources/db/diagnose_unit_c1003.sql
SET @u = (SELECT unit_id FROM units WHERE REPLACE(REPLACE(unit_number,'-',''),' ','') = 'C1003' LIMIT 1);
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
