-- FR11 phase 2: warn when a workspace reaches 80% and 100% of its monthly spending cap. One row per
-- workspace, month, cap amount, threshold and audience ('business', or 'platform' with one row per platform
-- admin), so each warning goes out once; raising the cap starts the warnings again for the new amount.
CREATE TABLE spending_cap_alerts (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id),
    cap_month DATE NOT NULL,
    threshold_percent INTEGER NOT NULL,
    audience VARCHAR(20) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    cap_amount NUMERIC(19, 4) NOT NULL,
    spent_amount NUMERIC(19, 4) NOT NULL,
    recipient_email VARCHAR(254),
    business_name VARCHAR(200) NOT NULL,
    status VARCHAR(20) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL,
    last_error VARCHAR(1000),
    sent_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uk_spending_cap_alert UNIQUE (tenant_id, cap_month, cap_amount, threshold_percent, audience, recipient_email)
);

CREATE INDEX idx_spending_cap_alerts_due ON spending_cap_alerts(status, next_attempt_at);
