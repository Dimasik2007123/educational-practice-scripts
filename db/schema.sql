-- PostgreSQL 15+. Run once on an empty database, before seed.sql.
-- btree_gist permits a database-level non-overlap rule for active bookings.
CREATE EXTENSION IF NOT EXISTS btree_gist;
CREATE TABLE position (
    id integer PRIMARY KEY, name varchar(100) NOT NULL UNIQUE,
    salary integer NOT NULL CHECK (salary >= 0)
);
CREATE TABLE real_estate_type (
    id integer PRIMARY KEY, name varchar(100) NOT NULL UNIQUE, description text
);
CREATE TABLE real_estate_status (
    id integer PRIMARY KEY, name varchar(100) NOT NULL UNIQUE, description text
);
CREATE TABLE construction_status (
    id integer PRIMARY KEY, name varchar(100) NOT NULL UNIQUE,
    number integer NOT NULL UNIQUE CHECK (number > 0), is_available_for_sale boolean NOT NULL
);
CREATE TABLE contract_type (
    id integer PRIMARY KEY, name varchar(100) NOT NULL UNIQUE, description text
);
CREATE TABLE keys_type (
    id integer PRIMARY KEY, name varchar(100) NOT NULL UNIQUE, description text
);
CREATE TABLE employee (
    id integer PRIMARY KEY, first_name text NOT NULL, last_name text NOT NULL, patronymic text,
    position_id integer NOT NULL REFERENCES position(id) ON DELETE RESTRICT,
    phone text NOT NULL, email text, hire_date date NOT NULL
);
CREATE TABLE client (
    id integer PRIMARY KEY, first_name text NOT NULL, last_name text NOT NULL, patronymic text,
    phone text NOT NULL, email text, birth_date date NOT NULL,
    passport_series integer NOT NULL, passport_number integer NOT NULL,
    issue_date date NOT NULL, issued_by text NOT NULL, unit_code text NOT NULL,
    registration_address text NOT NULL, UNIQUE (passport_series, passport_number)
);
CREATE TABLE real_estate_object (
    id integer PRIMARY KEY,
    real_estate_type_id integer NOT NULL REFERENCES real_estate_type(id) ON DELETE RESTRICT,
    "index" integer NOT NULL, country text NOT NULL, city text NOT NULL, street text NOT NULL,
    house integer NOT NULL, building integer NOT NULL, cadastral_number text NOT NULL UNIQUE,
    floor integer NOT NULL, apartment_number integer NOT NULL, rooms_count integer NOT NULL CHECK (rooms_count >= 0),
    total_area double precision NOT NULL CHECK (total_area > 0),
    living_area double precision NOT NULL CHECK (living_area >= 0 AND living_area <= total_area),
    construction_status_id integer NOT NULL REFERENCES construction_status(id) ON DELETE RESTRICT,
    completion_date date NOT NULL, price bigint NOT NULL CHECK (price > 0),
    real_estate_status_id integer NOT NULL REFERENCES real_estate_status(id) ON DELETE RESTRICT
);
CREATE TABLE booking (
    id integer PRIMARY KEY, booking_date date NOT NULL, expiration_date date NOT NULL,
    client_id integer NOT NULL REFERENCES client(id) ON DELETE RESTRICT,
    employee_id integer NOT NULL REFERENCES employee(id) ON DELETE RESTRICT,
    real_estate_object_id integer NOT NULL REFERENCES real_estate_object(id) ON DELETE RESTRICT,
    status varchar(20) NOT NULL CHECK (status IN ('active', 'cancelled', 'fulfilled')),
    CHECK (expiration_date >= booking_date),
    CONSTRAINT booking_no_overlapping_active EXCLUDE USING gist
        (real_estate_object_id WITH =, daterange(booking_date, expiration_date, '[]') WITH &&)
        WHERE (status = 'active')
);
CREATE TABLE sale (
    id integer PRIMARY KEY, sale_date date NOT NULL,
    employee_id integer NOT NULL REFERENCES employee(id) ON DELETE RESTRICT,
    client_id integer NOT NULL REFERENCES client(id) ON DELETE RESTRICT,
    contract_type_id integer NOT NULL REFERENCES contract_type(id) ON DELETE RESTRICT, notes text
);
CREATE TABLE sale_item (
    id integer PRIMARY KEY, sale_id integer NOT NULL REFERENCES sale(id) ON DELETE RESTRICT,
    real_estate_object_id integer NOT NULL UNIQUE REFERENCES real_estate_object(id) ON DELETE RESTRICT,
    price bigint NOT NULL CHECK (price > 0), line_number integer NOT NULL CHECK (line_number > 0),
    UNIQUE (sale_id, line_number)
);
CREATE TABLE acceptance_certificate (
    id integer PRIMARY KEY, issue_date date NOT NULL,
    sale_item_id integer NOT NULL UNIQUE REFERENCES sale_item(id) ON DELETE RESTRICT
);
CREATE TABLE keys (
    id integer PRIMARY KEY,
    real_estate_object_id integer NOT NULL REFERENCES real_estate_object(id) ON DELETE RESTRICT,
    key_set_number integer NOT NULL UNIQUE CHECK (key_set_number > 0),
    quantity integer NOT NULL CHECK (quantity > 0), issue_date date NOT NULL,
    locker_code integer NOT NULL UNIQUE CHECK (locker_code BETWEEN 100000 AND 999999),
    keys_type_id integer NOT NULL REFERENCES keys_type(id) ON DELETE RESTRICT,
    UNIQUE (real_estate_object_id, keys_type_id)
);
CREATE TABLE acceptance_certificate_item (
    acceptance_certificate_id integer NOT NULL REFERENCES acceptance_certificate(id) ON DELETE RESTRICT,
    keys_id integer NOT NULL UNIQUE REFERENCES keys(id) ON DELETE RESTRICT,
    line_number integer NOT NULL CHECK (line_number > 0),
    PRIMARY KEY (acceptance_certificate_id, keys_id),
    UNIQUE (acceptance_certificate_id, line_number)
);
CREATE INDEX booking_object_dates_idx ON booking(real_estate_object_id, booking_date, expiration_date) WHERE status = 'active';
CREATE INDEX real_estate_object_search_idx ON real_estate_object(city, real_estate_type_id, price);
CREATE INDEX sale_date_idx ON sale(sale_date);
