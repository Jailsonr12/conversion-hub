-- MVP: uma tabela só. Cada linha é um evento recebido da origem
-- e guarda o próprio estado de envio para a Meta (sem tabela de entregas).

CREATE TABLE inbound_event (
    id                BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,

    -- Idempotência na entrada (o mesmo webhook pode chegar duas vezes)
    source            VARCHAR(32)  NOT NULL,   -- HOTMART
    source_event_key  VARCHAR(255) NOT NULL,   -- ex.: HP123:PURCHASE_APPROVED
    received_count    INT          NOT NULL DEFAULT 1,
    received_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_received_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),

    -- O que vai para a Meta
    event_name        VARCHAR(64)  NOT NULL,   -- Purchase, Lead...
    event_time        TIMESTAMPTZ  NOT NULL,   -- quando aconteceu na origem
    external_event_id VARCHAR(255) NOT NULL,   -- event_id enviado (deduplicação na Meta)
    payload           JSONB        NOT NULL,   -- já sem e-mail/telefone abertos (LGPD)

    -- Estado do envio (retry pelo job @Scheduled)
    status            VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
    attempts          INT          NOT NULL DEFAULT 0,
    next_attempt_at   TIMESTAMPTZ  DEFAULT now(),
    last_error        TEXT,
    sent_at           TIMESTAMPTZ,

    CONSTRAINT uk_inbound_event_source_key UNIQUE (source, source_event_key),
    CONSTRAINT ck_inbound_event_status
        CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'EXPIRED')),
    CONSTRAINT ck_inbound_event_received_count CHECK (received_count >= 1),
    CONSTRAINT ck_inbound_event_attempts CHECK (attempts >= 0)
);

-- O job só procura o que está pendente e já pode ser tentado
CREATE INDEX ix_inbound_event_pending
    ON inbound_event (next_attempt_at)
    WHERE status = 'PENDING';
