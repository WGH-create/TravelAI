CREATE TABLE IF NOT EXISTS users (
    id TEXT PRIMARY KEY,
    username TEXT NOT NULL UNIQUE,
    email TEXT NOT NULL UNIQUE,
    password_hash TEXT NOT NULL,
    avatar_url TEXT,
    preferences TEXT DEFAULT '{}',
    risk_level TEXT DEFAULT 'moderate',
    created_at TEXT,
    updated_at TEXT
);
CREATE INDEX IF NOT EXISTS ix_users_username ON users(username);
CREATE INDEX IF NOT EXISTS ix_users_email ON users(email);
CREATE INDEX IF NOT EXISTS ix_users_created_at ON users(created_at);

CREATE TABLE IF NOT EXISTS spots (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    name_en TEXT,
    city TEXT NOT NULL,
    country TEXT NOT NULL,
    category TEXT NOT NULL,
    latitude REAL,
    longitude REAL,
    address TEXT,
    description TEXT,
    ticket_info TEXT DEFAULT '{}',
    rating REAL DEFAULT 0,
    review_count INTEGER DEFAULT 0,
    recommend_duration INTEGER DEFAULT 120,
    tags TEXT DEFAULT '[]',
    images TEXT DEFAULT '[]',
    opening_hours TEXT DEFAULT '{}',
    best_season TEXT DEFAULT '[]',
    embedding_id INTEGER,
    created_at TEXT,
    updated_at TEXT
);
CREATE INDEX IF NOT EXISTS ix_spots_city ON spots(city);
CREATE INDEX IF NOT EXISTS ix_spots_country ON spots(country);
CREATE INDEX IF NOT EXISTS ix_spots_category ON spots(category);

CREATE TABLE IF NOT EXISTS trips (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL,
    title TEXT NOT NULL,
    destination TEXT NOT NULL,
    start_date TEXT NOT NULL,
    end_date TEXT NOT NULL,
    budget INTEGER DEFAULT 0,
    travelers INTEGER DEFAULT 1,
    status TEXT DEFAULT 'planning',
    requirements TEXT DEFAULT '{}',
    generated_plan TEXT,
    created_at TEXT,
    updated_at TEXT
);
CREATE INDEX IF NOT EXISTS ix_trips_user_id ON trips(user_id);
CREATE INDEX IF NOT EXISTS ix_trips_status ON trips(status);
CREATE INDEX IF NOT EXISTS ix_trips_created_at ON trips(created_at);

CREATE TABLE IF NOT EXISTS itinerary_days (
    id TEXT PRIMARY KEY,
    trip_id TEXT NOT NULL,
    day_number INTEGER NOT NULL,
    date TEXT NOT NULL,
    theme TEXT,
    summary TEXT,
    weather_info TEXT,
    created_at TEXT
);
CREATE INDEX IF NOT EXISTS ix_itinerary_days_trip_id ON itinerary_days(trip_id);

CREATE TABLE IF NOT EXISTS itinerary_spots (
    id TEXT PRIMARY KEY,
    day_id TEXT NOT NULL,
    spot_id TEXT NOT NULL,
    order_index INTEGER NOT NULL,
    start_time TEXT,
    end_time TEXT,
    duration_minutes INTEGER DEFAULT 120,
    transport_to_next TEXT,
    estimated_cost INTEGER DEFAULT 0,
    notes TEXT,
    created_at TEXT
);
CREATE INDEX IF NOT EXISTS ix_itinerary_spots_day_id ON itinerary_spots(day_id);

CREATE TABLE IF NOT EXISTS bookings (
    id TEXT PRIMARY KEY,
    trip_id TEXT NOT NULL,
    booking_type TEXT NOT NULL,
    provider TEXT,
    title TEXT,
    price INTEGER DEFAULT 0,
    currency TEXT DEFAULT 'CNY',
    status TEXT DEFAULT 'pending',
    details TEXT DEFAULT '{}',
    created_at TEXT,
    updated_at TEXT
);
CREATE INDEX IF NOT EXISTS ix_bookings_trip_id ON bookings(trip_id);
