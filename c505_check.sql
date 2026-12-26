-- READ-ONLY diagnostics for unit C-505 (no writes)
SET @u = (SELECT unit_id FROM units WHERE unit_number = 'C-505');

-- 1. Bills
SELECT bill_id, bill_year, bill_month, amount, principal_arrears, interest_arrears, new_interest,
       interest_on_arrears, credit_applied, adjustment, late_fee, total_amount, paid_amount,
       balance_amount, status, carried_into_bill_id, carried_forward_amount
FROM maintenance_bills WHERE unit_id = @u ORDER BY bill_year, bill_month;

-- 2. Suspense entries assigned to the unit
SELECT suspense_id, amount, received_date, status, assigned_on, interest_refund_amount,
       interest_refund_bill_id, interest_refund_bill_amount, interest_refund_credit_id, assignment_remarks
FROM suspense_entries WHERE assigned_to_unit_id = @u ORDER BY suspense_id;

-- 3. Advance credits
SELECT advance_credit_id, amount, applied_amount, balance_amount, received_date, payment_mode, status, remarks
FROM unit_advance_credits WHERE unit_id = @u ORDER BY advance_credit_id;
