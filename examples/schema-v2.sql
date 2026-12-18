CREATE TABLE customers (
    id BIGINT PRIMARY KEY,
    "full name" VARCHAR(20) NOT NULL,
    email TEXT NOT NULL UNIQUE,
    level TEXT CHECK (level IN ('gold', 'bronze')),
    age INT CHECK (age >= 18)
);
CREATE TABLE orders (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    customer_id BIGINT REFERENCES customers (id),
    total NUMERIC(12, 2) DEFAULT 0,
    phone TEXT,
    note TEXT DEFAULT 'a; b'
);
CREATE TABLE refunds (id BIGINT PRIMARY KEY);
