package com.sauti.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sauti.calendar.BookingRepository;
import com.sauti.call.Call;
import com.sauti.call.CallNeedsAttention;
import com.sauti.notification.WorkspaceNotificationDtos.NotificationListResponse;
import com.sauti.notification.WorkspaceNotificationDtos.NotificationResponse;
import com.sauti.tenant.Tenant;
import jakarta.persistence.EntityNotFoundException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

@Service
public class WorkspaceNotificationService {
    private final WorkspaceNotificationRepository repository;
    private final BookingRepository bookingRepository;
    private final ObjectMapper objectMapper;

    public WorkspaceNotificationService(
            WorkspaceNotificationRepository repository,
            BookingRepository bookingRepository,
            ObjectMapper objectMapper
    ) {
        this.repository = repository;
        this.bookingRepository = bookingRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public WorkspaceNotification bookingCreated(UUID bookingId) {
        var booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new EntityNotFoundException("Booking not found"));
        var calendarSynced = "synced".equals(booking.getCalendarSyncStatus());
        var calendarFailed = "pending_owner_action".equals(booking.getCalendarSyncStatus());
        var payload = new LinkedHashMap<String, Object>();
        payload.put("bookingReference", booking.getBookingReference());
        payload.put("callerName", booking.getCallerName());
        payload.put("serviceType", booking.getServiceType());
        payload.put("appointmentAt", booking.getAppointmentAt().toString());
        payload.put("agentName", booking.getAgent().getName());
        payload.put("calendarSyncStatus", booking.getCalendarSyncStatus());
        if (calendarFailed) payload.put("calendarSyncError", booking.getCalendarSyncError());
        var notification = new WorkspaceNotification(
                booking.getTenant(),
                calendarFailed ? "booking.calendar_sync_failed" : "booking.confirmed",
                calendarFailed ? "Booking saved, calendar sync failed" : "New booking confirmed",
                calendarFailed
                        ? booking.getCallerName() + " was saved in Sauti, but the external calendar needs attention."
                        : booking.getCallerName() + " booked " + booking.getServiceType(),
                "/bookings",
                "booking",
                booking.getId(),
                json(payload)
        );
        return repository.save(notification);
    }

