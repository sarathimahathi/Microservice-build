CREATE TABLE calendar_updates (
    id bigserial PRIMARY KEY,
    recipient text NOT NULL,
    body text NOT NULL
);
