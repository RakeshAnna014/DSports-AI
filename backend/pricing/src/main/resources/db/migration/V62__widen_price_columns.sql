-- Prices up to 9,999,999.99 (the wizard's cap). Widening a NUMERIC never loses data; the CHECK constraints are unchanged.
ALTER TABLE prices
    ALTER COLUMN mrp TYPE NUMERIC(12, 2),
    ALTER COLUMN selling_price TYPE NUMERIC(12, 2);
