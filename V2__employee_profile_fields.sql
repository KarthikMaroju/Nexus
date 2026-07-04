-- V2: Employee profile fields + designations for Module 2 (Employee & Org Management)

ALTER TABLE users
    ADD COLUMN phone           VARCHAR(20),
    ADD COLUMN address         VARCHAR(255),
    ADD COLUMN designation     VARCHAR(100),
    ADD COLUMN date_of_joining DATE,
    ADD COLUMN avatar_s3_key   VARCHAR(500);

-- Composite index to support the common "list employees in department X, sorted by name" query
CREATE INDEX idx_users_department_status ON users(department_id, status);

-- Case-insensitive uniqueness safeguard on department name already covered by UNIQUE(name);
-- add a trigram-friendly index for name search used by the global search feature later.
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE INDEX idx_users_name_trgm ON users USING gin ((first_name || ' ' || last_name) gin_trgm_ops);
