-- Tomato Live initial schema (MySQL 8+)

CREATE TABLE users (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    email VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    name VARCHAR(150) NOT NULL,
    role VARCHAR(32) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_users_email UNIQUE (email),
    CONSTRAINT chk_users_role CHECK (role IN ('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE restaurants (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    owner_user_id BIGINT NOT NULL,
    name VARCHAR(200) NOT NULL,
    address VARCHAR(500) NOT NULL,
    latitude DECIMAL(10, 7) NOT NULL,
    longitude DECIMAL(10, 7) NOT NULL,
    open_for_orders BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_restaurants_owner UNIQUE (owner_user_id),
    CONSTRAINT fk_restaurants_owner FOREIGN KEY (owner_user_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE menu_items (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    restaurant_id BIGINT NOT NULL,
    name VARCHAR(200) NOT NULL,
    description VARCHAR(500),
    price DECIMAL(12, 2) NOT NULL,
    available BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_menu_items_restaurant FOREIGN KEY (restaurant_id) REFERENCES restaurants (id),
    CONSTRAINT chk_menu_items_price CHECK (price > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_menu_items_restaurant ON menu_items (restaurant_id, available);

CREATE TABLE riders (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    vehicle_type VARCHAR(32) NOT NULL DEFAULT 'BIKE',
    availability_status VARCHAR(32) NOT NULL DEFAULT 'OFFLINE',
    max_capacity INT NOT NULL DEFAULT 2,
    active_order_count INT NOT NULL DEFAULT 0,
    last_latitude DECIMAL(10, 7),
    last_longitude DECIMAL(10, 7),
    last_location_at TIMESTAMP(6),
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_riders_user UNIQUE (user_id),
    CONSTRAINT fk_riders_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT chk_riders_status CHECK (availability_status IN ('ONLINE', 'OFFLINE')),
    CONSTRAINT chk_riders_max_capacity CHECK (max_capacity >= 1),
    CONSTRAINT chk_riders_active_count CHECK (active_order_count >= 0 AND active_order_count <= max_capacity)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_riders_status_location ON riders (availability_status, last_location_at);

CREATE TABLE orders (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    customer_id BIGINT NOT NULL,
    restaurant_id BIGINT NOT NULL,
    assigned_rider_id BIGINT,
    status VARCHAR(32) NOT NULL,
    payment_status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    subtotal DECIMAL(12, 2) NOT NULL,
    delivery_fee DECIMAL(12, 2) NOT NULL,
    tax DECIMAL(12, 2) NOT NULL,
    total DECIMAL(12, 2) NOT NULL,
    delivery_address VARCHAR(500) NOT NULL,
    delivery_lat DECIMAL(10, 7) NOT NULL,
    delivery_lng DECIMAL(10, 7) NOT NULL,
    notes VARCHAR(500),
    cancellation_reason VARCHAR(500),
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_orders_customer FOREIGN KEY (customer_id) REFERENCES users (id),
    CONSTRAINT fk_orders_restaurant FOREIGN KEY (restaurant_id) REFERENCES restaurants (id),
    CONSTRAINT fk_orders_rider FOREIGN KEY (assigned_rider_id) REFERENCES riders (id),
    CONSTRAINT chk_orders_status CHECK (status IN ('PLACED', 'ACCEPTED', 'READY', 'PICKED_UP', 'DELIVERED', 'CANCELLED')),
    CONSTRAINT chk_orders_payment_status CHECK (payment_status IN ('PENDING', 'PAID', 'FAILED', 'REFUNDED')),
    CONSTRAINT chk_orders_total CHECK (total >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_orders_customer ON orders (customer_id, created_at);
CREATE INDEX idx_orders_restaurant ON orders (restaurant_id, status);
CREATE INDEX idx_orders_rider ON orders (assigned_rider_id, status);

CREATE TABLE order_items (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id BIGINT NOT NULL,
    menu_item_id BIGINT NOT NULL,
    item_name VARCHAR(200) NOT NULL,
    unit_price DECIMAL(12, 2) NOT NULL,
    quantity INT NOT NULL,
    line_total DECIMAL(12, 2) NOT NULL,
    CONSTRAINT fk_order_items_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT fk_order_items_menu_item FOREIGN KEY (menu_item_id) REFERENCES menu_items (id),
    CONSTRAINT chk_order_items_qty CHECK (quantity >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_order_items_order ON order_items (order_id);

CREATE TABLE order_status_history (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id BIGINT NOT NULL,
    from_status VARCHAR(32),
    to_status VARCHAR(32) NOT NULL,
    changed_by_user_id BIGINT,
    changed_by_role VARCHAR(32),
    reason VARCHAR(500),
    changed_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT fk_order_history_order FOREIGN KEY (order_id) REFERENCES orders (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_order_history_order ON order_status_history (order_id, changed_at);

CREATE TABLE idempotency_keys (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    idempotency_key VARCHAR(128) NOT NULL,
    customer_id BIGINT NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    order_id BIGINT NOT NULL,
    response_status INT NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT uk_idempotency_customer_key UNIQUE (customer_id, idempotency_key),
    CONSTRAINT fk_idempotency_customer FOREIGN KEY (customer_id) REFERENCES users (id),
    CONSTRAINT fk_idempotency_order FOREIGN KEY (order_id) REFERENCES orders (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE dispatch_jobs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id BIGINT NOT NULL,
    status VARCHAR(32) NOT NULL,
    attempt_count INT NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMP(6) NOT NULL,
    last_error VARCHAR(500),
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_dispatch_jobs_order UNIQUE (order_id),
    CONSTRAINT fk_dispatch_jobs_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT chk_dispatch_jobs_status CHECK (status IN ('QUEUED', 'OFFERING', 'ASSIGNED', 'EXHAUSTED', 'CANCELLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_dispatch_jobs_status_next ON dispatch_jobs (status, next_attempt_at);

CREATE TABLE dispatch_offers (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    dispatch_job_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    rider_id BIGINT NOT NULL,
    status VARCHAR(32) NOT NULL,
    distance_meters DOUBLE NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    responded_at TIMESTAMP(6),
    accepted_order_id BIGINT,
    created_at TIMESTAMP(6) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_dispatch_offers_job FOREIGN KEY (dispatch_job_id) REFERENCES dispatch_jobs (id),
    CONSTRAINT fk_dispatch_offers_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT fk_dispatch_offers_rider FOREIGN KEY (rider_id) REFERENCES riders (id),
    CONSTRAINT uk_dispatch_offer_order_rider UNIQUE (order_id, rider_id),
    CONSTRAINT uk_dispatch_offer_accepted_order UNIQUE (accepted_order_id),
    CONSTRAINT chk_dispatch_offers_status CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'EXPIRED', 'CANCELLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_dispatch_offers_rider_status ON dispatch_offers (rider_id, status, expires_at);
CREATE INDEX idx_dispatch_offers_status_expiry ON dispatch_offers (status, expires_at);

CREATE TABLE order_assignments (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id BIGINT NOT NULL,
    rider_id BIGINT NOT NULL,
    offer_id BIGINT NOT NULL,
    assigned_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT uk_order_assignments_order UNIQUE (order_id),
    CONSTRAINT uk_order_assignments_offer UNIQUE (offer_id),
    CONSTRAINT fk_order_assignments_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT fk_order_assignments_rider FOREIGN KEY (rider_id) REFERENCES riders (id),
    CONSTRAINT fk_order_assignments_offer FOREIGN KEY (offer_id) REFERENCES dispatch_offers (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE payment_webhook_events (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_id VARCHAR(128) NOT NULL,
    order_id BIGINT NOT NULL,
    payment_reference VARCHAR(128),
    event_type VARCHAR(64) NOT NULL,
    reported_amount DECIMAL(12, 2) NOT NULL,
    processing_status VARCHAR(32) NOT NULL,
    received_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT uk_payment_webhook_event_id UNIQUE (event_id),
    CONSTRAINT fk_payment_webhook_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT chk_payment_webhook_status CHECK (processing_status IN ('PROCESSED', 'IGNORED', 'AMOUNT_MISMATCH'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
