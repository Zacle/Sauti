package com.sauti.calendar;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sauti.agent.AgentRepository;
import com.sauti.calendar.BookingDtos.CreateBookingRequest;
import com.sauti.call.Call;
import com.sauti.call.CallRepository;
import com.sauti.outbound.OutboundCallService;
import com.sauti.tool.CalendarProviderFactory;
import com.sauti.webhook.WebhookDeliveryService;
import jakarta.persistence.EntityNotFoundException;
import java.util.List;
import java.util.UUID;
import java.util.Objects;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class BookingService {
    private static final Logger LOGGER = LoggerFactory.getLogger(BookingService.class);
    private final BookingRepository bookingRepository;
    private final AgentRepository agentRepository;
    private final CallRepository callRepository;
    private final WebhookDeliveryService webhookDeliveryService;
    private final OutboundCallService outboundCallService;
    private final CalendarProviderFactory calendarProviderFactory;
    private final BookingConflictScopeService conflictScopeService;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate requiresNewTransaction;

    public BookingService(
            BookingRepository bookingRepository,
            AgentRepository agentRepository,
            CallRepository callRepository,
            WebhookDeliveryService webhookDeliveryService,
            OutboundCallService outboundCallService,
            CalendarProviderFactory calendarProviderFactory,
            BookingConflictScopeService conflictScopeService,
            ObjectMapper objectMapper,
            ApplicationEventPublisher eventPublisher,
            PlatformTransactionManager transactionManager
    ) {
        this.bookingRepository = bookingRepository;
        this.agentRepository = agentRepository;
        this.callRepository = callRepository;
        this.webhookDeliveryService = webhookDeliveryService;
        this.outboundCallService = outboundCallService;
        this.calendarProviderFactory = calendarProviderFactory;
        this.conflictScopeService = conflictScopeService;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
        this.requiresNewTransaction = new TransactionTemplate(transactionManager);
        this.requiresNewTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(readOnly = true)
    public List<Booking> list(UUID tenantId) {
        return bookingRepository.findAllByTenantIdOrderByAppointmentAtDesc(tenantId);
    }

    /** The booking made on each of these calls; when a call made several, the latest. */
    @Transactional(readOnly = true)
    public java.util.Map<UUID, Booking> forCalls(UUID tenantId, java.util.Collection<UUID> callIds) {
        var byCall = new java.util.HashMap<UUID, Booking>();
        if (callIds.isEmpty()) return byCall;
        bookingRepository.findAllForCalls(tenantId, callIds).forEach(booking -> byCall.put(booking.getCall().getId(), booking));
        return byCall;
    }

    /** At most 500 calls whose booking matches the search (a {@code like} pattern, lower case, escaped with {@code !}). */
    @Transactional(readOnly = true)
    public List<UUID> callsWithBookingsMatching(UUID tenantId, String pattern) {
        return bookingRepository.findCallIdsMatching(tenantId, pattern, org.springframework.data.domain.PageRequest.of(0, 500));
    }

    @Transactional(readOnly = true)
    public long countFromCallsStartedBetween(UUID tenantId, java.time.OffsetDateTime from, java.time.OffsetDateTime to) {
        return bookingRepository.countFromCallsStartedBetween(tenantId, from, to);
    }

    @Transactional(readOnly = true)
    public List<Booking> findOnAppointmentDate(UUID tenantId, LocalDate date, ZoneId timezone) {
        Objects.requireNonNull(tenantId, "Tenant is required");
        Objects.requireNonNull(date, "Appointment date is required");
        Objects.requireNonNull(timezone, "Business timezone is required");
        var start = date.atStartOfDay(timezone).toOffsetDateTime();
        var end = date.plusDays(1).atStartOfDay(timezone).toOffsetDateTime();
        return bookingRepository
                .findAllByTenantIdAndAppointmentAtGreaterThanEqualAndAppointmentAtLessThan(
                        tenantId,
                        start,
                        end
                );
    }

    @Transactional(readOnly = true)
    public Booking get(UUID tenantId, UUID bookingId) {
        return bookingRepository.findByIdAndTenantId(bookingId, tenantId)
                .orElseThrow(() -> new EntityNotFoundException("Booking not found"));
    }

    @Transactional(readOnly = true)
    public Booking getForAgent(UUID tenantId, UUID agentId, UUID bookingId) {
        Objects.requireNonNull(agentId, "Agent is required");
        return bookingRepository.findByIdAndTenantIdAndAgent_Id(bookingId, tenantId, agentId)
                .orElseThrow(() -> new EntityNotFoundException("Booking not found"));
    }

    @Transactional(readOnly = true)
    public Booking getByReference(UUID tenantId, String bookingReference) {
        return bookingRepository.findByBookingReferenceIgnoreCaseAndTenantId(normalizeReference(bookingReference), tenantId)
                .orElseThrow(() -> new EntityNotFoundException("Booking not found"));
    }

    @Transactional(readOnly = true)
    public Booking resolve(UUID tenantId, String identifier) {
        try {
            return get(tenantId, UUID.fromString(identifier));
        } catch (IllegalArgumentException ignored) {
            return getByReference(tenantId, identifier);
        }
    }

    @Transactional(readOnly = true)
    public Booking resolveForAgent(UUID tenantId, UUID agentId, String identifier) {
        Objects.requireNonNull(agentId, "Agent is required");
        try {
            return getForAgent(tenantId, agentId, UUID.fromString(identifier));
        } catch (IllegalArgumentException ignored) {
            return bookingRepository.findByBookingReferenceIgnoreCaseAndTenantIdAndAgent_Id(
                            normalizeReference(identifier), tenantId, agentId
                    )
                    .orElseThrow(() -> new EntityNotFoundException("Booking not found"));
        }
    }

    @Transactional(readOnly = true)
    public List<Booking> findByReferenceSuffixForAgent(
            UUID tenantId,
            UUID agentId,
            String bookingReferenceSuffix
    ) {
        Objects.requireNonNull(tenantId, "Tenant is required");
        Objects.requireNonNull(agentId, "Agent is required");
        var suffix = bookingReferenceSuffix == null
                ? "" : bookingReferenceSuffix.replaceAll("[^A-Za-z0-9]", "").toUpperCase(java.util.Locale.ROOT);
        if (suffix.length() != 4) return List.of();
        var matches = bookingRepository
                .findAllByTenantIdAndAgent_IdAndStatusNotAndBookingReferenceEndingWithIgnoreCase(
                        tenantId,
                        agentId,
                        "cancelled",
                        suffix
                );
        return matches == null ? List.of() : matches;
    }

    @Transactional(readOnly = true)
    public List<Booking> findOnAppointmentDateForAgent(
            UUID tenantId,
            UUID agentId,
            LocalDate date,
            ZoneId timezone
    ) {
        Objects.requireNonNull(tenantId, "Tenant is required");
        Objects.requireNonNull(agentId, "Agent is required");
        Objects.requireNonNull(date, "Appointment date is required");
        Objects.requireNonNull(timezone, "Business timezone is required");
        var start = date.atStartOfDay(timezone).toOffsetDateTime();
        var end = date.plusDays(1).atStartOfDay(timezone).toOffsetDateTime();
        return bookingRepository
                .findAllByTenantIdAndAgent_IdAndStatusNotAndAppointmentAtGreaterThanEqualAndAppointmentAtLessThan(
                        tenantId,
                        agentId,
                        "cancelled",
                        start,
                        end
                );
    }

    @Transactional(readOnly = true)
    public List<CalendarAvailabilitySlot> excludeLocalConflicts(
            UUID tenantId,
            UUID agentId,
            LocalDate date,
            ZoneId timezone,
            List<CalendarAvailabilitySlot> providerSlots
    ) {
        return excludeLocalConflicts(providerSlots, localOccupiedSlots(tenantId, agentId, date, timezone));
    }

    @Transactional(readOnly = true)
    public List<CalendarAvailabilitySlot> localOccupiedSlots(
            UUID tenantId,
            UUID agentId,
            LocalDate date,
            ZoneId timezone
    ) {
        var dayStart = date.atStartOfDay(timezone).toOffsetDateTime();
        var scope = conflictScopeService.resolve(tenantId, agentId);
        return bookingsInWindow(tenantId, scope.agentIds(), dayStart.minusDays(1), dayStart.plusDays(1)).stream()
                .map(booking -> new CalendarAvailabilitySlot(
                        booking.getAppointmentAt(),
                        bookingEnd(booking),
                        "sauti_booking"
                ))
                .toList();
    }

    public List<CalendarAvailabilitySlot> excludeLocalConflicts(
            List<CalendarAvailabilitySlot> providerSlots,
            List<CalendarAvailabilitySlot> occupiedSlots
    ) {
        if (providerSlots == null || providerSlots.isEmpty()) return List.of();
        var occupied = occupiedSlots == null ? List.<CalendarAvailabilitySlot>of() : occupiedSlots;
        return providerSlots.stream()
                .filter(slot -> occupied.stream().noneMatch(existing -> overlaps(
                        slot.start(), slot.end(), existing.start(), existing.end()
                )))
                .toList();
    }

    public Booking create(UUID tenantId, CreateBookingRequest request) {
        var existing = matchingBookingForCall(tenantId, request);
        if (existing.isPresent()) return existing.get();
        Booking booking;
        try {
            booking = persistLocalBooking(tenantId, request);
        } catch (RuntimeException exception) {
            var committed = committedBookingAfterFailure(tenantId, request, exception);
            if (committed.isEmpty()) throw exception;
            booking = committed.orElseThrow();
        }
        runPostSaveActions(booking);
        return booking;
    }

    /**
     * Transaction synchronizations run after the database commit and may still
     * throw back to the caller. Reconcile by the call-scoped idempotency key so
     * a committed booking is never reported as failed or inserted twice.
     */
    private java.util.Optional<Booking> committedBookingAfterFailure(
            UUID tenantId,
            CreateBookingRequest request,
            RuntimeException original
    ) {
        try {
            var committed = matchingBookingForCall(tenantId, request);
            committed.ifPresent(booking -> LOGGER.warn(
                    "Recovered committed booking after create completion failure bookingId={} exception={}",
                    booking.getId(),
                    original.getClass().getSimpleName()
            ));
            return committed;
        } catch (RuntimeException reconciliationFailure) {
            original.addSuppressed(reconciliationFailure);
            return java.util.Optional.empty();
        }
    }

    /**
     * Compatibility overload for existing callers. Calendar synchronization is
     * intentionally durable and asynchronous; a request-scoped provider must
     * never determine whether the Sauti booking is committed.
     */
    public Booking create(UUID tenantId, CreateBookingRequest request, CalendarProvider provider) {
        return create(tenantId, request);
    }

    private java.util.Optional<Booking> matchingBookingForCall(UUID tenantId, CreateBookingRequest request) {
        if (request.callId() == null || request.agentId() == null || request.appointmentAt() == null) {
            return java.util.Optional.empty();
        }
        return bookingRepository
                .findFirstByTenantIdAndCall_IdAndAgent_IdAndStatusNotAndAppointmentAt(
                        tenantId,
                        request.callId(),
                        request.agentId(),
                        "cancelled",
                        request.appointmentAt()
                )
                .filter(existing -> sameBookingRequest(existing, request));
    }

    private boolean sameBookingRequest(Booking existing, CreateBookingRequest request) {
        var requestedDuration = request.durationMinutes() == null ? 60 : request.durationMinutes();
        return Objects.equals(normalized(existing.getCallerName()), normalized(request.callerName()))
                && Objects.equals(normalized(existing.getCallerPhone()), normalized(request.callerPhone()))
                && Objects.equals(normalized(existing.getCallerEmail()), normalized(request.callerEmail()))
                && Objects.equals(normalized(existing.getServiceType()), normalized(request.serviceType()))
                && existing.getDurationMinutes() == requestedDuration;
    }

    private String normalized(String value) {
        return value == null ? "" : value.trim();
    }

    private Booking persistLocalBooking(UUID tenantId, CreateBookingRequest request) {
        return Objects.requireNonNull(requiresNewTransaction.execute(status -> {
        var agent = agentRepository.findByIdAndTenantId(request.agentId(), tenantId)
                .orElseThrow(() -> new EntityNotFoundException("Agent not found"));
        if (!agent.isBookingEnabled()) {
            throw new IllegalArgumentException("Booking is not enabled for this agent");
        }
        var requestedDuration = request.durationMinutes() == null ? 60 : request.durationMinutes();
        var requestedEnd = request.appointmentAt().plusMinutes(requestedDuration);
        var conflictScope = conflictScopeService.resolveAndLock(tenantId, agent.getId());
        var conflicts = bookingsInWindow(
                tenantId,
                conflictScope.agentIds(),
                request.appointmentAt().minusDays(1),
                requestedEnd
        );
        if (conflicts.stream().anyMatch(existing -> overlaps(
                request.appointmentAt(), requestedEnd, existing.getAppointmentAt(), bookingEnd(existing)
        ))) {
            throw new BookingSlotUnavailableException();
        }
        Call call = null;
        if (request.callId() != null) {
            call = callRepository.findByIdAndTenantId(request.callId(), tenantId)
                    .orElseThrow(() -> new EntityNotFoundException("Call not found"));
        }
        var booking = new Booking(
                agent.getTenant(),
                agent,
                call,
                request.callerName(),
                request.callerPhone(),
                request.callerEmail(),
                request.serviceType(),
                request.appointmentAt(), requestedDuration,
                json(request.capturedData())
        );
        if (hasExternalCalendar(agent)) booking.queueCalendarSync();
        else booking.markLocalOnly();
        var persisted = bookingRepository.saveAndFlush(booking);
        eventPublisher.publishEvent(new BookingNotificationService.BookingCreatedEvent(persisted.getId()));
        return persisted;
        }));
    }

    private List<Booking> bookingsInWindow(
            UUID tenantId,
            java.util.Collection<UUID> agentIds,
            java.time.OffsetDateTime start,
            java.time.OffsetDateTime end
    ) {
        var bookings = bookingRepository
                .findAllByTenantIdAndAgent_IdInAndStatusNotAndAppointmentAtGreaterThanEqualAndAppointmentAtLessThan(
                        tenantId, agentIds, "cancelled", start, end
                );
        return bookings == null ? List.of() : bookings;
    }

    private java.time.OffsetDateTime bookingEnd(Booking booking) {
        return booking.getAppointmentAt().plusMinutes(Math.max(1, booking.getDurationMinutes()));
    }

    private boolean overlaps(
            java.time.OffsetDateTime firstStart,
            java.time.OffsetDateTime firstEnd,
            java.time.OffsetDateTime secondStart,
            java.time.OffsetDateTime secondEnd
    ) {
        return firstStart.isBefore(secondEnd) && secondStart.isBefore(firstEnd);
    }

    private void runPostSaveActions(Booking booking) {
        try {
            webhookDeliveryService.bookingCreated(booking);
        } catch (RuntimeException exception) {
            LOGGER.warn("Booking webhook delivery failed bookingId={}: {}", booking.getId(), exception.getClass().getSimpleName());
        }
        try {
            outboundCallService.scheduleReminder(booking);
        } catch (RuntimeException exception) {
            LOGGER.warn("Booking reminder scheduling failed bookingId={}: {}", booking.getId(), exception.getClass().getSimpleName());
        }
    }

    @Transactional
    public Booking cancel(UUID tenantId, UUID bookingId) {
        return cancel(tenantId, bookingId, false);
    }

    /** The caller cancelled through the agent, so the team is told in the console as well. */
    @Transactional
    public Booking cancelForCaller(UUID tenantId, UUID bookingId) {
        return cancel(tenantId, bookingId, true);
    }

    private Booking cancel(UUID tenantId, UUID bookingId, boolean byCaller) {
        var booking = get(tenantId, bookingId);
        booking.cancel();
        queueCalendarRefresh(booking);
        webhookDeliveryService.bookingCancelled(booking);
        eventPublisher.publishEvent(new BookingNotificationService.BookingStatusChangedEvent(
                booking.getId(),
                BookingNotificationService.BookingEmailStatus.CANCELLED,
                null,
                OffsetDateTime.now(),
                byCaller
        ));
        return booking;
    }

    @Transactional
    public Booking reschedule(UUID tenantId, UUID bookingId, BookingDtos.RescheduleBookingRequest request) {
        return reschedule(tenantId, bookingId, request, false);
    }

    /** The caller moved the booking through the agent, so the team is told in the console as well. */
    @Transactional
    public Booking rescheduleForCaller(UUID tenantId, UUID bookingId, BookingDtos.RescheduleBookingRequest request) {
        return reschedule(tenantId, bookingId, request, true);
    }

    private Booking reschedule(UUID tenantId, UUID bookingId, BookingDtos.RescheduleBookingRequest request,
                               boolean byCaller) {
        var booking = get(tenantId, bookingId);
        var previousAppointmentAt = booking.getAppointmentAt();
        booking.reschedule(request.appointmentAt(), request.durationMinutes() == null
                ? booking.getDurationMinutes() : request.durationMinutes());
        queueCalendarRefresh(booking);
        eventPublisher.publishEvent(new BookingNotificationService.BookingStatusChangedEvent(
                booking.getId(),
                BookingNotificationService.BookingEmailStatus.RESCHEDULED,
                previousAppointmentAt,
                OffsetDateTime.now(),
                byCaller
        ));
        return booking;
    }

    @Transactional
    public Booking update(UUID tenantId, UUID bookingId, BookingDtos.UpdateBookingRequest request) {
        var booking = get(tenantId, bookingId);
        booking.updateDetails(
                request.callerName(), request.callerPhone(), request.callerEmail(), request.serviceType(),
                request.appointmentAt(), request.durationMinutes() == null ? booking.getDurationMinutes() : request.durationMinutes(),
                json(request.capturedData())
        );
        queueCalendarRefresh(booking);
        return booking;
    }

    private void queueCalendarRefresh(Booking booking) {
        if (hasExternalCalendar(booking.getAgent()) || booking.getExternalEventId() != null) {
            booking.queueCalendarRefresh();
        } else {
            booking.markLocalOnly();
        }
    }

    @Transactional
    public void delete(UUID tenantId, UUID bookingId) {
        var booking = get(tenantId, bookingId);
        try {
            var provider = providerFor(booking.getAgent());
            if (provider != null) provider.deleteEvent(booking);
        } catch (RuntimeException ignored) {
            // The owner explicitly requested deletion; the local record must still be removed.
        }
        outboundCallService.deleteBookingReminders(tenantId, bookingId);
        callRepository.clearLegacyBookingReference(tenantId, bookingId);
        bookingRepository.delete(booking);
        bookingRepository.flush();
    }

    private String json(java.util.Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value == null ? java.util.Map.of() : value);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Booking details must be valid structured data");
        }
    }

    private CalendarProvider providerFor(com.sauti.agent.Agent agent) {
        try {
            if ("Google Calendar".equalsIgnoreCase(agent.getCalendarProvider())) {
                return calendarProviderFactory.connectedForAgent(agent.getId()).orElse(null);
            }
            return null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private boolean hasExternalCalendar(com.sauti.agent.Agent agent) {
        var configured = agent.getCalendarProvider();
        if (configured == null || configured.isBlank()) return false;
        return !java.util.Set.of("set up later", "provider default", "local", "sauti")
                .contains(configured.trim().toLowerCase(java.util.Locale.ROOT));
    }

    private String normalizeReference(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Booking number is required");
        var normalized = value.trim().toUpperCase(java.util.Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        return normalized.startsWith("SAT") ? "SAT-" + normalized.substring(3) : "SAT-" + normalized;
    }
}
