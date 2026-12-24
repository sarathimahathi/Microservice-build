CREATE TABLE inbox (
 id UUID PRIMARY KEY,
 recipient VARCHAR(128) NOT NULL,
 event_id VARCHAR(150) NOT NULL,
 category VARCHAR(16) NOT NULL,
 title VARCHAR(140) NOT NULL,
 body VARCHAR(1000) NOT NULL,
 created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
 read_at TIMESTAMP WITH TIME ZONE,
 deleted BOOLEAN DEFAULT FALSE NOT NULL,
 UNIQUE(recipient,event_id)
);
CREATE INDEX inbox_listing ON inbox(recipient,deleted,created_at DESC);
CREATE TABLE preferences (
 recipient VARCHAR(128) NOT NULL,
 category VARCHAR(16) NOT NULL,
 enabled BOOLEAN NOT NULL,
 push_enabled BOOLEAN NOT NULL,
 muted_until TIMESTAMP WITH TIME ZONE,
 PRIMARY KEY(recipient,category)
);
CREATE TABLE devices (
 token VARCHAR(2048) PRIMARY KEY,
 recipient VARCHAR(128) NOT NULL
);
CREATE INDEX devices_user ON devices(recipient);
CREATE TABLE deliveries (
 id UUID PRIMARY KEY,
 notice UUID NOT NULL REFERENCES inbox(id),
 token VARCHAR(2048) NOT NULL REFERENCES devices(token) ON DELETE CASCADE,
 state VARCHAR(16) DEFAULT 'READY' NOT NULL,
 attempts INT DEFAULT 0 NOT NULL,
 due TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
 error VARCHAR(100),
 UNIQUE(notice,token)
);
CREATE INDEX delivery_due ON deliveries(state,due);
