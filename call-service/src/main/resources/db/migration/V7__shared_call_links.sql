-- Preserve every existing link and its original sharing permissions.
ALTER TABLE meeting_links RENAME COLUMN video_issuer TO guest_issuer;
ALTER INDEX video_links_by_call RENAME TO guest_links_by_call;
