-- Read-only diagnosis for unit D-304 (Cashfree 16449 + 2667 paid, bill shows paid 2667 only). Changes nothing.
SET @u = (SELECT unit_id FROM units WHERE REPLACE(REPLACE(unit_number,'-',''),' ','') = 'D304' LIMIT 1);
SELECT @u AS unit_id;

-- Which bill is each bill in the chain, and is the older one still open (not carried forward)?
SELECT bill_id, bill_month, bill_year, status, total_amount, paid_amount, balance_amount,
       principal_arrears, interest_arrears, carried_into_bill_id
FROM maintenance_bills WHERE unit_id=@u ORDER BY bill_year, bill_month;

-- Which bill did each Cashfree payment land on? (16449 is expected on the OLDER bill)
SELECT payment_id, bill_id, amount, payment_date, status, cashfree_order_id, cashfree_payment_id, receipt_number, remarks
FROM maintenance_payments WHERE unit_id=@u ORDER BY payment_id;

SELECT suspense_id, amount, received_date, status FROM suspense_entries WHERE assigned_to_unit_id=@u;
SELECT advance_credit_id, amount, applied_amount, balance_amount, status FROM unit_advance_credits WHERE unit_id=@u;
