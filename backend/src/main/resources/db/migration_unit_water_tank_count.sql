-- Per-unit water tank override. NULL = use the BHK-type tank count from Water Charge Configuration.
-- (Hibernate ddl-auto: update also adds this column on startup; run manually only if needed.)
ALTER TABLE units ADD COLUMN water_tank_count INT NULL;

-- Example: a 2BHK flat that has only 1 tank
-- UPDATE units SET water_tank_count = 1 WHERE unit_number = 'A-101';
