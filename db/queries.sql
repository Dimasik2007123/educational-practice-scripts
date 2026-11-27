-- Read-only verification queries. Run with psql against the KT4 database.
-- Counts of the 15 application tables.
SELECT 'position' AS entity, count(*) AS rows FROM position
UNION ALL SELECT 'employee', count(*) FROM employee
UNION ALL SELECT 'client', count(*) FROM client
UNION ALL SELECT 'real_estate_type', count(*) FROM real_estate_type
UNION ALL SELECT 'real_estate_status', count(*) FROM real_estate_status
UNION ALL SELECT 'construction_status', count(*) FROM construction_status
UNION ALL SELECT 'contract_type', count(*) FROM contract_type
UNION ALL SELECT 'keys_type', count(*) FROM keys_type
UNION ALL SELECT 'real_estate_object', count(*) FROM real_estate_object
UNION ALL SELECT 'booking', count(*) FROM booking
UNION ALL SELECT 'sale', count(*) FROM sale
UNION ALL SELECT 'sale_item', count(*) FROM sale_item
UNION ALL SELECT 'acceptance_certificate', count(*) FROM acceptance_certificate
UNION ALL SELECT 'keys', count(*) FROM keys
UNION ALL SELECT 'acceptance_certificate_item', count(*) FROM acceptance_certificate_item
ORDER BY entity;

-- Object statuses and complete booking history.
SELECT id, cadastral_number, real_estate_status_id FROM real_estate_object ORDER BY id;
SELECT id, real_estate_object_id, client_id, booking_date, expiration_date, status FROM booking ORDER BY id;

-- Sales, positions, and totals; money is stored as integer rubles.
SELECT s.id, s.sale_date, s.client_id, COUNT(i.id) AS positions, COALESCE(SUM(i.price), 0) AS total_rub
FROM sale s LEFT JOIN sale_item i ON i.sale_id=s.id
GROUP BY s.id, s.sale_date, s.client_id ORDER BY s.id;
SELECT id, sale_id, real_estate_object_id, price, line_number FROM sale_item ORDER BY id;

-- Certificates and keys.
SELECT id, issue_date, sale_item_id FROM acceptance_certificate ORDER BY id;
SELECT id, real_estate_object_id, key_set_number, issue_date, locker_code, keys_type_id FROM keys ORDER BY id;
SELECT acceptance_certificate_id, keys_id, line_number FROM acceptance_certificate_item ORDER BY acceptance_certificate_id, keys_id;

-- Audit overlapping active bookings; the expected result after application operations is zero rows.
SELECT a.id AS booking_a, b.id AS booking_b, a.real_estate_object_id
FROM booking a JOIN booking b ON a.id < b.id AND a.real_estate_object_id=b.real_estate_object_id
WHERE a.status='active' AND b.status='active'
  AND a.booking_date <= b.expiration_date AND b.booking_date <= a.expiration_date;
