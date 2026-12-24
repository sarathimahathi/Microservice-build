ALTER TABLE messages ADD COLUMN client_request uuid;
CREATE UNIQUE INDEX message_request ON messages(sender,room,client_request)
    WHERE client_request IS NOT NULL;
