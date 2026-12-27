-- Fix: "Data truncated for column 'entry_type'" when uploading accountant bills.
-- maintenance_ledger.entry_type (and source) were created by Hibernate as native MySQL ENUMs,
-- which reject new Java enum values such as ACCOUNTANT_CORRECTION. Convert them to VARCHAR,
-- which is what the entity expects (@Enumerated STRING, length 30). Existing values are kept.
-- Safe to run more than once.
--
-- Run on the server:
--   docker exec -e MYSQL_PWD=root -i society-mysql mysql -u root society_management -t < migration_ledger_entry_type_varchar.sql

SELECT COLUMN_NAME, COLUMN_TYPE AS before_type FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'maintenance_ledger' AND COLUMN_NAME IN ('entry_type', 'source');

SET @et := (SELECT DATA_TYPE FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'maintenance_ledger' AND COLUMN_NAME = 'entry_type');
SET @ddl := IF(@et = 'enum',
    'ALTER TABLE maintenance_ledger MODIFY COLUMN entry_type VARCHAR(30) NOT NULL',
    'SELECT ''entry_type already varchar'' AS info');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SET @src := (SELECT DATA_TYPE FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'maintenance_ledger' AND COLUMN_NAME = 'source');
SET @nul := (SELECT IS_NULLABLE FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'maintenance_ledger' AND COLUMN_NAME = 'source');
SET @ddl := IF(@src = 'enum',
    CONCAT('ALTER TABLE maintenance_ledger MODIFY COLUMN source VARCHAR(30) ', IF(@nul = 'NO', 'NOT NULL', 'NULL')),
    'SELECT ''source already varchar'' AS info');
PREPARE s FROM @ddl; EXECUTE s; DEALLOCATE PREPARE s;

SELECT COLUMN_NAME, COLUMN_TYPE AS after_type FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'maintenance_ledger' AND COLUMN_NAME IN ('entry_type', 'source');
