-- Read-only diagnosis for unit C-703 (Dec bill missing Nov arrears). Changes nothing.
-- Run: docker exec -e MYSQL_PWD=root -i society-mysql mysql -u root society_management < diagnose_unit_c703.sql
SET @u = (SELECT unit_id FROM units WHERE REPLACE(REPLACE(unit_number,'-',''),' ','') = 'C703' LIMIT 1);
SELECT @u AS unit_id;

SELECT bill_id, bill_month, bill_year, status, total_amount, paid_amount, balance_amount,
       principal_arrears, interest_arrears, carried_into_bill_id
FROM maintenance_bills WHERE unit_id=@u ORDER BY bill_year, bill_month;

SELECT payment_id, bill_id, amount, applied_amount, payment_date, status, remarks
FROM maintenance_payments WHERE unit_id=@u ORDER BY payment_id;

SELECT suspense_id, amount, received_date, status, applied_payment_ids,
       interest_refund_bill_id, interest_refund_bill_amount,
       interest_refund_credit_id, interest_refund_amount
FROM suspense_entries WHERE assigned_to_unit_id=@u;

SELECT advance_credit_id, amount, applied_amount, balance_amount, payment_mode, status
FROM unit_advance_credits WHERE unit_id=@u;