    /** A caller rescheduled or cancelled a booking through the agent. Saved in the caller's transaction. */
    @Transactional
    public WorkspaceNotification bookingChangedByCaller(UUID bookingId, boolean cancelled,
                                                        OffsetDateTime previousAppointmentAt) {
        var booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new EntityNotFoundException("Booking not found"));
        var payload = new LinkedHashMap<String, Object>();
        payload.put("bookingReference", booking.getBookingReference());
        payload.put("callerName", booking.getCallerName());
        payload.put("serviceType", booking.getServiceType());
        payload.put("appointmentAt", booking.getAppointmentAt().toString());
        payload.put("agentName", booking.getAgent().getName());
        if (previousAppointmentAt != null) payload.put("previousAppointmentAt", previousAppointmentAt.toString());
        return repository.save(new WorkspaceNotification(
                booking.getTenant(),
                cancelled ? "booking.cancelled" : "booking.rescheduled",
                cancelled ? "Booking cancelled" : "Booking rescheduled",
                cancelled
                        ? booking.getCallerName() + " cancelled " + booking.getServiceType() + " on a call."
                        : booking.getCallerName() + " moved " + booking.getServiceType() + " to a new time on a call.",
                "/bookings",
                "booking",
                booking.getId(),
                json(payload)
        ));
    }

    /**
     * A call the business should follow up (FR10): missed, a transfer that didn't connect, or an after-hours
     * call. Saved in the caller's transaction.
     */
    @Transactional
    public WorkspaceNotification callNeedsAttention(Call call, String kind, String reason) {
        var number = call.getCallerNumber() == null || call.getCallerNumber().isBlank() ? null : call.getCallerNumber();
        var who = number == null ? "A caller" : number;
        var agent = call.getAgent().getName();
        String title;
        String message;
        switch (kind) {
            case CallNeedsAttention.MISSED -> {
                title = number == null ? "Missed call" : "Missed call from " + number;
                message = switch (reason == null ? "" : reason) {
                    case "billing_blocked" -> "Sauti couldn't answer because calls are paused on your plan. "
                            + "Call them back, and check Billing to turn calls back on.";
                    case "calling_not_allowed" -> "Sauti couldn't answer because live calls aren't switched on "
                            + "for this workspace yet. Call them back.";
                    case "spending_cap_reached" -> "Sauti couldn't answer because this workspace has reached "
                            + "its monthly spending limit. Call them back, and contact Sauti to raise the limit.";
                    case "agent_unavailable" -> agent + " couldn't start, so nobody answered. Call them back.";
                    default -> agent + " couldn't answer in time, so nobody answered. Call them back.";
                };
            }
            case CallNeedsAttention.TRANSFER_FAILED -> {
                title = "Transfer didn't connect";
                var why = switch (reason == null ? "" : reason) {
                    case "busy" -> "the line was busy";
                    case "no_answer" -> "nobody answered";
                    case "canceled" -> "the transfer ended before anyone answered";
                    default -> "the call couldn't be put through";
                };
                message = who + " asked " + agent + " for a person, but " + why + ". Call them back.";
            }
            case CallNeedsAttention.AFTER_HOURS -> {
                title = number == null ? "After-hours call" : "After-hours call from " + number;
                message = "take_message".equals(reason)
                        ? agent + " took a message. Open the call to read it."
                        : agent + " played your closed message.";
            }
            default -> throw new IllegalArgumentException("Unknown call alert kind: " + kind);
        }
        var payload = new LinkedHashMap<String, Object>();
        payload.put("callId", call.getId().toString());
        payload.put("agentName", agent);
        if (number != null) payload.put("callerNumber", number);
        if (reason != null) payload.put("reason", reason);
        return repository.save(new WorkspaceNotification(call.getTenant(), "call." + kind, title, shorten(message, 1000),
                "/calls?call=" + call.getId(), "call", call.getId(), json(payload)));
    }

    /**
     * The workspace reached 80% or 100% of its call minutes, or of its outbound messages when
     * {@code messages} is true. Saved in the caller's transaction.
     */
    @Transactional
    public WorkspaceNotification usageThresholdReached(Tenant tenant, UUID alertId, boolean messages,
                                                      int thresholdPercent, int used, int included, boolean trial,
                                                      OffsetDateTime cycleEndsAt) {
        var unit = messages ? "messages" : "minutes";
        var allowance = trial ? "trial " + unit : messages ? "messages" : "call minutes";
        var paused = messages ? "AI and automatic messages are paused (staff can still reply from the inbox)"
                : "new AI calls are paused";
        var renews = cycleEndsAt == null ? null
                : cycleEndsAt.withOffsetSameInstant(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("d MMM uuuu"));
        var exhausted = thresholdPercent >= 100;
        String title;
        String message;
        if (exhausted) {
            title = (trial ? "Trial " + unit : messages ? "Messages" : "Call minutes") + " used up";
            message = trial
                    ? "All " + included + " trial " + unit + " are used, so " + paused + ". Choose a plan to continue."
                    : "All " + included + " " + unit + " for this cycle are used, so " + paused + " until " + renews + ".";
        } else {
            title = thresholdPercent + "% of your " + allowance + " used";
            message = used + " of " + included + " " + unit + " used. "
                    + (messages ? "AI and automatic messages pause" : "New AI calls pause") + " when they run out"
                    + (renews == null ? "." : "; " + unit + " renew on " + renews + ".");
        }
        var payload = new LinkedHashMap<String, Object>();
        payload.put("kind", unit);
        payload.put("thresholdPercent", thresholdPercent);
        payload.put("used", used);
        payload.put("included", included);
        payload.put("trial", trial);
        if (cycleEndsAt != null) payload.put("cycleEndsAt", cycleEndsAt.toString());
        var type = "billing." + unit + (exhausted ? "_used_up" : "_warning");
        return repository.save(new WorkspaceNotification(tenant, type, title, message, "/billing", "billing",
                alertId, json(payload)));
    }

    /**
     * The workspace reached {@code thresholdPercent} (80 or 100) of the monthly spending limit Sauti set for
     * it. Once per threshold, month and limit. Saved in the caller's transaction.
     */
    @Transactional
    public WorkspaceNotification spendingCapThresholdReached(Tenant tenant, UUID alertId, int thresholdPercent,
                                                             java.math.BigDecimal spent, java.math.BigDecimal cap,
                                                             String currency) {
        var reached = thresholdPercent >= 100;
        var spentText = money(currency, spent);
        var capText = money(currency, cap);
        var resets = java.time.LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1).plusMonths(1)
                .format(DateTimeFormatter.ofPattern("d MMM uuuu"));
        var title = reached ? "Monthly spending limit reached" : thresholdPercent + "% of your monthly spending limit used";
        var message = reached
                ? spentText + " of " + capText + " spent this month, so new calls and messages are paused until "
                        + resets + ". Calls already in progress finish normally. Contact Sauti to raise the limit."
                : spentText + " of " + capText + " spent this month. New calls and messages stop when the limit is "
                        + "reached; it resets on " + resets + ".";
        var payload = new LinkedHashMap<String, Object>();
        payload.put("thresholdPercent", thresholdPercent);
        payload.put("spent", spent.toPlainString());
        payload.put("cap", cap.toPlainString());
        payload.put("currency", currency);
        var type = "billing.spending_cap_" + (reached ? "reached" : "warning");
        return repository.save(new WorkspaceNotification(tenant, type, title, message, "/billing", "billing",
                alertId, json(payload)));
    }

    private static String money(String currency, java.math.BigDecimal amount) {
        return currency + " " + amount.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    /**
     * An after-call delivery to {@code providerName} stopped for good. Sent at most once per tool per day;
     * the Integrations page lists every failure and can send each one again. Saved in the caller's
     * transaction.
     */
    @Transactional
    public WorkspaceNotification integrationDeliveryFailed(Tenant tenant, UUID alertId, String provider,
                                                           String providerName, UUID callId, String reason) {
        var detail = reason == null || reason.isBlank() ? ""
                : " (" + shorten(reason, 240).replaceFirst("[.\\s]+$", "") + ")";
        var message = "A call's results couldn't be sent to " + providerName + detail
                + ". Fix the cause, then use Send again under After-call deliveries.";
        var payload = new LinkedHashMap<String, Object>();
        payload.put("provider", provider);
        payload.put("providerName", providerName);
        payload.put("callId", callId == null ? null : callId.toString());
        if (reason != null) payload.put("reason", shorten(reason, 500));
        return repository.save(new WorkspaceNotification(tenant, "integration.delivery_failed",
                "Couldn't send to " + providerName, shorten(message, 1000), "/dashboard/integrations",
                "integration", alertId, json(payload)));
    }

    private static String shorten(String value, int max) {
        var trimmed = value.trim();
        return trimmed.length() <= max ? trimmed : trimmed.substring(0, max - 1) + "…";
    }

    @Transactional(readOnly = true)
    public NotificationListResponse list(UUID tenantId) {
        return new NotificationListResponse(
                repository.findTop50ByTenant_IdOrderByCreatedAtDesc(tenantId).stream()
                        .map(NotificationResponse::from)
                        .toList(),
                repository.countByTenant_IdAndReadAtIsNull(tenantId)
        );
    }

    @Transactional
    public NotificationResponse markRead(UUID tenantId, UUID notificationId) {
        var notification = repository.findByIdAndTenant_Id(notificationId, tenantId)
                .orElseThrow(() -> new EntityNotFoundException("Notification not found"));
        notification.markRead();
        return NotificationResponse.from(notification);
    }

    @Transactional
    public void markAllRead(UUID tenantId) {
        repository.findAllByTenant_IdAndReadAtIsNull(tenantId).forEach(WorkspaceNotification::markRead);
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception exception) {
            return "{}";
        }
    }
}
