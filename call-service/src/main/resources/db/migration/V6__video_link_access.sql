-- Pre-existing invitations were advertised as members-only.
ALTER TABLE meeting_links ADD COLUMN video_issuer text;
CREATE INDEX video_links_by_call ON meeting_links(call_id) WHERE video_issuer IS NOT NULL;
ALTER TABLE call_sessions ADD COLUMN link_guest boolean NOT NULL DEFAULT false;
