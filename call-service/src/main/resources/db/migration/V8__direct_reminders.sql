CREATE TABLE direct_reminders (
    link_id uuid PRIMARY KEY REFERENCES meeting_links(id) ON DELETE CASCADE,
    recipients text[] NOT NULL,
    due_at timestamptz NOT NULL
);
CREATE INDEX direct_reminders_due ON direct_reminders(due_at);
