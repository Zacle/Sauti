package com.sauti.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The month's spend that spending caps and the workspace spending limit compare against. */
class MonthlySpendTest {
    private final UUID tenantId = UUID.randomUUID();
    private final UUID accountId = UUID.randomUUID();

    @Test
    void aProviderCorrectionLowersTheSpendButATopUpDoesNot() {
        var spend = BillingLedgerService.netSpend(List.of(
                entry("debit", "rate_card", "4.00", "USD"),
                entry("credit", "provider_confirmed", "1.50", "USD"),
                entry("credit", "credit", "50.00", "USD"),
                entry("debit", "provider_quote", "2.00", "EUR"),
                entry("debit", "unpriced", null, null)));

        assertThat(spend.get("USD")).isEqualByComparingTo("2.50");
        assertThat(spend.get("EUR")).isEqualByComparingTo("2.00");
        assertThat(spend).hasSize(2);
    }

    private CommunicationLedgerEntry entry(String direction, String basis, String amount, String currency) {
        return new CommunicationLedgerEntry(tenantId, accountId, direction, "voice_call_provider_cost",
                BigDecimal.ONE, "provider_charge", amount == null ? null : new BigDecimal(amount), currency,
                UUID.randomUUID().toString(), "ref", "test", basis, "{}");
    }
}
