-- SKIPPED: evento gravado, mas que não vai para a Meta
-- (reembolso, chargeback, evento desconhecido...). Ver D1 e D5 em
-- docs/plano-endpoint-hotmart.md.

ALTER TABLE inbound_event DROP CONSTRAINT ck_inbound_event_status;

ALTER TABLE inbound_event ADD CONSTRAINT ck_inbound_event_status
    CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'EXPIRED', 'SKIPPED'));
