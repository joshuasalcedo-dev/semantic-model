-- customers; and their orders
CREATE TYPE tier AS ENUM ('gold', 'silver');
CREATE TABLE customers (
    id BIGINT PRIMARY KEY,
    "full name" VARCHAR(50) NOT NULL,
    email TEXT UNIQUE,
    level tier,
    age INT CHECK (age >= 0)
);
CREATE TABLE public.orders (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    customer_id BIGINT NOT NULL REFERENCES customers (id),
    total NUMERIC(10, 2) DEFAULT 0,
    phone_number TEXT,
    note TEXT DEFAULT 'a; b',
    CHECK (total >= 0 OR note IS NOT NULL)
);
INSERT INTO customers VALUES (1, 'x');
