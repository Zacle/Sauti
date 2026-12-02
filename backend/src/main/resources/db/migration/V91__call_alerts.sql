-- FR10 phase 1: the business hears about calls that need a person.
--   missed           an inbound call Sauti could not answer (bell + email)
--   transfer_failed  the caller asked for a person and nobody picked up (bell + email)
--   after_hours      a call after hours that played the closed message or took a message (bell only)
-- Each kind has its own workspace switch; all start on.
ALTER TABLE tenants ADD COLUMN console_missed_call_alerts_enabled BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE tenants ADD COLUMN email_missed_call_alerts_enabled BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE tenants ADD COLUMN console_transfer_alerts_enabled BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE tenants ADD COLUMN email_transfer_alerts_enabled BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE tenants ADD COLUMN console_after_hours_alerts_enabled BOOLEAN NOT NULL DEFAULT TRUE;

-- One row per call and kind, so a call alerts once however many "ended" events arrive. The row is also
-- the email's retry queue. The caller's number is read from the call when the email is sent, not copied
-- here, so the privacy retention run that clears it on the call also keeps it out of later emails.
CREATE TABLE call_alerts (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    call_id UUID NOT NULL,
    kind VARCHAR(30) NOT NULL,
    reason VARCHAR(40),
    recipient_email VARCHAR(254),
    business_name VARCHAR(200) NOT NULL,
    status VARCHAR(20) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL,
    last_error VARCHAR(1000),
    sent_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_call_alert UNIQUE (call_id, kind)
);

CREATE INDEX idx_call_alerts_due ON call_alerts(status, next_attempt_at);
CREATE INDEX idx_call_alerts_tenant_kind ON call_alerts(tenant_id, kind, created_at);
