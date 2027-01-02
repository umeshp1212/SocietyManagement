-- Read-only diagnosis for ANY unit: bills, charge lines, payments, advance credits, ledger.
-- Changes nothing. Pass the unit number (with or without '-') in front of the file, e.g. C-205:
--   (echo "SET @unit_no='C205';"; cat backend/src/main/resources/db/diagnose_unit.sql) | docker exec -e MYSQL_PWD='...' -i society-mysql mysql -u society_app society_management
SET @u = (SELECT unit_id FROM units
          WHERE REPLACE(REPLACE(unit_number,'-',''),' ','') = REPLACE(REPLACE(@unit_no,'-',''),' ','') LIMIT 1);
SELECT @unit_no AS unit_no, @u AS unit_id;
SELECT bill_id, bill_month, bill_year, status, due_date, amount, principal_arrears, interest_arrears,
       new_interest, last_receipt_amount, credit_applied, adjustment, total_amount, paid_amount, balance_amount,
       carried_into_bill_id, carried_forward_amount, created_on, modified_on
FROM maintenance_bills WHERE unit_id=@u ORDER BY bill_year, bill_month;
SELECT l.bill_id, l.charge_code, l.amount
FROM bill_line_items l JOIN maintenance_bills b ON b.bill_id = l.bill_id
WHERE b.unit_id=@u ORDER BY l.bill_id, l.display_order;
SELECT payment_id, bill_id, amount, applied_amount, payment_date, payment_mode, status, surplus_credit_id, created_on, remarks
FROM maintenance_payments WHERE unit_id=@u ORDER BY payment_id;
SELECT advance_credit_id, amount, applied_amount, balance_amount, payment_mode, status, created_on
FROM unit_advance_credits WHERE unit_id=@u;
SELECT principal_arrears, interest_arrears, amount, paid_amount, balance_amount, as_of_date
FROM opening_balances WHERE unit_id=@u;
SELECT entry_type, bill_id, payment_id, amount, balance_before, balance_after, performed_on, LEFT(reason,100) reason
FROM maintenance_ledger WHERE unit_id=@u ORDER BY performed_on;
