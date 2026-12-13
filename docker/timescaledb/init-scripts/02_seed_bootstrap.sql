-- Bootstrap data the dashboard needs to render any device at all.
--
-- The backend only serves farmId=1 / zoneId=1 (see FarmService and
-- TelemetryController), so those rows must exist for a fresh install to show
-- anything. Every statement is idempotent: re-running this file is safe.
--
-- Ordering note: on a brand-new volume this file runs before Spring Boot /
-- Hibernate creates the JPA tables, so the whole block is skipped when the
-- tables are absent. start_system.py re-applies this same file after the backend
-- is up, which is also what fixes teammates whose volume already existed.

DO $$
BEGIN
    IF to_regclass('public.role') IS NULL
       OR to_regclass('public.zones') IS NULL
       OR to_regclass('public.devices') IS NULL THEN
        RAISE NOTICE 'JPA tables not created yet; skipping bootstrap seed.';
        RETURN;
    END IF;

    INSERT INTO role (id, name)
    VALUES (1, 'ROLE_OWNER')
    ON CONFLICT (id) DO NOTHING;

    -- Without a zone row the dashboard has nothing to scope its queries to.
    INSERT INTO zones (id, zone_name, description, farm_id, created_at)
    VALUES (1, 'Khu A', 'Khu nuoi mac dinh', 1, NOW())
    ON CONFLICT (id) DO NOTHING;

    -- Actuators referenced by the device control panel.
    INSERT INTO devices (id, name, device_type, status, control_mode, zone_id, farm_id)
    VALUES
        (1, 'Quat thong gio', 'FAN',        'OFF', 'AUTO', 1, 1),
        (2, 'Quat loc khoi',  'FAN',        'OFF', 'AUTO', 1, 1),
        (3, 'May phun suong', 'HUMIDIFIER', 'OFF', 'AUTO', 1, 1),
        (4, 'May suoi',       'HEATER',     'OFF', 'AUTO', 1, 1),
        (5, 'Bao dong',       'ALARM',      'OFF', 'AUTO', 1, 1)
    ON CONFLICT (id) DO NOTHING;

    -- A fresh clone has no accounts at all, so a teammate who pulls the repo and
    -- runs start.bat lands on a login page with nothing to log in with. Seed one
    -- owner account so the dashboard is reachable on first boot.
    -- Email: demo@swiftletcare.vn    Password: Demo123456
    -- BCrypt hash below matches that password. Change it in production.
    -- Keyed on email, never on a fixed id: an existing database may already be
    -- using id 1 for a real account, and forcing it would either fail or seize
    -- someone else's row.
    IF to_regclass('public.users') IS NOT NULL
       AND to_regclass('public.user_roles') IS NOT NULL THEN
        INSERT INTO users (email, full_name, password)
        VALUES ('demo@swiftletcare.vn', 'Demo Owner',
                '$2a$10$ROBbd2j5yuvbTu9RrLfE9uahDaEkZ.ormqwQ2duQsyxxTiAPIxj/6')
        ON CONFLICT (email) DO NOTHING;

        INSERT INTO user_roles (user_id, role_id)
        SELECT u.id, 1 FROM users u
        WHERE u.email = 'demo@swiftletcare.vn'
        ON CONFLICT (user_id, role_id) DO NOTHING;
    END IF;
END $$;
