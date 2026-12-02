-- FR8 phase 2: when an after-call delivery stops for good, the workspace hears about it once per tool per
-- day (a bell notification and an email), however many deliveries to that tool fail that day.
CREATE TABLE integration_failure_alerts (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    provider VARCHAR(40) NOT NULL,
    alert_day DATE NOT NULL,
    delivery_id UUID NOT NULL,
    call_id UUID NOT NULL,
    provider_name VARCHAR(80) NOT NULL,
    failure_reason VARCHAR(1000),
    recipient_email VARCHAR(254) NOT NULL,
    business_name VARCHAR(200) NOT NULL,
    status VARCHAR(20) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL,
    last_error VARCHAR(1000),
    sent_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_integration_failure_alert UNIQUE (tenant_id, provider, alert_day)
);

CREATE INDEX idx_integration_failure_alerts_due ON integration_failure_alerts(status, next_attempt_at);
