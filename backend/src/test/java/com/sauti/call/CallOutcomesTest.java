package com.sauti.call;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The Calls page and analytics agree on which calls were answered and which were missed. */
class CallOutcomesTest {
    @Test
    void aCallIsMissedOnlyWhenNobodySpokeWithTheCaller() {
        for (var missed : new String[] {"no_answer", "busy", "failed", "canceled", "unanswered", " No_Answer "}) {
            assertThat(CallOutcomes.isMissed(missed)).as(missed).isTrue();
            assertThat(CallOutcomes.isAnswered(missed)).as(missed).isFalse();
        }
        for (var answered : new String[] {"completed", "faq_answered", "booking_made", "transferred", "voicemail", "conversation_closed"}) {
            assertThat(CallOutcomes.isAnswered(answered)).as(answered).isTrue();
            assertThat(CallOutcomes.isMissed(answered)).as(answered).isFalse();
        }
        assertThat(CallOutcomes.isAnswered("active")).isFalse();
        assertThat(CallOutcomes.isMissed("active")).isFalse();
        assertThat(CallOutcomes.isAnswered(null)).isFalse();
    }
}
