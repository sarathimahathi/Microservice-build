-- A retry of a call event should never add a second chat entry.
create unique index call_history_room on posts(detail) where kind='call';
