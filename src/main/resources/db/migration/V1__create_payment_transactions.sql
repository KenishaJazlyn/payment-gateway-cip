CREATE TABLE payment_transactions (
    id UUID PRIMARY KEY,
    order_id VARCHAR(100) NOT NULL,
    channel VARCHAR(32) NOT NULL,
    amount NUMERIC(19, 2) NOT NULL,
    account VARCHAR(64) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'IDR',
    payment_method VARCHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL,
    corebank_reference VARCHAR(100),
    biller_reference VARCHAR(100),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_payment_transactions_order_id UNIQUE (order_id),
    CONSTRAINT chk_payment_transactions_channel
        CHECK (channel IN ('MOBILE_BANKING', 'INTERNET_BANKING', 'ATM')),
    CONSTRAINT chk_payment_transactions_status
        CHECK (status IN ('PENDING', 'SUCCESS', 'FAILED')),
    CONSTRAINT chk_payment_transactions_amount
        CHECK (amount > 0)
);

CREATE INDEX idx_payment_transactions_status ON payment_transactions (status);
CREATE INDEX idx_payment_transactions_created_at ON payment_transactions (created_at);
