package com.sauti.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;

import com.sauti.agent.Agent;
import com.sauti.calendar.BookingService;
import com.sauti.calendar.CalendarAvailabilitySlot;
import com.sauti.calendar.CalendarProvider;
import com.sauti.call.Call;
import com.sauti.call.CallIntakeNoteService;
import com.sauti.llm.LlmToolCall;
import com.sauti.llm.ConversationMessage;
import com.sauti.session.BookingDraft;
import com.sauti.session.CallSessionStore;
import com.sauti.session.ConversationState;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SautiCalendarFulfillmentTest {
    private static final String HOURS = """
            {"wednesday":{"enabled":false,"start":"09:00","end":"17:00"},
             "thursday":{"enabled":true,"start":"09:00","end":"17:00"}}
            """;

    @Test
    void usesTheAgentsConfiguredDurationWhenTheToolOmitsIt() {
        var openHours = """
                {"wednesday":{"enabled":true,"start":"09:00","end":"17:00"}}
                """;
        var slot = new CalendarAvailabilitySlot(
                OffsetDateTime.parse("2026-07-22T15:00:00Z"),
                OffsetDateTime.parse("2026-07-22T15:45:00Z"),
                "15:00"
        );
        var fixture = fixture(openHours, List.of());
        when(fixture.agent.getDefaultBookingDurationMinutes()).thenReturn(45);
        when(fixture.provider.availability(
                fixture.agent, LocalDate.of(2026, 7, 22), 45, java.time.ZoneId.of("UTC")
        )).thenReturn(List.of(slot));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "availability-default-duration",
                "check_availability",
                Map.of("date", "2026-07-22", "time_preference", "15:00")
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("durationMinutes", 45)
                .containsEntry("requestedTimeAvailable", true);
        verify(fixture.provider).availability(
                fixture.agent, LocalDate.of(2026, 7, 22), 45, java.time.ZoneId.of("UTC")
        );
    }

    @Test
    void explainsWhenTheRequestedDayIsClosedAndPreservesTheExactTime() {
        var fixture = fixture(HOURS, List.of());

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "availability-1", "check_availability",
                Map.of("date", "2026-07-22", "time_preference", "15:00", "duration_minutes", 60)
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("status", "closed_by_business_hours")
                .containsEntry("businessOpenOnRequestedDate", false)
                .containsEntry("requestedTime", "15:00")
                .containsEntry("requestedTimeAvailable", false)
                .containsEntry("responseMode", "render_availability_result")
                .doesNotContainKey("spokenResponse");
        @SuppressWarnings("unchecked")
        var nextWindows = (List<Map<String, String>>) result.result().get("nextOpenBusinessWindows");
        assertThat(nextWindows).first().satisfies(window -> assertThat(window)
                .containsEntry("date", "2026-07-23")
                .containsEntry("opens", "09:00")
                .containsEntry("closes", "17:00"));
        verify(fixture.provider, never()).availability(
                fixture.agent, LocalDate.of(2026, 7, 22), 60, java.time.ZoneId.of("UTC")
        );
    }

    @Test
    void identifiesAnExactRequestedSlotWithoutChangingThreePmToFourPm() {
        var openHours = """
                {"wednesday":{"enabled":true,"start":"09:00","end":"17:00"}}
                """;
        var slot = new CalendarAvailabilitySlot(
                OffsetDateTime.parse("2026-07-22T15:00:00Z"),
                OffsetDateTime.parse("2026-07-22T16:00:00Z"),
                "15:00"
        );
        var fixture = fixture(openHours, List.of(slot));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "availability-2", "check_availability",
                Map.of("date", "2026-07-22", "time_preference", "15:00", "duration_minutes", 60)
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("status", "requested_time_available")
                .containsEntry("requestedTime", "15:00")
                .containsEntry("requestedTimeWithinOperatingHours", true)
                .containsEntry("requestedTimeAvailable", true)
                .containsEntry("responseMode", "render_availability_result")
                .doesNotContainKey("spokenResponse");
        @SuppressWarnings("unchecked")
        var matching = (Map<String, String>) result.result().get("matchingSlot");
        assertThat(matching.get("start")).startsWith("2026-07-22T15:00");
    }

    @Test
    void advancesACompleteActiveIntakeStraightFromAvailabilityToBookingReview() {
        var openHours = """
                {"wednesday":{"enabled":true,"start":"09:00","end":"17:00"}}
                """;
        var slot = new CalendarAvailabilitySlot(
                OffsetDateTime.parse("2026-07-22T15:00:00Z"),
                OffsetDateTime.parse("2026-07-22T16:00:00Z"),
                "15:00"
        );
        var fixture = fixture(openHours, List.of(slot));
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", "Friday at 3 p.m.")));
        when(fixture.intakeNotes.notes(fixture.call, "Friday at 3 p.m.")).thenReturn(Map.of(
                "booking_intent", "active",
                "caller_name", "Zachary",
                "appointment_name", "Zachary",
                "caller_phone", "0820110502",
                "service_type", "Men's hairstyle"
        ));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "availability-ready-for-review", "check_availability",
                Map.of("date", "2026-07-22", "time_preference", "15:00", "duration_minutes", 60)
        ));

        assertThat(result.result())
                .containsEntry("status", "requested_time_available")
                .containsEntry("nextTool", "book_slot")
                .containsEntry("nextToolAuthorized", true)
                .doesNotContainKey("spokenResponse");
        @SuppressWarnings("unchecked")
        var arguments = (Map<String, Object>) result.result().get("nextToolArguments");
        assertThat(arguments)
                .containsEntry("appointment_name", "Zachary")
                .containsEntry("caller_phone", "0820110502")
                .containsEntry("service_type", "Men's hairstyle")
                .containsEntry("appointment_at", "2026-07-22T15:00Z")
                .containsEntry("duration_minutes", 60);
        assertThat(result.result().get("instruction").toString())
                .contains("Call book_slot immediately without speaking")
                .contains("without", "asking permission", "wait");
        verify(fixture.callSessionStore).updatePendingBooking(
                eq("call-sid"),
                argThat(draft -> "2026-07-22T15:00Z".equals(draft.confirmedSlot())
                        && draft.durationMinutes() == 60)
        );
    }

    @Test
    void remembersAnAvailableSlotUntilTheCallerProvidesTheLastRequiredField() {
        var openHours = """
                {"wednesday":{"enabled":true,"start":"09:00","end":"17:00"}}
                """;
        var slot = new CalendarAvailabilitySlot(
                OffsetDateTime.parse("2026-07-22T16:00:00Z"),
                OffsetDateTime.parse("2026-07-22T17:00:00Z"),
                "16:00"
        );
        var fixture = fixture(openHours, List.of(slot));
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", "Four in the afternoon.")));
        when(fixture.intakeNotes.notes(fixture.call, "Four in the afternoon.")).thenReturn(Map.of(
                "booking_intent", "active",
                "caller_name", "Zachary",
                "appointment_name", "Zachary",
                "service_type", "Men hairstyle"
        ));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "availability-before-phone", "check_availability",
                Map.of("date", "2026-07-22", "time_preference", "16:00", "duration_minutes", 60)
        ));

        assertThat(result.result())
                .containsEntry("status", "requested_time_available")
                .doesNotContainKeys("nextTool", "nextToolAuthorized", "nextToolArguments")
                .containsEntry("responseMode", "render_availability_result")
                .doesNotContainKey("spokenResponse");
        verify(fixture.callSessionStore).updatePendingBooking(
                eq("call-sid"),
                argThat(draft -> "2026-07-22T16:00Z".equals(draft.confirmedSlot())
                        && draft.callerPhone().isBlank()
                        && draft.reviewToken().isBlank())
        );
    }

    @Test
    void availabilityForAnExistingBookingCannotStartANewBookingReview() {
        var openHours = """
                {"wednesday":{"enabled":true,"start":"09:00","end":"17:00"}}
                """;
        var slot = new CalendarAvailabilitySlot(
                OffsetDateTime.parse("2026-07-22T16:00:00Z"),
                OffsetDateTime.parse("2026-07-22T17:00:00Z"),
                "16:00"
        );
        var fixture = fixture(openHours, List.of(slot));
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", "Move SAT-AB12CD34 to four.")));
        when(fixture.intakeNotes.notes(fixture.call, "Move SAT-AB12CD34 to four.")).thenReturn(Map.of(
                "conversation_state_revision", "8",
                "booking_intent", "active",
                "booking_number", "SAT-AB12CD34",
                "caller_name", "Zachary",
                "appointment_name", "Zachary",
                "caller_phone", "0105752441",
                "service_type", "Men hairstyle",
                "preferred_day", "2026-07-22",
                "preferred_time", "16:00"
        ));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "reschedule-availability", "check_availability",
                Map.of("date", "2026-07-22", "time_preference", "16:00", "duration_minutes", 60)
        ));

        assertThat(result.result())
                .containsEntry("status", "requested_time_available")
                .doesNotContainKeys("nextTool", "nextToolAuthorized", "nextToolArguments");
        verify(fixture.callSessionStore).updatePendingBooking(
                eq("call-sid"),
                argThat(draft -> "2026-07-22T16:00Z".equals(draft.confirmedSlot()))
        );
    }

    @Test
    void aSlowAvailabilityResultCannotOverwriteANewerCallerTime() {
        var openHours = """
                {"wednesday":{"enabled":true,"start":"09:00","end":"17:00"}}
                """;
        var staleSlot = new CalendarAvailabilitySlot(
                OffsetDateTime.parse("2026-07-22T16:00:00Z"),
                OffsetDateTime.parse("2026-07-22T17:00:00Z"),
                "16:00"
        );
        var fixture = fixture(openHours, List.of(staleSlot));
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", "Actually, make that two.")));
        when(fixture.intakeNotes.notes(fixture.call, "Actually, make that two.")).thenReturn(Map.of(
                "conversation_state_revision", "7",
                "booking_intent", "active",
                "booking_subject", "self",
                "caller_name", "Zachary",
                "appointment_name", "Zachary",
                "caller_phone", "0105752441",
                "service_type", "Men hairstyle",
                "preferred_day", "2026-07-22",
                "preferred_time", "14:00"
        ));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "stale-availability", "check_availability",
                Map.of("date", "2026-07-22", "time_preference", "16:00", "duration_minutes", 60)
        ));

        assertThat(result.result())
                .containsEntry("status", "requested_time_available")
                .doesNotContainKeys("nextTool", "nextToolAuthorized", "nextToolArguments");
        verify(fixture.callSessionStore, never()).updatePendingBooking(eq("call-sid"), any());
    }

    @Test
    void doesNotStartABookingReviewForAnAvailabilityOnlyQuestion() {
        var openHours = """
                {"wednesday":{"enabled":true,"start":"09:00","end":"17:00"}}
                """;
        var slot = new CalendarAvailabilitySlot(
                OffsetDateTime.parse("2026-07-22T15:00:00Z"),
                OffsetDateTime.parse("2026-07-22T16:00:00Z"),
                "15:00"
        );
        var fixture = fixture(openHours, List.of(slot));
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", "Is Wednesday at 3 p.m. available?")));
        when(fixture.intakeNotes.notes(fixture.call, "Is Wednesday at 3 p.m. available?"))
                .thenReturn(Map.of());

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "availability-information-only", "check_availability",
                Map.of("date", "2026-07-22", "time_preference", "15:00", "duration_minutes", 60)
        ));

        assertThat(result.result())
                .containsEntry("status", "requested_time_available")
                .doesNotContainKey("nextTool")
                .containsEntry("responseMode", "render_availability_result")
                .doesNotContainKey("spokenResponse");
    }

    @Test
    void excludesAnExistingSautiBookingAndReturnsNearbyAlternatives() {
        var openHours = """
                {"wednesday":{"enabled":true,"start":"09:00","end":"17:00"}}
                """;
        var occupied = new CalendarAvailabilitySlot(
                OffsetDateTime.parse("2026-07-22T12:00:00Z"),
                OffsetDateTime.parse("2026-07-22T13:00:00Z"),
                "12:00"
        );
        var alternative = new CalendarAvailabilitySlot(
                OffsetDateTime.parse("2026-07-22T13:00:00Z"),
                OffsetDateTime.parse("2026-07-22T14:00:00Z"),
                "13:00"
        );
        var fixture = fixture(openHours, List.of(occupied, alternative));
        when(fixture.bookingService.localOccupiedSlots(any(), any(), any(), any()))
                .thenReturn(List.of(occupied));
        when(fixture.bookingService.excludeLocalConflicts(any(), any()))
                .thenReturn(List.of(alternative));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "availability-local-conflict", "check_availability",
                Map.of("date", "2026-07-22", "time_preference", "12:00", "duration_minutes", 60)
        ));

        assertThat(result.result())
                .containsEntry("status", "requested_time_unavailable")
                .containsEntry("requestedTimeAvailable", false)
                .containsEntry("totalAvailableSlots", 1)
                .containsEntry("responseMode", "render_availability_result")
                .doesNotContainKey("spokenResponse");
        @SuppressWarnings("unchecked")
        var slots = (List<Map<String, String>>) result.result().get("slots");
        assertThat(slots).singleElement().satisfies(slot ->
                assertThat(slot.get("start")).startsWith("2026-07-22T13:00")
        );
    }

    @Test
    void acceptsLanguageIndependentNormalizedNoonRequest() {
        var openHours = """
                {"wednesday":{"enabled":true,"start":"09:00","end":"17:00"}}
                """;
        var slot = new CalendarAvailabilitySlot(
                OffsetDateTime.parse("2026-07-22T12:00:00Z"),
                OffsetDateTime.parse("2026-07-22T13:00:00Z"),
                "12:00"
        );
        var fixture = fixture(openHours, List.of(slot));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "availability-midi", "check_availability",
                Map.of("date", "2026-07-22", "time_preference", "12:00", "duration_minutes", 60)
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("status", "requested_time_available")
                .containsEntry("requestedTime", "12:00")
                .containsEntry("requestedTimeAvailable", true);
    }

    @Test
    void rejectsARequestThatWouldEndAfterClosingWithoutCallingGoogle() {
        var openHours = """
                {"wednesday":{"enabled":true,"start":"09:00","end":"17:00"}}
                """;
        var fixture = fixture(openHours, List.of());

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "availability-closing", "check_availability",
                Map.of("date", "2026-07-22", "time_preference", "17:00", "duration_minutes", 60)
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("status", "outside_business_hours")
                .containsEntry("requestedTime", "17:00")
                .containsEntry("requestedTimeWithinOperatingHours", false)
                .containsEntry("requestedTimeAvailable", false);
        verify(fixture.provider, never()).availability(
                fixture.agent, LocalDate.of(2026, 7, 22), 60, java.time.ZoneId.of("UTC")
        );
    }

    @Test
    void enforcesPromptHoursWhenTheStructuredScheduleWasLeftAsAlways() {
        var fixture = fixture("always", List.of());
        when(fixture.agent.getSystemPrompt()).thenReturn("""
                - Hours: Mon 09:00-17:00; Wed 09:00-17:00; Thu 09:00-17:00 (Africa/Nairobi)
                """);

        var closingTime = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "availability-closing-prompt", "check_availability",
                Map.of("date", "2026-07-22", "time_preference", "17:00", "duration_minutes", 60)
        ));
        var saturday = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "availability-saturday-prompt", "check_availability",
                Map.of("date", "2026-07-25", "time_preference", "12:00", "duration_minutes", 60)
        ));

        assertThat(closingTime.result()).containsEntry("status", "outside_business_hours");
        assertThat(saturday.result()).containsEntry("status", "closed_by_business_hours");
        verify(fixture.provider, never()).availability(
                fixture.agent, LocalDate.of(2026, 7, 22), 60, java.time.ZoneId.of("UTC")
        );
        verify(fixture.provider, never()).availability(
                fixture.agent, LocalDate.of(2026, 7, 25), 60, java.time.ZoneId.of("UTC")
        );
    }

    @Test
    void savesBookingLocallyWhenGoogleCredentialIsUnavailable() {
        var fixture = fixture(HOURS, List.of());
        when(fixture.agent.getCalendarProvider()).thenReturn("Google Calendar");
        var booking = mock(com.sauti.calendar.Booking.class);
        when(booking.getId()).thenReturn(java.util.UUID.randomUUID());
        when(booking.getBookingReference()).thenReturn("SAT-AB12CD34");
        when(booking.getAppointmentAt()).thenReturn(OffsetDateTime.parse("2026-07-23T12:00:00Z"));
        when(booking.getCalendarSyncStatus()).thenReturn("pending_owner_action");
        when(fixture.bookingService.create(any(), any())).thenReturn(booking);

        var arguments = new java.util.LinkedHashMap<String, Object>();
        arguments.put("appointment_at", "2026-07-23T12:00:00Z");
        arguments.put("caller_name", "Zachary");
        arguments.put("caller_phone", "01115753441");
        arguments.put("caller_email", "zachary.123@gmail.com");
        arguments.put("service_type", "Consultation");
        arguments.put("duration_minutes", 75);
        arguments.put("customer_details", Map.of("preferred_staff", "any available staff"));
        arguments.put("review_action", "prepare_review");
        var review = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "booking-review", "book_slot", Map.copyOf(arguments)
        ));

        assertThat(review.success()).isTrue();
        assertThat(review.result())
                .containsEntry("status", "booking_review_required")
                .containsEntry("bookingCreated", false)
                .containsEntry("responseMode", "render_booking_full_review")
                .doesNotContainKey("spokenResponse")
                .doesNotContainKey("callerGuidanceInstruction");
        @SuppressWarnings("unchecked")
        var reviewFields = (Map<String, Object>) review.result().get("bookingReview");
        assertThat(reviewFields)
                .containsEntry("callerName", "Zachary")
                .containsEntry(
                        "callerPhoneDigits",
                        List.of("0", "1", "1", "1", "5", "7", "5", "3", "4", "4", "1")
                )
                .containsEntry("callerEmail", "zachary.123@gmail.com")
                .containsEntry("durationMinutes", 75)
                .containsEntry("customerDetails", Map.of("preferred_staff", "any available staff"));
        verify(fixture.callSessionStore).updatePendingBooking(
                eq("call-sid"),
                argThat(draft -> review.result().get("reviewToken").equals(draft.reviewToken()))
        );
        verifyNoInteractions(fixture.bookingService);

        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", "Everything is correct.")));
        arguments.put("review_token", review.result().get("reviewToken"));
        arguments.put("review_action", "approve_review");
        approveLatestReview(fixture);
        when(fixture.callSessionStore.pendingBooking("call-sid")).thenReturn(java.util.Optional.of(
                new BookingDraft(
                        "Zachary", "Consultation", "zachary.123@gmail.com", "2026-07-23T12:00:00Z",
                        "01115753441", true, review.result().get("reviewToken").toString(), 75
                )
        ));
        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "booking-without-google", "book_slot", Map.copyOf(arguments)
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("status", "booking_saved_pending_calendar")
                .containsEntry("bookingNumber", "SAT-AB12CD34")
                .containsEntry("calendarSynced", false)
                .containsEntry("responseMode", "render_booking_success")
                .doesNotContainKey("spokenResponse")
                .doesNotContainKey("callerGuidanceInstruction");
    }

    @Test
    void reportsACommitTimeSlotConflictAsAvailabilityInsteadOfATechnicalFailure() {
        var fixture = fixture(HOURS, List.of());
        var arguments = new java.util.LinkedHashMap<String, Object>();
        arguments.put("appointment_at", "2026-08-03T17:00:00Z");
        arguments.put("appointment_name", "Zachary");
        arguments.put("caller_phone", "0115652441");
        arguments.put("service_type", "Beginner");
        arguments.put("duration_minutes", 60);
        arguments.put("customer_details", Map.of("fitness_goal", "Build muscle"));
        arguments.put("review_action", "prepare_review");
        var review = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "slot-conflict-review", "book_slot", Map.copyOf(arguments)
        ));
        arguments.put("review_token", review.result().get("reviewToken"));
        arguments.put("review_action", "approve_review");
        approveLatestReview(fixture);
        when(fixture.bookingService.create(any(), any()))
                .thenThrow(new com.sauti.calendar.BookingSlotUnavailableException());

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "slot-conflict-save", "book_slot", Map.copyOf(arguments)
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("status", "slot_no_longer_available")
                .containsEntry("bookingCreated", false)
                .containsEntry("responseMode", "render_slot_no_longer_available");
        assertThat(result.result().get("instruction").toString())
                .contains("caller's current language", "check live availability")
                .doesNotContain("technical failure");
    }

    @Test
    void bookingReviewContractIsIndependentOfCallerLanguage() {
        var fixture = fixture(HOURS, List.of());
        when(fixture.call.getLanguageDetected()).thenReturn("ja-JP");
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", "予約をお願いします。")));

        var review = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "language-neutral-review", "book_slot", Map.of(
                        "appointment_at", "2026-08-03T14:00:00Z",
                        "appointment_name", "Zachary",
                        "caller_phone", "0115752441",
                        "service_type", "初心者クラス",
                        "duration_minutes", 60,
                        "customer_details", Map.of("Fitness Goal", "perte de poids"),
                        "review_action", "prepare_review"
                )
        ));

        assertThat(review.success()).isTrue();
        assertThat(review.result())
                .containsEntry("status", "booking_review_required")
                .containsEntry("bookingCreated", false)
                .containsEntry("responseMode", "render_booking_full_review")
                .doesNotContainKey("spokenResponse");
        @SuppressWarnings("unchecked")
        var fields = (Map<String, Object>) review.result().get("bookingReview");
        assertThat(fields)
                .containsEntry("service", "初心者クラス")
                .containsEntry("appointmentLocalDate", "2026-08-03")
                .containsEntry("appointmentLocalTime", "14:00")
                .containsEntry(
                        "callerPhoneDigits",
                        List.of("0", "1", "1", "5", "7", "5", "2", "4", "4", "1")
                );
        assertThat(review.result().get("instruction").toString())
                .contains("caller's current language", "caller approves");
    }

    @Test
    void semanticNameStateOverridesARawModelBookingArgumentInAnyLanguage() {
        var fixture = fixture(HOURS, List.of());
        var latest = "lundi trois août";
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", latest)));
        when(fixture.intakeNotes.notes(fixture.call, latest)).thenReturn(Map.of(
                "conversation_state_revision", "7",
                "booking_subject", "self",
                "booking_intent", "active",
                "caller_name", "Zachary",
                "appointment_name", "Zachary"
        ));

        var review = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "structured-name-review", "book_slot", Map.of(
                        "appointment_at", "2026-08-03T13:00:00Z",
                        "appointment_name", "mon nom c'est zachary",
                        "caller_phone", "0115752441",
                        "service_type", "standard",
                        "duration_minutes", 60,
                        "review_action", "prepare_review"
                )
        ));

        @SuppressWarnings("unchecked")
        var fields = (Map<String, Object>) review.result().get("bookingReview");
        assertThat(fields)
                .containsEntry("callerName", "Zachary")
                .doesNotContainValue("mon nom c'est zachary");
    }

    @Test
    void usesTheAppointmentRecipientsNameInsteadOfThePersonSpeaking() {
        var fixture = fixture(HOURS, List.of());
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", "Alexandra")));
        when(fixture.intakeNotes.notes(fixture.call, "Alexandra")).thenReturn(Map.of(
                "caller_name", "Zachary",
                "booking_for_relation", "wife",
                "appointment_name", "Alexandra",
                "service_type", "A woman hairstyle"
        ));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "wife-booking-review", "book_slot", Map.of(
                        "appointment_at", "2026-07-23T13:00:00Z",
                        "appointment_name", "Alexandra",
                        "caller_phone", "0105753441",
                        "service_type", "Women hairstyle"
                )
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result()).containsEntry("status", "booking_review_required");
        @SuppressWarnings("unchecked")
        var fields = (Map<String, Object>) result.result().get("bookingReview");
        assertThat(fields)
                .containsEntry("callerName", "Alexandra")
                .doesNotContainValue("Zachary");
    }

    @Test
    void refusesToUseTheSpeakersNameWhenTheThirdPartyNameIsStillMissing() {
        var fixture = fixture(HOURS, List.of());
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", "I am booking for my wife.")));
        when(fixture.intakeNotes.notes(fixture.call, "I am booking for my wife.")).thenReturn(Map.of(
                "caller_name", "Zachary",
                "booking_for_relation", "wife"
        ));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "wife-name-missing", "book_slot", Map.of(
                        "appointment_at", "2026-07-23T13:00:00Z",
                        "caller_name", "Zachary",
                        "caller_phone", "0105753441",
                        "service_type", "Women hairstyle"
                )
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("status", "missing_required_information")
                .containsEntry("nextMissingField", "appointment_name");
        verifyNoInteractions(fixture.bookingService);
    }

    @Test
    void normalizesARealtimeLocalAppointmentUsingTheBusinessTimezone() {
        var fixture = fixture(HOURS, List.of());
        when(fixture.agent.getTimezone()).thenReturn("Africa/Cairo");

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "local-time-review", "book_slot", Map.of(
                        "appointment_at", "2026-07-23T13:00:00",
                        "appointment_name", "Alexandra",
                        "caller_phone", "0105753441",
                        "service_type", "Women hairstyle"
                )
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result()).containsEntry("status", "booking_review_required");
        @SuppressWarnings("unchecked")
        var review = (Map<String, Object>) result.result().get("bookingReview");
        assertThat(review).containsEntry("appointmentAt", "2026-07-23T13:00+03:00");
    }

    @Test
    void requiresARealApprovalAfterTheServerGeneratedReview() {
        var fixture = fixture(HOURS, List.of());
        var arguments = new java.util.LinkedHashMap<String, Object>();
        arguments.put("appointment_at", "2026-07-23T13:00:00Z");
        arguments.put("caller_name", "Alexandra");
        arguments.put("caller_phone", "0105753441");
        arguments.put("service_type", "Women hairstyle");
        arguments.put("review_action", "prepare_review");
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", "Alexandra")));
        var review = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "review-before-confusion", "book_slot", Map.copyOf(arguments)
        ));
        arguments.put("review_token", review.result().get("reviewToken"));

        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", "What do you want me to do?")));
        arguments.put("review_action", "correct_review");
        var notApproved = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "not-an-approval", "book_slot", Map.copyOf(arguments)
        ));

        assertThat(notApproved.success()).isTrue();
        assertThat(notApproved.result())
                .containsEntry("status", "booking_review_decision_required")
                .containsEntry("bookingCreated", false)
                .containsEntry("nextTool", ConversationStateTool.NAME);
        verifyNoInteractions(fixture.bookingService);

        var booking = mock(com.sauti.calendar.Booking.class);
        when(booking.getId()).thenReturn(java.util.UUID.randomUUID());
        when(booking.getBookingReference()).thenReturn("SAT-WIFEOK");
        when(booking.getAppointmentAt()).thenReturn(OffsetDateTime.parse("2026-07-23T13:00:00Z"));
        when(booking.getCalendarSyncStatus()).thenReturn("not_configured");
        when(fixture.bookingService.create(any(), any())).thenReturn(booking);
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", "Yes, it is.")));
        var reviewToken = arguments.get("review_token");
        when(fixture.callSessionStore.pendingBooking("call-sid")).thenReturn(java.util.Optional.of(
                new BookingDraft(
                        "Alexandra", "Women hairstyle", "", "2026-07-23T13:00:00Z",
                        "0105753441", true, reviewToken.toString(), 60
                )
        ));
        arguments.clear();
        arguments.put("review_token", reviewToken);
        arguments.put("appointment_name", "Zachary");
        arguments.put("review_action", "approve_review");
        approveLatestReview(fixture);
        var approved = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "actual-approval", "book_slot", Map.copyOf(arguments)
        ));

        assertThat(approved.result())
                .containsEntry("bookingCreated", true)
                .containsEntry("bookingNumber", "SAT-WIFEOK");
        verify(fixture.bookingService).create(any(), argThat(request ->
                "Alexandra".equals(request.callerName())
        ));
    }

    @Test
    void semanticPausedIntentBlocksBookingRegardlessOfCallerLanguageOrToolArguments() {
        var fixture = fixture(HOURS, List.of());
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", "Daha sonra tekrar arayacagim.")));
        when(fixture.intakeNotes.notes(fixture.call, "Daha sonra tekrar arayacagim."))
                .thenReturn(Map.of(
                        "conversation_state_revision", "5",
                        "booking_subject", "self",
                        "booking_intent", "paused",
                        "caller_name", "Zachary",
                        "appointment_name", "Zachary"
                ));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "stale-booking-call", "book_slot", Map.of(
                        "appointment_at", "2026-07-23T13:00:00Z",
                        "appointment_name", "Zachary",
                        "caller_phone", "0105753441",
                        "service_type", "Men hairstyle",
                        "review_token", "stale-model-token"
                )
        ));

        assertThat(result.result())
                .containsEntry("status", "booking_paused_by_caller")
                .containsEntry("bookingCreated", false);
        verifyNoInteractions(fixture.bookingService);
    }

    @Test
    void semanticReviewDecisionAuthorizesBookingWithoutMatchingAnApprovalPhrase() {
        var fixture = fixture(HOURS, List.of());
        var stateBeforeReview = Map.of(
                "conversation_state_revision", "8",
                "booking_subject", "self",
                "booking_intent", "active",
                "caller_name", "Zachary",
                "appointment_name", "Zachary"
        );
        var approvedState = new java.util.LinkedHashMap<>(stateBeforeReview);
        approvedState.put("conversation_state_revision", "9");
        approvedState.put("review_decision", "approved");
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", "\u540c\u610f\u4e86\u3002")));
        when(fixture.intakeNotes.notes(fixture.call, "\u540c\u610f\u4e86\u3002"))
                .thenReturn(stateBeforeReview, Map.copyOf(approvedState));

        var arguments = new java.util.LinkedHashMap<String, Object>();
        arguments.put("appointment_at", "2026-07-23T13:00:00Z");
        arguments.put("appointment_name", "Zachary");
        arguments.put("caller_phone", "0105753441");
        arguments.put("service_type", "Men hairstyle");
        var review = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "semantic-review", "book_slot", Map.copyOf(arguments)
        ));

        var booking = mock(com.sauti.calendar.Booking.class);
        when(booking.getId()).thenReturn(java.util.UUID.randomUUID());
        when(booking.getBookingReference()).thenReturn("SAT-SEMANTIC");
        when(booking.getAppointmentAt()).thenReturn(OffsetDateTime.parse("2026-07-23T13:00:00Z"));
        when(booking.getCalendarSyncStatus()).thenReturn("not_configured");
        when(fixture.bookingService.create(any(), any())).thenReturn(booking);
        var approved = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "semantic-approved", "book_slot", Map.of("review_token", review.result().get("reviewToken"))
        ));

        assertThat(approved.result())
                .containsEntry("bookingCreated", true)
                .containsEntry("bookingNumber", "SAT-SEMANTIC");
        verify(fixture.bookingService).create(any(), argThat(request ->
                "Zachary".equals(request.callerName())
        ));
    }

    @Test
    void restoresTheServerReviewTokenAndRequestsSemanticInterpretationInsteadOfRepeatingTheReview() {
        var fixture = fixture(HOURS, List.of());
        var latest = "Everything is right.";
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", latest)));
        when(fixture.intakeNotes.notes(fixture.call, latest)).thenReturn(Map.of(
                "conversation_state_revision", "12",
                "booking_subject", "self",
                "booking_intent", "active",
                "caller_name", "Zachary",
                "appointment_name", "Zachary"
        ));
        var arguments = Map.<String, Object>of(
                "appointment_at", "2026-07-23T10:00:00Z",
                "appointment_name", "Zachary",
                "caller_phone", "0105752443",
                "service_type", "Men hairstyle"
        );
        var review = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "initial-review", "book_slot", arguments
        ));
        var reviewToken = review.result().get("reviewToken").toString();
        when(fixture.callSessionStore.pendingBooking("call-sid")).thenReturn(java.util.Optional.of(
                new BookingDraft(
                        "Zachary", "Men hairstyle", "", "2026-07-23T10:00:00Z",
                        "0105752443", true, reviewToken, 60
                )
        ));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "model-dropped-token", "book_slot", Map.of()
        ));

        assertThat(result.result())
                .containsEntry("status", "booking_review_decision_required")
                .containsEntry("nextAction", "use_business_tool")
                .containsEntry("nextTool", ConversationStateTool.NAME)
                .containsEntry("nextToolAuthorized", true)
                .doesNotContainKeys("spokenResponse", "bookingReview", "reviewToken");
        verifyNoInteractions(fixture.bookingService);
    }

    @Test
    void acceptsASchemaConstrainedManagedApprovalOfTheSignedReview() {
        var fixture = fixture(HOURS, List.of());
        var latest = "Tout est correct.";
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", latest)));
        when(fixture.intakeNotes.notes(fixture.call, latest)).thenReturn(Map.of(
                "conversation_state_revision", "13",
                "booking_subject", "self",
                "booking_intent", "active",
                "caller_name", "Zachary",
                "appointment_name", "Zachary"
        ));
        var arguments = Map.<String, Object>of(
                "appointment_at", "2026-07-23T10:00:00Z",
                "appointment_name", "Zachary",
                "caller_phone", "0105752443",
                "service_type", "Men hairstyle"
        );
        var review = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "initial-approved-review", "book_slot", arguments
        ));
        var reviewToken = review.result().get("reviewToken").toString();
        when(fixture.callSessionStore.pendingBooking("call-sid")).thenReturn(java.util.Optional.of(
                new BookingDraft(
                        "Zachary", "Men hairstyle", "", "2026-07-23T10:00:00Z",
                        "0105752443", true, reviewToken, 60
                )
        ));
        when(fixture.tool.confirmationPolicy()).thenReturn(ToolConfirmationPolicy.VERIFIED_REVIEW);
        when(fixture.tool.actionEffect()).thenReturn(ToolActionEffect.DATA_WRITE);
        when(fixture.tool.getFulfillmentType()).thenReturn("sauti_calendar");
        var booking = mock(com.sauti.calendar.Booking.class);
        when(booking.getId()).thenReturn(java.util.UUID.randomUUID());
        when(booking.getBookingReference()).thenReturn("SAT-DIRECTOK");
        when(booking.getAppointmentAt()).thenReturn(OffsetDateTime.parse("2026-07-23T10:00:00Z"));
        when(booking.getCalendarSyncStatus()).thenReturn("not_configured");
        when(fixture.bookingService.create(any(), any())).thenReturn(booking);
        var providerCall = new LlmToolCall(
                "managed-approved-review", "book_slot", Map.of(
                        "review_action", "approve_review",
                        "question_handling", "ready_for_action"
                )
        );
        var verifiedCall = new ToolActionPolicy().businessCall(fixture.tool, providerCall);

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, verifiedCall);

        assertThat(result.result())
                .containsEntry("status", "booking_saved_locally")
                .containsEntry("bookingCreated", true)
                .containsEntry("bookingNumber", "SAT-DIRECTOK");
        verify(fixture.bookingService).create(any(), any());
    }

    @Test
    void requiresTemplateSpecificCustomerDetailsBeforeCreatingBooking() {
        var fixture = fixture(HOURS, List.of());
        when(fixture.agent.getBookingRequiredFields()).thenReturn(List.of(
                "caller_name", "caller_phone", "service_type", "appointment_at",
                "patient_date_of_birth", "insurance_member_number"
        ));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "booking-missing-vertical-field", "book_slot",
                Map.of(
                        "appointment_at", "2026-07-23T12:00:00Z",
                        "caller_name", "Zachary",
                        "caller_phone", "01115753441",
                        "service_type", "Consultation"
                )
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("status", "missing_required_information")
                .containsEntry("bookingCreated", false)
                .containsEntry("nextMissingField", "patient_date_of_birth")
                .containsEntry("remainingMissingFieldCount", 2);
        assertThat(result.result()).doesNotContainKey("missingFields");
        verifyNoInteractions(fixture.bookingService);
    }

    @Test
    void requiresANewReviewWhenTheCallerCorrectsAReviewedDetail() {
        var fixture = fixture(HOURS, List.of());
        var arguments = new java.util.LinkedHashMap<String, Object>();
        arguments.put("appointment_at", "2026-07-23T12:00:00Z");
        arguments.put("caller_name", "Zachary");
        arguments.put("caller_phone", "01115753441");
        arguments.put("caller_email", "wrong@example.com");
        arguments.put("service_type", "Men hairstyle");
        arguments.put("review_action", "prepare_review");
        var first = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "review-before-correction", "book_slot", Map.copyOf(arguments)
        ));

        arguments.put("caller_email", "zachary.123@gmail.com");
        arguments.put("review_token", first.result().get("reviewToken"));
        arguments.put("review_action", "correct_review");
        correctLatestReview(fixture);
        var corrected = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "review-after-correction", "book_slot", Map.copyOf(arguments)
        ));

        assertThat(corrected.result())
                .containsEntry("status", "booking_review_required")
                .containsEntry("bookingCreated", false);
        assertThat(corrected.result().get("reviewToken"))
                .isNotEqualTo(first.result().get("reviewToken"));
        assertThat(corrected.result())
                .containsEntry("responseMode", "render_booking_correction_review")
                .containsEntry("changedFields", List.of("caller_email"))
                .doesNotContainKey("spokenResponse");
        @SuppressWarnings("unchecked")
        var correctedFields = (Map<String, Object>) corrected.result().get("bookingReview");
        assertThat(correctedFields).containsEntry("callerEmail", "zachary.123@gmail.com");
        verifyNoInteractions(fixture.bookingService);
    }

    @Test
    void usesTheCallersExactLatestPhoneDigitsInsteadOfModelReconstruction() {
        var fixture = fixture(HOURS, List.of());
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage(
                        "user", "Of course, my number is 0111-575-3441."
                )));
        when(fixture.intakeNotes.notes(
                fixture.call, "Of course, my number is 0111-575-3441."
        )).thenReturn(Map.of("caller_name", "Akari"));
        var arguments = new java.util.LinkedHashMap<String, Object>();
        arguments.put("appointment_at", "2026-07-23T12:00:00Z");
        arguments.put("caller_name", "Zachary");
        arguments.put("caller_phone", "011175753441");
        arguments.put("service_type", "Men hairstyle");
        arguments.put("review_action", "prepare_review");

        var first = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "exact-phone-review", "book_slot", Map.copyOf(arguments)
        ));

        @SuppressWarnings("unchecked")
        var firstFields = (Map<String, Object>) first.result().get("bookingReview");
        assertThat(firstFields)
                .containsEntry("callerName", "Akari")
                .containsEntry(
                        "callerPhoneDigits",
                        List.of("0", "1", "1", "1", "5", "7", "5", "3", "4", "4", "1")
                )
                .doesNotContainValue("Zachary");

        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage(
                        "user", "Actually, the corrected number is 0115753441."
                )));
        arguments.put("caller_name", "Akari");
        arguments.put("review_token", first.result().get("reviewToken"));
        arguments.put("caller_phone", "011157543441");
        arguments.put("review_action", "correct_review");
        correctLatestReview(fixture);
        var correction = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "exact-phone-correction", "book_slot", Map.copyOf(arguments)
        ));

        assertThat(correction.result())
                .containsEntry("correctionReview", true)
                .containsEntry("changedFields", List.of("caller_phone"))
                .containsEntry("responseMode", "render_booking_correction_review")
                .doesNotContainKey("spokenResponse");
        @SuppressWarnings("unchecked")
        var correctionFields = (Map<String, Object>) correction.result().get("bookingReview");
        assertThat(correctionFields)
                .containsEntry(
                        "callerPhoneDigits",
                        List.of("0", "1", "1", "5", "7", "5", "3", "4", "4", "1")
                );

        var booking = mock(com.sauti.calendar.Booking.class);
        when(booking.getId()).thenReturn(java.util.UUID.randomUUID());
        when(booking.getBookingReference()).thenReturn("SAT-PHONEOK");
        when(booking.getAppointmentAt()).thenReturn(OffsetDateTime.parse("2026-07-23T12:00:00Z"));
        when(booking.getCalendarSyncStatus()).thenReturn("not_configured");
        when(fixture.bookingService.create(any(), any())).thenReturn(booking);
        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage("user", "It is okay.")));
        arguments.put("review_token", correction.result().get("reviewToken"));
        arguments.put("caller_phone", "011157543441");
        arguments.put("review_action", "approve_review");
        approveLatestReview(fixture);
        when(fixture.callSessionStore.pendingBooking("call-sid")).thenReturn(java.util.Optional.of(
                new BookingDraft(
                        "Akari", "Men hairstyle", "", "2026-07-23T12:00:00Z",
                        "0115753441", true, correction.result().get("reviewToken").toString(), 60
                )
        ));
        var booked = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "book-after-phone-approval", "book_slot", Map.copyOf(arguments)
        ));

        assertThat(booked.result()).containsEntry("bookingCreated", true);
        verify(fixture.bookingService).create(any(), argThat(request ->
                "0115753441".equals(request.callerPhone()) && "Akari".equals(request.callerName())
        ));
    }

    @Test
    void phoneCorrectionCannotApproveAndSaveThePreviouslyReviewedNumber() {
        var fixture = fixture(HOURS, List.of());
        var arguments = new java.util.LinkedHashMap<String, Object>();
        arguments.put("appointment_at", "2026-08-05T13:00:00Z");
        arguments.put("caller_name", "Zachary");
        arguments.put("caller_phone", "07552331");
        arguments.put("service_type", "Beginner");
        arguments.put("review_action", "prepare_review");

        var first = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "incorrect-phone-review", "book_slot", Map.copyOf(arguments)
        ));

        when(fixture.callSessionStore.conversationHistory("call-sid"))
                .thenReturn(List.of(new ConversationMessage(
                        "user", "The corrected complete number is 0115752331."
                )));
        arguments.put("review_token", first.result().get("reviewToken"));
        arguments.put("caller_phone", "0115752331");
        // Reproduce the unsafe provider classification from the supplied call:
        // a correction must never be allowed to approve the preceding review.
        arguments.put("review_action", "approve_review");
        when(fixture.intakeNotes.notes(eq(fixture.call), any())).thenReturn(Map.of(
                "conversation_state_revision", "9",
                "review_decision", "approved",
                "caller_phone", "0115752331"
        ));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "misclassified-phone-correction", "book_slot", Map.copyOf(arguments)
        ));

        assertThat(result.result())
                .containsEntry("status", "booking_review_required")
                .containsEntry("bookingCreated", false)
                .containsEntry("correctionReview", true)
                .containsEntry("changedFields", List.of("caller_phone"));
        @SuppressWarnings("unchecked")
        var fields = (Map<String, Object>) result.result().get("bookingReview");
        assertThat(fields).containsEntry(
                "callerPhoneDigits",
                List.of("0", "1", "1", "5", "7", "5", "2", "3", "3", "1")
        );
        verifyNoInteractions(fixture.bookingService);
    }

    @Test
    void answersBusinessHoursDeterministicallyWithoutQueryingCalendarSlots() {
        var fixture = fixture("always", List.of());
        when(fixture.call.getLanguageDetected()).thenReturn("fr");
        when(fixture.agent.getSystemPrompt()).thenReturn("""
                - Hours: Mon 09:00-17:00; Wed 09:00-17:00; Thu 09:00-17:00 (Africa/Nairobi)
                """);

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "business-hours", "get_business_hours", Map.of()
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result()).containsEntry("status", "business_hours");
        assertThat(result.result().get("schedule").toString())
                .contains("Monday 09:00-17:00")
                .contains("Saturday closed", "Sunday closed");
        verifyNoInteractions(fixture.provider);
    }

    @Test
    void convertsAProviderOutageIntoAControlledSuccessfulDecision() {
        var openHours = """
                {"wednesday":{"enabled":true,"start":"09:00","end":"17:00"}}
                """;
        var fixture = fixture(openHours, List.of());
        when(fixture.provider.availability(
                fixture.agent, LocalDate.of(2026, 7, 22), 60, java.time.ZoneId.of("UTC")
        )).thenThrow(new IllegalStateException("upstream unavailable"));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "availability-outage", "check_availability",
                Map.of("date", "2026-07-22", "time_preference", "12:00", "duration_minutes", 60)
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("status", "calendar_temporarily_unavailable")
                .containsEntry("calendarLive", false)
                .containsEntry("requestedTime", "12:00")
                .containsEntry("availabilityConfirmed", false)
                .containsEntry("retryRecommended", true)
                .containsEntry("responseMode", "render_calendar_unavailable")
                .doesNotContainKeys(
                        "spokenResponse",
                        "requestedTimeAvailable",
                        "nextOpenBusinessWindows"
                );
        assertThat(result.result().get("instruction").toString())
                .contains("same request again")
                .contains("Do not name, infer, or offer another date or time");
    }

    @Test
    void asksForAMissingDateWithoutNeedingAnotherModelResponse() {
        var fixture = fixture(HOURS, List.of());

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "availability-missing-date", "check_availability",
                Map.of("time_preference", "15:00", "duration_minutes", 60)
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("status", "needs_date")
                .containsEntry("responseMode", "request_booking_date")
                .doesNotContainKey("spokenResponse");
        verifyNoInteractions(fixture.provider);
    }

    @Test
    void rescheduleReturnsTheCustomerFacingFactualOutcome() {
        var fixture = fixture(HOURS, List.of());
        var existing = mock(com.sauti.calendar.Booking.class);
        var updated = mock(com.sauti.calendar.Booking.class);
        var bookingId = java.util.UUID.randomUUID();
        when(existing.getId()).thenReturn(bookingId);
        when(existing.getCallerPhone()).thenReturn("011-575-2441");
        when(existing.getBookingReference()).thenReturn("SAT-AB12CD34");
        when(updated.getId()).thenReturn(bookingId);
        when(updated.getBookingReference()).thenReturn("SAT-AB12CD34");
        when(updated.getAppointmentAt()).thenReturn(OffsetDateTime.parse("2026-07-23T14:00:00Z"));
        when(fixture.bookingService.resolveForAgent(any(), any(), eq("SAT-AB12CD34")))
                .thenReturn(existing);
        when(fixture.bookingService.rescheduleForCaller(any(), eq(bookingId), any())).thenReturn(updated);

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "reschedule-booking", "reschedule_booking", Map.of(
                        "booking_number", "SAT-AB12CD34",
                        "caller_phone", "0115752441",
                        "appointment_at", "2026-07-23T14:00:00Z",
                        "duration_minutes", 45
                )
        ));

        assertThat(result.result())
                .containsEntry("status", "booking_rescheduled")
                .containsEntry("bookingNumber", "SAT-AB12CD34")
                .containsEntry("appointmentAt", "2026-07-23T14:00Z")
                .containsEntry("updated", true)
                .hasEntrySatisfying("instruction", instruction -> assertThat(instruction.toString())
                        .contains("bookingNumber", "appointmentAt")
                        .containsIgnoringCase("current language"));
    }

    @Test
    void cancellationReturnsTheCustomerFacingFactualOutcome() {
        var fixture = fixture(HOURS, List.of());
        var existing = mock(com.sauti.calendar.Booking.class);
        var cancelled = mock(com.sauti.calendar.Booking.class);
        var bookingId = java.util.UUID.randomUUID();
        when(existing.getId()).thenReturn(bookingId);
        when(existing.getCallerPhone()).thenReturn("011-575-2441");
        when(existing.getBookingReference()).thenReturn("SAT-AB12CD34");
        when(cancelled.getId()).thenReturn(bookingId);
        when(cancelled.getBookingReference()).thenReturn("SAT-AB12CD34");
        when(fixture.bookingService.resolveForAgent(any(), any(), eq("SAT-AB12CD34")))
                .thenReturn(existing);
        when(fixture.bookingService.cancelForCaller(any(), eq(bookingId))).thenReturn(cancelled);

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "cancel-booking", "cancel_booking", Map.of(
                        "booking_number", "SAT-AB12CD34",
                        "caller_phone", "0115752441"
                )
        ));

        assertThat(result.result())
                .containsEntry("status", "booking_cancelled")
                .containsEntry("bookingNumber", "SAT-AB12CD34")
                .containsEntry("cancelled", true)
                .hasEntrySatisfying("instruction", instruction -> assertThat(instruction.toString())
                        .contains("bookingNumber")
                        .containsIgnoringCase("current language"));
    }

    @Test
    void cancellationUsesPrivateTenantBoundIdentityInsteadOfModelArguments() {
        var fixture = fixture(HOURS, List.of());
        var bookingId = java.util.UUID.randomUUID();
        var tenantId = fixture.call.getTenant().getId();
        var existing = mock(com.sauti.calendar.Booking.class);
        var cancelled = mock(com.sauti.calendar.Booking.class);
        when(existing.getId()).thenReturn(bookingId);
        when(existing.getBookingReference()).thenReturn("SAT-PRIVATE12345");
        when(cancelled.getId()).thenReturn(bookingId);
        when(cancelled.getBookingReference()).thenReturn("SAT-PRIVATE12345");
        when(fixture.callSessionStore.verifiedBookingIdentity("call-sid")).thenReturn(Optional.of(
                new com.sauti.session.VerifiedBookingIdentity(
                        tenantId, bookingId, "SAT-PRIVATE12345", "0115752441", OffsetDateTime.now()
                )
        ));
        when(fixture.bookingService.getForAgent(eq(tenantId), any(), eq(bookingId)))
                .thenReturn(existing);
        when(fixture.bookingService.cancelForCaller(tenantId, bookingId)).thenReturn(cancelled);

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "cancel-private", "cancel_booking", Map.of(
                        "booking_number", "SAT-ATTACKER000",
                        "caller_phone", "0000000000"
                )
        ));

        assertThat(result.result())
                .containsEntry("status", "booking_cancelled")
                .containsEntry("bookingNumber", "SAT-PRIVATE12345");
        verify(fixture.bookingService).getForAgent(eq(tenantId), any(), eq(bookingId));
        verify(fixture.bookingService).cancelForCaller(tenantId, bookingId);
        verify(fixture.bookingService, never()).resolve(any(), any());
    }

    @Test
    void cancellationRejectsAPrivateIdentityOwnedByAnotherAgent() {
        var fixture = fixture(HOURS, List.of());
        var bookingId = java.util.UUID.randomUUID();
        var tenantId = fixture.call.getTenant().getId();
        when(fixture.callSessionStore.verifiedBookingIdentity("call-sid")).thenReturn(Optional.of(
                new com.sauti.session.VerifiedBookingIdentity(
                        tenantId, bookingId, "SAT-OTHERAGENT1", "0115752441", OffsetDateTime.now()
                )
        ));
        when(fixture.bookingService.getForAgent(
                tenantId, fixture.call.getAgent().getId(), bookingId
        )).thenThrow(new jakarta.persistence.EntityNotFoundException("Booking not found"));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "cancel-cross-agent", "cancel_booking", Map.of()
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("status", "booking_not_found")
                .containsEntry("bookingFound", false)
                .containsEntry("actionPerformed", false)
                .containsEntry("retryRecommended", true)
                .containsEntry("retryField", "booking_reference_suffix")
                .containsEntry("nextAction", "reply")
                .containsEntry("cancelled", false);
        verify(fixture.bookingService, never()).cancel(any(), any());
        verify(fixture.callSessionStore, atLeastOnce())
                .updateVerifiedBookingIdentity("call-sid", null);
    }

    @Test
    void cancellationRejectsAMismatchedPhoneBeforeChangingTheBooking() {
        var fixture = fixture(HOURS, List.of());
        var existing = mock(com.sauti.calendar.Booking.class);
        when(existing.getCallerPhone()).thenReturn("011-575-2441");
        when(fixture.bookingService.resolveForAgent(any(), any(), eq("SAT-AB12CD34")))
                .thenReturn(existing);
        when(fixture.callSessionStore.conversationState("call-sid")).thenReturn(Optional.of(
                new ConversationState(
                        Map.of(
                                "booking_number", "SAT-AB12CD34",
                                "caller_phone", "0115759999",
                                "caller_name", "Zachary",
                                "review_decision", "approved"
                        ),
                        ConversationState.SUBJECT_SELF,
                        ConversationState.INTENT_ACTIVE,
                        7
                )
        ));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "cancel-booking", "cancel_booking", Map.of(
                        "booking_number", "SAT-AB12CD34",
                        "caller_phone", "0115759999"
                )
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("status", "booking_identity_mismatch")
                .containsEntry("bookingFound", false)
                .containsEntry("actionPerformed", false)
                .containsEntry("cancelled", false)
                .containsEntry("retryField", "booking_number")
                .containsEntry("capturedBookingNumber", "SAT-AB12CD34");
        assertThat(result.result().get("bookingNumberReadback"))
                .isEqualTo(List.of("S", "A", "T", "-", "A", "B", "1", "2", "C", "D", "3", "4"));
        assertThat(result.result().get("instruction").toString())
                .contains("could not be matched together")
                .contains("Do not say whether")
                .contains("phone already held in private call state");
        verify(fixture.bookingService, never()).cancel(any(), any());
        verify(fixture.callSessionStore).updatePendingAction("call-sid", null);
        var resetState = org.mockito.ArgumentCaptor.forClass(ConversationState.class);
        verify(fixture.callSessionStore).updateConversationState(eq("call-sid"), resetState.capture());
        assertThat(resetState.getValue().revision()).isEqualTo(8);
        assertThat(resetState.getValue().values())
                .containsEntry("caller_name", "Zachary")
                .containsEntry("caller_phone", "0115759999")
                .doesNotContainKeys("booking_number", "review_decision");
    }

    @Test
    void lookupDisclosesBookingFactsOnlyAfterPhoneVerification() {
        var fixture = fixture(HOURS, List.of());
        var booking = mock(com.sauti.calendar.Booking.class);
        when(booking.getBookingReference()).thenReturn("SAT-AB12CD34");
        when(booking.getCallerPhone()).thenReturn("011-575-2441");
        when(booking.getCallerName()).thenReturn("Alexandra");
        when(booking.getServiceType()).thenReturn("women hairstyle");
        when(booking.getAppointmentAt()).thenReturn(OffsetDateTime.parse("2026-07-31T11:00:00Z"));
        when(booking.getDurationMinutes()).thenReturn(60);
        when(booking.getStatus()).thenReturn("confirmed");
        when(fixture.bookingService.resolveForAgent(any(), any(), eq("SAT-AB12CD34")))
                .thenReturn(booking);

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "lookup-booking", "lookup_booking", Map.of(
                        "booking_number", "SAT-AB12CD34",
                        "caller_phone", "0115752441"
                )
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("status", "booking_found")
                .containsEntry("bookingFound", true)
                .containsEntry("bookingNumber", "SAT-AB12CD34")
                .containsEntry("appointmentName", "Alexandra")
                .containsEntry("bookingStatus", "confirmed")
                .doesNotContainKeys("callerPhone", "callerEmail");
    }

    @Test
    void lookupRejectsAMismatchedPhoneWithoutDisclosingBookingFacts() {
        var fixture = fixture(HOURS, List.of());
        var booking = mock(com.sauti.calendar.Booking.class);
        when(booking.getCallerPhone()).thenReturn("011-575-2441");
        when(fixture.bookingService.resolveForAgent(any(), any(), eq("SAT-AB12CD34")))
                .thenReturn(booking);

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "lookup-booking", "lookup_booking", Map.of(
                        "booking_number", "SAT-AB12CD34",
                        "caller_phone", "0115759999"
                )
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("status", "booking_identity_mismatch")
                .containsEntry("bookingFound", false)
                .containsEntry("actionPerformed", false)
                .containsEntry("retryField", "booking_number")
                .doesNotContainKeys("appointmentName", "serviceType", "callerPhone", "callerEmail");
        verify(fixture.callSessionStore).updatePendingAction("call-sid", null);
    }

    @Test
    void lookupFindsABookingByPhoneAppointmentDateAndExactTime() {
        var fixture = fixture(HOURS, List.of());
        var booking = mock(com.sauti.calendar.Booking.class);
        when(booking.getBookingReference()).thenReturn("SAT-AB12CD34");
        when(booking.getId()).thenReturn(java.util.UUID.randomUUID());
        when(booking.getCallerPhone()).thenReturn("011-575-2441");
        when(booking.getCallerName()).thenReturn("Zachary Cole");
        when(booking.getServiceType()).thenReturn("women hairstyle");
        when(booking.getAppointmentAt()).thenReturn(OffsetDateTime.parse("2026-07-31T11:00:00Z"));
        when(booking.getDurationMinutes()).thenReturn(60);
        when(booking.getStatus()).thenReturn("confirmed");
        when(fixture.bookingService.findOnAppointmentDateForAgent(
                any(), any(), eq(LocalDate.of(2026, 7, 31)), eq(java.time.ZoneId.of("UTC"))
        )).thenReturn(List.of(booking));
        when(fixture.callSessionStore.conversationState("call-sid")).thenReturn(Optional.of(
                new ConversationState(
                        Map.of(
                                "caller_phone", "0115752441",
                                "booking_date", "2026-07-31",
                                "booking_lookup_name", "Zachary Cole"
                        ),
                        ConversationState.SUBJECT_SELF,
                        ConversationState.INTENT_ACTIVE,
                        5
                )
        ));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "lookup-by-details", "lookup_booking", Map.of(
                        "caller_phone", "0115752441",
                        "booking_date", "2026-07-31",
                        "booking_time", "11:00"
                )
        ));

        assertThat(result.result())
                .containsEntry("status", "booking_found")
                .containsEntry("bookingFound", true)
                .containsEntry("bookingNumber", "SAT-AB12CD34")
                .containsEntry("appointmentName", "Zachary Cole")
                .doesNotContainKeys("callerPhone", "callerEmail");
        var remembered = org.mockito.ArgumentCaptor.forClass(ConversationState.class);
        verify(fixture.callSessionStore).updateConversationState(eq("call-sid"), remembered.capture());
        assertThat(remembered.getValue().values())
                .doesNotContainKey("booking_number");
        verify(fixture.callSessionStore).updateVerifiedBookingIdentity(eq("call-sid"), any());
    }

    @Test
    void lookupOffersOneShortReferenceSuffixFallbackAfterDetailsDoNotMatch() {
        var fixture = fixture(HOURS, List.of());
        when(fixture.bookingService.findOnAppointmentDateForAgent(
                any(), any(), eq(LocalDate.of(2026, 8, 10)), eq(java.time.ZoneId.of("UTC"))
        )).thenReturn(List.of());

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "lookup-not-found", "lookup_booking", Map.of(
                        "caller_phone", "0115752441",
                        "booking_date", "2026-08-10",
                        "booking_time", "15:00",
                        "requested_action", "cancel"
                )
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("status", "booking_not_found")
                .containsEntry("bookingFound", false)
                .containsEntry("actionPerformed", false)
                .containsEntry("retryRecommended", true)
                .containsEntry("nextAction", "reply")
                .containsEntry("retryField", "booking_reference_suffix")
                .containsEntry("requestedAction", "cancel");
        assertThat(result.result().get("instruction").toString())
                .contains(
                        "no booking matched the supplied details",
                        "no booking was cancelled",
                        "final four",
                        "ask for the phone/date/time again",
                        "Do not ask for the complete reference"
                )
                .doesNotContain("nothing was changed", "Restart by asking");
    }

    @Test
    void lookupFindsAgentOwnedBookingFromPhoneAndFinalFourReferenceCharacters() {
        var fixture = fixture(HOURS, List.of());
        var booking = mock(com.sauti.calendar.Booking.class);
        when(booking.getId()).thenReturn(java.util.UUID.randomUUID());
        when(booking.getBookingReference()).thenReturn("SAT-AB12CD34EF56");
        when(booking.getCallerPhone()).thenReturn("0115752441");
        when(booking.getCallerName()).thenReturn("Zachary");
        when(booking.getServiceType()).thenReturn("class");
        when(booking.getAppointmentAt()).thenReturn(OffsetDateTime.parse("2026-08-10T15:00:00Z"));
        when(booking.getDurationMinutes()).thenReturn(60);
        when(booking.getStatus()).thenReturn("confirmed");
        var agentId = fixture.call.getAgent().getId();
        when(fixture.bookingService.findByReferenceSuffixForAgent(
                any(), eq(agentId), eq("EF56")
        )).thenReturn(List.of(booking));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "lookup-by-suffix", "lookup_booking", Map.of(
                        "caller_phone", "0115752441",
                        "booking_reference_suffix", "EF56",
                        "requested_action", "lookup"
                )
        ));

        assertThat(result.result())
                .containsEntry("status", "booking_found")
                .containsEntry("bookingFound", true)
                .containsEntry("bookingNumber", "SAT-AB12CD34EF56");
        verify(fixture.bookingService).findByReferenceSuffixForAgent(
                any(), eq(agentId), eq("EF56")
        );
    }

    @Test
    void lookupDoesNotRepeatIdentityQuestionsAfterReferenceSuffixMisses() {
        var fixture = fixture(HOURS, List.of());
        when(fixture.bookingService.findByReferenceSuffixForAgent(any(), any(), eq("EF56")))
                .thenReturn(List.of());

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "lookup-suffix-not-found", "lookup_booking", Map.of(
                        "caller_phone", "0115752441",
                        "booking_reference_suffix", "EF56",
                        "requested_action", "reschedule"
                )
        ));

        assertThat(result.result())
                .containsEntry("status", "booking_not_found")
                .containsEntry("retryRecommended", false)
                .containsEntry("requestedAction", "reschedule")
                .doesNotContainKey("retryField");
        assertThat(result.result().get("instruction").toString())
                .contains("appointment has not been moved", "Do not ask for any identity value again")
                .doesNotContain("nothing was changed");
    }

    @Test
    void verifiedCancellationLookupAuthorizesProposalBeforeAnyReviewIsSpoken() {
        var fixture = fixture(HOURS, List.of());
        var booking = mock(com.sauti.calendar.Booking.class);
        when(booking.getId()).thenReturn(java.util.UUID.randomUUID());
        when(booking.getBookingReference()).thenReturn("SAT-AB12CD34EF56");
        when(booking.getCallerPhone()).thenReturn("0115754331");
        when(booking.getCallerName()).thenReturn("Alexandria");
        when(booking.getServiceType()).thenReturn("women hairstyle");
        when(booking.getAppointmentAt()).thenReturn(OffsetDateTime.parse("2026-07-31T11:00:00Z"));
        when(booking.getDurationMinutes()).thenReturn(60);
        when(booking.getStatus()).thenReturn("confirmed");
        when(fixture.bookingService.findOnAppointmentDateForAgent(
                any(), any(), eq(LocalDate.of(2026, 7, 31)), eq(java.time.ZoneId.of("UTC"))
        )).thenReturn(List.of(booking));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "lookup-for-cancel", "lookup_booking", Map.of(
                        "caller_phone", "0115754331",
                        "booking_date", "2026-07-31",
                        "booking_time", "11:00",
                        "requested_action", "cancel"
                )
        ));

        assertThat(result.result())
                .containsEntry("status", "booking_found")
                .containsEntry("nextTool", "cancel_booking")
                .containsEntry("nextToolAuthorized", true)
                .containsEntry("nextToolArguments", Map.of(
                        "question_handling", "ready_for_action",
                        "confirmation_state", "not_confirmed"
                ));
        assertThat(result.result().get("instruction").toString())
                .contains("retain the exact cancellation proposal")
                .contains("do not ask an additional confirmation");
    }

    @Test
    void lookupDoesNotUseARecognizedNameAsAnIdentityFactor() {
        var fixture = fixture(HOURS, List.of());
        var booking = mock(com.sauti.calendar.Booking.class);
        when(booking.getCallerPhone()).thenReturn("011-575-2441");
        when(booking.getCallerName()).thenReturn("Alexandra Secret");
        when(booking.getBookingReference()).thenReturn("SAT-AB12CD34");
        when(booking.getId()).thenReturn(java.util.UUID.randomUUID());
        when(booking.getStatus()).thenReturn("confirmed");
        when(booking.getServiceType()).thenReturn("consultation");
        when(booking.getDurationMinutes()).thenReturn(60);
        when(booking.getAppointmentAt()).thenReturn(OffsetDateTime.parse("2026-07-31T11:00:00Z"));
        when(fixture.bookingService.findOnAppointmentDateForAgent(
                any(), any(), eq(LocalDate.of(2026, 7, 31)), eq(java.time.ZoneId.of("UTC"))
        )).thenReturn(List.of(booking));
        when(fixture.callSessionStore.conversationState("call-sid")).thenReturn(Optional.of(
                new ConversationState(
                        Map.of(
                                "caller_phone", "0115752441",
                                "booking_date", "2026-07-31",
                                "booking_lookup_name", "Zachary Cole"
                        ),
                        ConversationState.SUBJECT_SELF,
                        ConversationState.INTENT_ACTIVE,
                        5
                )
        ));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "lookup-wrong-name", "lookup_booking", Map.of(
                        "caller_phone", "0115752441",
                        "booking_date", "2026-07-31",
                        "booking_time", "11:00",
                        "booking_lookup_name", "Zachary Cole"
                )
        ));

        assertThat(result.result())
                .containsEntry("status", "booking_found")
                .containsEntry("bookingFound", true)
                .containsEntry("bookingNumber", "SAT-AB12CD34");
        verify(fixture.callSessionStore).updateVerifiedBookingIdentity(eq("call-sid"), any());
    }

    @Test
    void lookupAsksForTheExactTimeWithoutDisclosingAmbiguousCandidates() {
        var fixture = fixture(HOURS, List.of());
        var morning = mock(com.sauti.calendar.Booking.class);
        var afternoon = mock(com.sauti.calendar.Booking.class);
        for (var booking : List.of(morning, afternoon)) {
            when(booking.getCallerPhone()).thenReturn("011-575-2441");
            when(booking.getCallerName()).thenReturn("Zachary Cole");
        }
        when(morning.getAppointmentAt()).thenReturn(OffsetDateTime.parse("2026-07-31T09:00:00Z"));
        when(afternoon.getAppointmentAt()).thenReturn(OffsetDateTime.parse("2026-07-31T14:30:00Z"));
        when(afternoon.getBookingReference()).thenReturn("SAT-AFTERNOON");
        when(afternoon.getStatus()).thenReturn("confirmed");
        when(afternoon.getServiceType()).thenReturn("women hairstyle");
        when(afternoon.getDurationMinutes()).thenReturn(60);
        when(fixture.bookingService.findOnAppointmentDateForAgent(
                any(), any(), eq(LocalDate.of(2026, 7, 31)), eq(java.time.ZoneId.of("UTC"))
        )).thenReturn(List.of(morning, afternoon));

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "lookup-ambiguous", "lookup_booking", Map.of(
                        "caller_phone", "0115752441",
                        "booking_date", "2026-07-31",
                        "booking_lookup_name", "Zachary Cole"
                )
        ));

        assertThat(result.result())
                .containsEntry("status", "booking_identity_ambiguous")
                .containsEntry("bookingFound", false)
                .containsEntry("actionPerformed", false)
                .containsEntry("retryField", "booking_time")
                .doesNotContainKeys("spokenResponse", "appointmentName", "appointmentAt", "bookingNumber");
        assertThat(result.result().get("instruction").toString())
                .contains("exact appointment time", "Do not say how many")
                .doesNotContain("09:00", "14:30");

        var narrowed = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "lookup-by-time", "lookup_booking", Map.of(
                        "caller_phone", "0115752441",
                        "booking_date", "2026-07-31",
                        "booking_lookup_name", "Zachary Cole",
                        "booking_time", "14:30"
                )
        ));

        assertThat(narrowed.result())
                .containsEntry("status", "booking_found")
                .containsEntry("appointmentAt", "2026-07-31T14:30Z");
    }

    @Test
    void updatePreservesTheAppointmentAndChangesOnlyConfirmedDetails() {
        var fixture = fixture(HOURS, List.of());
        var bookingId = java.util.UUID.randomUUID();
        var existing = mock(com.sauti.calendar.Booking.class);
        var updated = mock(com.sauti.calendar.Booking.class);
        when(existing.getId()).thenReturn(bookingId);
        when(existing.getBookingReference()).thenReturn("SAT-AB12CD34");
        when(existing.getCallerPhone()).thenReturn("011-575-2441");
        when(existing.getCallerName()).thenReturn("Alexandra");
        when(existing.getCallerEmail()).thenReturn("old@example.com");
        when(existing.getServiceType()).thenReturn("women hairstyle");
        when(existing.getAppointmentAt()).thenReturn(OffsetDateTime.parse("2026-07-31T11:00:00Z"));
        when(existing.getDurationMinutes()).thenReturn(60);
        when(existing.getCapturedData()).thenReturn("{\"stylist\":\"any\"}");
        when(updated.getBookingReference()).thenReturn("SAT-AB12CD34");
        when(updated.getStatus()).thenReturn("confirmed");
        when(updated.getCallerName()).thenReturn("Alexandria");
        when(updated.getServiceType()).thenReturn("women hairstyle");
        when(updated.getAppointmentAt()).thenReturn(OffsetDateTime.parse("2026-07-31T11:00:00Z"));
        when(updated.getDurationMinutes()).thenReturn(60);
        when(fixture.bookingService.resolveForAgent(any(), any(), eq("SAT-AB12CD34")))
                .thenReturn(existing);
        when(fixture.bookingService.update(any(), eq(bookingId), any())).thenReturn(updated);

        var result = fixture.fulfillment.execute(fixture.call, fixture.tool, new LlmToolCall(
                "update-booking", "update_booking", Map.of(
                        "booking_number", "SAT-AB12CD34",
                        "caller_phone", "0115752441",
                        "appointment_name", "Alexandria",
                        "customer_details", Map.of("notes", "quiet appointment")
                )
        ));

        assertThat(result.success()).isTrue();
        assertThat(result.result())
                .containsEntry("status", "booking_updated")
                .containsEntry("bookingNumber", "SAT-AB12CD34")
                .containsEntry("appointmentName", "Alexandria")
                .containsEntry("updated", true);
        var request = org.mockito.ArgumentCaptor.forClass(
                com.sauti.calendar.BookingDtos.UpdateBookingRequest.class
        );
        verify(fixture.bookingService).update(any(), eq(bookingId), request.capture());
        assertThat(request.getValue().appointmentAt())
                .isEqualTo(OffsetDateTime.parse("2026-07-31T11:00:00Z"));
        assertThat(request.getValue().capturedData())
                .containsEntry("stylist", "any")
                .containsEntry("notes", "quiet appointment");
    }

    private Fixture fixture(String hours, List<CalendarAvailabilitySlot> slots) {
        var factory = mock(CalendarProviderFactory.class);
        var bookingService = mock(BookingService.class);
        var callSessionStore = mock(CallSessionStore.class);
        var intakeNotes = mock(CallIntakeNoteService.class);
        var call = mock(Call.class);
        var agent = mock(Agent.class);
        var tool = mock(AgentTool.class);
        var provider = mock(CalendarProvider.class);
        when(call.getAgent()).thenReturn(agent);
        when(call.getId()).thenReturn(java.util.UUID.randomUUID());
        when(call.getTwilioCallSid()).thenReturn("call-sid");
        var tenant = mock(com.sauti.tenant.Tenant.class);
        var tenantId = java.util.UUID.randomUUID();
        when(call.getTenant()).thenReturn(tenant);
        when(tenant.getId()).thenReturn(tenantId);
        when(call.getLanguageDetected()).thenReturn("en");
        when(agent.getDefaultLanguage()).thenReturn("en");
        when(agent.getDefaultBookingDurationMinutes()).thenReturn(60);
        when(agent.getId()).thenReturn(java.util.UUID.randomUUID());
        when(agent.getTimezone()).thenReturn("UTC");
        when(agent.getOperatingHours()).thenReturn(hours);
        when(agent.getSystemPrompt()).thenReturn("");
        when(agent.getBookingRequiredFields()).thenReturn(List.of(
                "caller_name", "caller_phone", "service_type", "appointment_at"
        ));
        when(factory.forTool(tool, tenantId)).thenReturn(provider);
        when(provider.availability(
                agent, LocalDate.of(2026, 7, 22), 60, java.time.ZoneId.of("UTC")
        )).thenReturn(slots);
        when(bookingService.localOccupiedSlots(any(), any(), any(), any())).thenReturn(List.of());
        when(bookingService.excludeLocalConflicts(any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        return new Fixture(
                new SautiCalendarFulfillment(factory, bookingService, callSessionStore, intakeNotes),
                call,
                agent,
                tool,
                provider,
                bookingService,
                callSessionStore,
                intakeNotes
        );
    }

    private void approveLatestReview(Fixture fixture) {
        when(fixture.intakeNotes.notes(eq(fixture.call), any())).thenReturn(Map.of(
                "conversation_state_revision", "9",
                "review_decision", "approved"
        ));
    }

    private void correctLatestReview(Fixture fixture) {
        when(fixture.intakeNotes.notes(eq(fixture.call), any())).thenReturn(Map.of(
                "conversation_state_revision", "9",
                "review_decision", "corrected"
        ));
    }

    private record Fixture(
            SautiCalendarFulfillment fulfillment,
            Call call,
            Agent agent,
            AgentTool tool,
            CalendarProvider provider,
            BookingService bookingService,
            CallSessionStore callSessionStore,
            CallIntakeNoteService intakeNotes
    ) {
    }
}
