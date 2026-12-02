package com.sauti.provisioning;

/**
 * A workspace's platform policy refused a paid provider operation. {@link #reason()} says why:
 * {@code not_approved} (pending, suspended, or this capability is off), {@code no_budget} (no positive
 * monthly cap set), {@code currency_mismatch} (the charge is in another currency than the cap) or
 * {@code spending_cap_reached}.
 */
public class ProviderUseBlockedException extends IllegalStateException {
    private final String reason;

    public ProviderUseBlockedException(String reason, String message) {
        super(message);
        this.reason = reason;
    }

    public String reason() { return reason; }

    public boolean spendingCapReached() { return "spending_cap_reached".equals(reason); }
}
