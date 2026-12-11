-- Apply to a backed-up marker-13 database with all writers stopped.
-- Inspect both legacy tables before either drop. Missing tables are allowed when resuming an interrupted migration.
SET @recovery_has_rows = NULL, @journal_has_rows = NULL;
SET @check_recovery = IF(EXISTS(SELECT 1 FROM information_schema.TABLES
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ffb_match_recovery'),
    'SELECT EXISTS(SELECT 1 FROM ffb_match_recovery) INTO @recovery_has_rows',
    'SET @recovery_has_rows = 0');
EXECUTE IMMEDIATE @check_recovery;
SET @check_journal = IF(EXISTS(SELECT 1 FROM information_schema.TABLES
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='ffb_match_recovery_journal'),
    'SELECT EXISTS(SELECT 1 FROM ffb_match_recovery_journal) INTO @journal_has_rows',
    'SET @journal_has_rows = 0');
EXECUTE IMMEDIATE @check_journal;
SET @retire_recovery = (
    SELECT COUNT(*)=1 AND MIN(version)=13 FROM ffb_local_schema
) AND @recovery_has_rows=0 AND @journal_has_rows=0;
EXECUTE IMMEDIATE IF(@retire_recovery,
    'DROP TABLE IF EXISTS ffb_match_recovery_journal, ffb_match_recovery',
    'SIGNAL SQLSTATE ''45000'' SET MESSAGE_TEXT = ''Marker 14 requires marker 13 and empty legacy match recovery tables''');
UPDATE ffb_local_schema SET version=14 WHERE version=13 AND @retire_recovery
    AND NOT EXISTS(SELECT 1 FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME IN ('ffb_match_recovery', 'ffb_match_recovery_journal'));
