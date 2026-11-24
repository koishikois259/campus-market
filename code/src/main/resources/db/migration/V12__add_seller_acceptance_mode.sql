ALTER TABLE market_product
    ADD COLUMN acceptance_mode VARCHAR(16) NOT NULL DEFAULT 'REQUIRED',
    ADD CONSTRAINT ck_market_product_acceptance CHECK (
        acceptance_mode = 'REQUIRED'
        OR (acceptance_mode = 'SKIPPED'
            AND confirmation_mode IS NOT NULL AND confirmation_mode = 'SKIPPED')
    );
