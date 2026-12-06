-- Apply once to the existing MercTuDB before upgrading the server.
-- Fresh databases already include this column in 02_schema.sql.
ALTER TABLE PendingStep ADD COLUMN IncorrectAttempts INT NOT NULL DEFAULT 0 AFTER IsCompleted;
