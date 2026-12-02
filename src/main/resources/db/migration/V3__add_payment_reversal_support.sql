ALTER TABLE payment_transactions
    ADD COLUMN reversal_reference VARCHAR(100);

ALTER TABLE payment_transactions
    DROP CONSTRAINT chk_payment_transactions_status;

ALTER TABLE payment_transactions
    ADD CONSTRAINT chk_payment_transactions_status
        CHECK (status IN ('PENDING', 'REVERSAL_PENDING', 'SUCCESS', 'FAILED'));

ALTER TABLE payment_transactions
    ADD CONSTRAINT chk_payment_reversal_reference_status
        CHECK (reversal_reference IS NULL OR status = 'FAILED');
