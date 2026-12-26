-- V1: Tomato Live baseline migration
-- Confirms Flyway runs against PostgreSQL and establishes useful extensions.
-- Domain tables (users, restaurants, orders, payments, riders, offers, outbox)
-- will be added in dedicated versioned migrations starting in Step 2.

CREATE EXTENSION IF NOT EXISTS "pgcrypto";
