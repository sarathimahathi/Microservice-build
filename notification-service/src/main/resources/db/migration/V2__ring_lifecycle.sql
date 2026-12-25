CREATE TABLE call_rings (
  recipient VARCHAR(128) NOT NULL,
  call_id VARCHAR(128) NOT NULL,
  state VARCHAR(20) NOT NULL,
  expires_at TIMESTAMP WITH TIME ZONE,
  changed_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY(recipient,call_id)
);
CREATE INDEX ring_expiry ON call_rings(state,expires_at);
CREATE TABLE ring_events (
  recipient VARCHAR(128) NOT NULL,
  event_id VARCHAR(150) NOT NULL,
  PRIMARY KEY(recipient,event_id)
);
CREATE TABLE ring_push (
  id UUID PRIMARY KEY,
  recipient VARCHAR(128) NOT NULL,
  call_id VARCHAR(128) NOT NULL,
  token VARCHAR(2048) NOT NULL REFERENCES devices(token) ON DELETE CASCADE,
  signal VARCHAR(20) NOT NULL,
  status VARCHAR(16) DEFAULT 'READY' NOT NULL,
  attempts INT DEFAULT 0 NOT NULL,
  due TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
  FOREIGN KEY (recipient,call_id) REFERENCES call_rings(recipient,call_id)
);
CREATE INDEX ring_jobs_due ON ring_push(status,due);
