package com.sauti.analytics;

import com.sauti.analytics.AnalyticsDtos.AfterHoursBehaviorEntry;
import com.sauti.analytics.AnalyticsDtos.AfterHoursResponse;
import com.sauti.analytics.AnalyticsDtos.AgentSummaryEntry;
import com.sauti.analytics.AnalyticsDtos.AnalyticsOverviewResponse;
import com.sauti.analytics.AnalyticsDtos.AnalyticsSummaryResponse;
import com.sauti.analytics.AnalyticsDtos.ChannelBreakdownEntry;
import com.sauti.analytics.AnalyticsDtos.ConnectRateByDayEntry;
import com.sauti.analytics.AnalyticsDtos.DailyVolumeEntry;
import com.sauti.analytics.AnalyticsDtos.FunnelResponse;
import com.sauti.analytics.AnalyticsDtos.IntegrationEventsEntry;
import com.sauti.analytics.AnalyticsDtos.LanguageBreakdownEntry;
import com.sauti.analytics.AnalyticsDtos.MetricDelta;
import com.sauti.analytics.AnalyticsDtos.OutcomeByDayEntry;
import com.sauti.analytics.AnalyticsDtos.SentimentByDayEntry;
import com.sauti.analytics.AnalyticsDtos.TopIntentEntry;
import com.sauti.analytics.AnalyticsDtos.TrendPoint;
import com.sauti.analytics.AnalyticsDtos.TrendsResponse;
import com.sauti.call.CallOutcomes;
import com.sauti.integration.IntegrationDelivery;
import com.sauti.tenant.Tenant;
import com.sauti.tenant.TenantRepository;
import jakarta.persistence.EntityManager;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Workspace analytics, built from one light read of the calls in the range ({@link CallFact}).
 *
 * <ul>
 *   <li>The console's own test calls never count.</li>
 *   <li>Call figures (volume, connect rate, funnel, outcomes, durations) cover voice calls: phone and
 *       the website widget. WhatsApp conversations are counted apart as "conversations".</li>
 *   <li>Channels, languages, intents, sentiment and bookings cover every channel.</li>
 *   <li>Days follow the workspace's timezone.</li>
 * </ul>
 */
@Service
public class AnalyticsService {
    static final String PHONE = "phone";
    static final String WEB = "web";
    static final String WHATSAPP = "whatsapp";
    static final String OTHER = "other";
    private static final List<String> CHANNEL_ORDER = List.of(PHONE, WEB, WHATSAPP);
    private static final int SERIES_SIZE = 5;
    private static final int MAX_DAILY_BUCKETS = 31;
    private static final int MAX_WEEKLY_BUCKET_DAYS = 180;
    static final int MAX_RANGE_DAYS = 366;

    private final TenantRepository tenantRepository;
    private final EntityManager entityManager;

    public AnalyticsService(TenantRepository tenantRepository, EntityManager entityManager) {
        this.tenantRepository = tenantRepository;
        this.entityManager = entityManager;
    }

    /** Everything the Analytics page shows. The agent table always covers every agent. */
    @Transactional(readOnly = true)
    public AnalyticsOverviewResponse overview(UUID tenantId, OffsetDateTime from, OffsetDateTime to, UUID agentId) {
        var range = range(from, to);
        var zone = zone(tenantId);
        var everyAgent = facts(tenantId, range.from(), range.to(), null);
        var facts = agentId == null ? everyAgent : everyAgent.stream().filter(fact -> agentId.equals(fact.agentId())).toList();
        var previous = facts(tenantId, range.previousFrom(), range.from(), agentId);
        return new AnalyticsOverviewResponse(
                range.from().toString(),
                range.to().toString(),
                summaryOf(facts, previous, turnStats(tenantId, range, agentId)),
                outcomesByDay(facts, range, zone),
                connectRateByDay(facts, range, zone),
                funnelOf(facts),
                languagesOf(facts),
                channelsOf(facts),
                intentsOf(facts, 10),
                sentimentByDay(facts, range, zone),
                agentsOf(everyAgent),
                afterHoursOf(facts),
                integrationEvents(tenantId, range, agentId),
                trendsOf(facts, range, zone)
        );
    }

    @Transactional(readOnly = true)
    public AnalyticsSummaryResponse summary(UUID tenantId, OffsetDateTime from, OffsetDateTime to, UUID agentId) {
        var range = range(from, to);
        return summaryOf(facts(tenantId, range, agentId), facts(tenantId, range.previousFrom(), range.from(), agentId),
                turnStats(tenantId, range, agentId));
    }

    @Transactional(readOnly = true)
    public List<LanguageBreakdownEntry> languageBreakdown(UUID tenantId, OffsetDateTime from, OffsetDateTime to, UUID agentId) {
        return languagesOf(facts(tenantId, range(from, to), agentId));
    }

    @Transactional(readOnly = true)
    public List<AgentSummaryEntry> agentSummary(UUID tenantId, OffsetDateTime from, OffsetDateTime to) {
        return agentsOf(facts(tenantId, range(from, to), null));
    }

    /** Voice calls per day for the last {@code days} days in the workspace's timezone, today included. */
    @Transactional(readOnly = true)
    public List<DailyVolumeEntry> dailyVolume(UUID tenantId, int days) {
        var zone = zone(tenantId);
        var to = OffsetDateTime.now(ZoneOffset.UTC);
        var firstDay = to.atZoneSameInstant(zone).toLocalDate().minusDays(days - 1L);
        var from = firstDay.atStartOfDay(zone).toOffsetDateTime();
        var byDay = voice(facts(tenantId, from, to, null)).stream()
                .collect(Collectors.groupingBy(fact -> day(fact, zone), Collectors.counting()));

        var result = new ArrayList<DailyVolumeEntry>(days);
        for (int i = 0; i < days; i++) {
            var date = firstDay.plusDays(i);
            result.add(new DailyVolumeEntry(date.toString(), byDay.getOrDefault(date, 0L)));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public List<OutcomeByDayEntry> outcomesByDay(UUID tenantId, OffsetDateTime from, OffsetDateTime to, UUID agentId) {
        var range = range(from, to);
        return outcomesByDay(facts(tenantId, range, agentId), range, zone(tenantId));
    }

    @Transactional(readOnly = true)
    public List<ConnectRateByDayEntry> connectRateByDay(UUID tenantId, OffsetDateTime from, OffsetDateTime to, UUID agentId) {
        var range = range(from, to);
        return connectRateByDay(facts(tenantId, range, agentId), range, zone(tenantId));
    }

    @Transactional(readOnly = true)
    public FunnelResponse funnel(UUID tenantId, OffsetDateTime from, OffsetDateTime to, UUID agentId) {
        return funnelOf(facts(tenantId, range(from, to), agentId));
    }

    /** Calls per channel: phone (inbound and outbound), web (the website widget) and WhatsApp. */
    @Transactional(readOnly = true)
    public List<ChannelBreakdownEntry> byChannel(UUID tenantId, OffsetDateTime from, OffsetDateTime to, UUID agentId) {
        return channelsOf(facts(tenantId, range(from, to), agentId));
    }

    @Transactional(readOnly = true)
    public List<TopIntentEntry> topIntents(UUID tenantId, OffsetDateTime from, OffsetDateTime to, UUID agentId, int limit) {
        return intentsOf(facts(tenantId, range(from, to), agentId), limit);
    }

    /** Volume, channels, languages and intents per day, week or month (see {@link TrendsResponse}). */
    @Transactional(readOnly = true)
    public TrendsResponse trends(UUID tenantId, OffsetDateTime from, OffsetDateTime to, UUID agentId) {
        var range = range(from, to);
        return trendsOf(facts(tenantId, range, agentId), range, zone(tenantId));
    }

    @Transactional(readOnly = true)
    public List<SentimentByDayEntry> sentimentByDay(UUID tenantId, OffsetDateTime from, OffsetDateTime to, UUID agentId) {
        var range = range(from, to);
        return sentimentByDay(facts(tenantId, range, agentId), range, zone(tenantId));
    }

    @Transactional(readOnly = true)
    public AfterHoursResponse afterHours(UUID tenantId, OffsetDateTime from, OffsetDateTime to, UUID agentId) {
        return afterHoursOf(facts(tenantId, range(from, to), agentId));
    }

    @Transactional(readOnly = true)
    public List<IntegrationEventsEntry> integrationEvents(UUID tenantId, OffsetDateTime from, OffsetDateTime to, UUID agentId) {
        return integrationEvents(tenantId, range(from, to), agentId);
    }

    /**
     * The range as CSV, one row per period (the same days, weeks or months as the trends). Every value
     * is a date or a number, so no cell can be read as a spreadsheet formula.
     */
    @Transactional(readOnly = true)
    public String exportCsv(UUID tenantId, OffsetDateTime from, OffsetDateTime to, UUID agentId) {
        var range = range(from, to);
        var zone = zone(tenantId);
        var buckets = buckets(facts(tenantId, range, agentId), range, zone);
        var csv = new StringBuilder("period_start,calls,phone_calls,website_calls,whatsapp_conversations,"
                + "answered_calls,missed_calls,bookings,transfers,talk_time_seconds\r\n");
        buckets.points().forEach((start, facts) -> {
            var voice = voice(facts);
            csv.append(start).append(',')
                    .append(voice.size()).append(',')
                    .append(count(facts, fact -> PHONE.equals(channel(fact)))).append(',')
                    .append(count(facts, fact -> WEB.equals(channel(fact)))).append(',')
                    .append(count(facts, fact -> WHATSAPP.equals(channel(fact)))).append(',')
                    .append(count(voice, this::isConnected)).append(',')
                    .append(count(voice, fact -> CallOutcomes.isMissed(fact.outcome()))).append(',')
                    .append(count(facts, this::isBooked)).append(',')
                    .append(count(voice, fact -> "transferred".equals(outcome(fact)))).append(',')
                    .append(voice.stream().mapToLong(this::talkSeconds).sum())
                    .append("\r\n");
        });
        return csv.toString();
    }

    /** The channel a call came in on. Console test calls are "test" and never reach the figures. */
    static String channel(CallFact fact) {
        return channel(fact.direction());
    }

    static String channel(String direction) {
        var value = direction == null ? "" : direction.trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "inbound", "outbound" -> PHONE;
            case WEB -> WEB;
            case WHATSAPP -> WHATSAPP;
            case "test" -> "test";
            default -> OTHER;
        };
    }

    // ---- figures from facts ----

    private AnalyticsSummaryResponse summaryOf(List<CallFact> facts, List<CallFact> previousFacts, TurnStats turns) {
        var current = summaryStats(facts);
        var previous = summaryStats(previousFacts);
        double avgTurns = current.totalCalls() > 0 ? (double) turns.count() / current.totalCalls() : 0.0;
        return new AnalyticsSummaryResponse(
                current.totalCalls(),
                current.totalCalls(),
                current.connectedCalls(),
                current.completedCalls(),
                current.faqAnsweredCalls(),
                current.transferredCalls(),
                current.voicemailCalls(),
                current.bookingCalls(),
                current.totalDurationSeconds(),
                current.connectRate(),
                current.averageDurationSeconds(),
                avgTurns,
                turns.avgSttMs(),
                turns.avgLlmMs(),
                turns.avgTtsMs(),
                delta(current.totalCalls(), previous.totalCalls()),
                delta(current.connectRate(), previous.connectRate()),
                delta(current.totalDurationSeconds(), previous.totalDurationSeconds()),
                delta(current.averageDurationSeconds(), previous.averageDurationSeconds()),
                delta(current.bookingCalls(), previous.bookingCalls()),
                delta(current.transferredCalls(), previous.transferredCalls()),
                current.conversations(),
                delta(current.conversations(), previous.conversations())
        );
    }

    private List<OutcomeByDayEntry> outcomesByDay(List<CallFact> facts, Range range, ZoneId zone) {
        var grouped = byDay(voice(facts), zone);
        return days(range, zone).stream()
                .map(date -> {
                    var dayFacts = grouped.getOrDefault(date, List.of());
                    return new OutcomeByDayEntry(
                            date.toString(),
                            count(dayFacts, fact -> "completed".equals(outcomeBucket(fact))),
                            count(dayFacts, fact -> "transferred".equals(outcome(fact))),
                            count(dayFacts, fact -> "voicemail".equals(outcome(fact))),
                            count(dayFacts, fact -> "no_answer".equals(outcome(fact)) || "unanswered".equals(outcome(fact))),
                            count(dayFacts, fact -> "busy".equals(outcome(fact))),
                            count(dayFacts, fact -> "failed".equals(outcome(fact)) || "canceled".equals(outcome(fact))),
                            count(dayFacts, CallFact::afterHours)
                    );
                })
                .toList();
    }

    private List<ConnectRateByDayEntry> connectRateByDay(List<CallFact> facts, Range range, ZoneId zone) {
        var grouped = byDay(voice(facts), zone);
        return days(range, zone).stream()
                .map(date -> {
                    var dayFacts = grouped.getOrDefault(date, List.of());
                    long attempts = dayFacts.size();
                    long connected = count(dayFacts, this::isConnected);
                    return new ConnectRateByDayEntry(date.toString(), attempts, connected, percent(connected, attempts));
                })
                .toList();
    }

    private FunnelResponse funnelOf(List<CallFact> facts) {
        var stats = summaryStats(facts);
        return new FunnelResponse(stats.totalCalls(), stats.connectedCalls(), stats.completedCalls());
    }

    private List<LanguageBreakdownEntry> languagesOf(List<CallFact> facts) {
        return ranked(facts, this::language).entrySet().stream()
                .map(entry -> new LanguageBreakdownEntry(entry.getKey(), entry.getValue()))
                .toList();
    }

    private List<ChannelBreakdownEntry> channelsOf(List<CallFact> facts) {
        return facts.stream()
                .collect(Collectors.groupingBy(AnalyticsService::channel, Collectors.toList()))
                .entrySet().stream()
                .map(entry -> {
                    var channelFacts = entry.getValue();
                    long connected = count(channelFacts, this::isConnected);
                    return new ChannelBreakdownEntry(
                            entry.getKey(),
                            channelFacts.size(),
                            connected,
                            count(channelFacts, this::isCompleted),
                            count(channelFacts, this::isBooked),
                            percent(connected, channelFacts.size())
                    );
                })
                .sorted(Comparator.comparingLong(ChannelBreakdownEntry::totalCalls).reversed())
                .toList();
    }

    private List<TopIntentEntry> intentsOf(List<CallFact> facts, int limit) {
        return ranked(facts, this::intent).entrySet().stream()
                .limit(Math.max(1, Math.min(25, limit)))
                .map(entry -> new TopIntentEntry(entry.getKey(), entry.getValue()))
                .toList();
    }

    private List<AgentSummaryEntry> agentsOf(List<CallFact> facts) {
        return facts.stream()
                .collect(Collectors.groupingBy(CallFact::agentId, LinkedHashMap::new, Collectors.toList()))
                .entrySet().stream()
                .map(entry -> {
                    var agentFacts = entry.getValue();
                    var stats = summaryStats(agentFacts);
                    return new AgentSummaryEntry(
                            entry.getKey(),
                            agentFacts.get(0).agentName(),
                            stats.totalCalls(),
                            stats.connectedCalls(),
                            stats.bookingCalls(),
                            stats.connectRate(),
                            stats.averageDurationSeconds(),
                            stats.conversations()
                    );
                })
                .sorted(Comparator.comparingLong((AgentSummaryEntry entry) -> entry.totalCalls() + entry.conversations()).reversed())
                .toList();
    }

    private List<SentimentByDayEntry> sentimentByDay(List<CallFact> facts, Range range, ZoneId zone) {
        var grouped = byDay(facts.stream().filter(fact -> !normalize(fact.sentiment()).isEmpty()).toList(), zone);
        return days(range, zone).stream()
                .map(date -> {
                    var dayFacts = grouped.getOrDefault(date, List.of());
                    long analysed = dayFacts.size();
                    double score = analysed == 0 ? 0.0 : dayFacts.stream().mapToDouble(fact -> sentimentScore(fact.sentiment())).average().orElse(0.0);
                    return new SentimentByDayEntry(
                            date.toString(),
                            analysed,
                            score,
                            count(dayFacts, fact -> "positive".equals(normalize(fact.sentiment()))),
                            count(dayFacts, fact -> "neutral".equals(normalize(fact.sentiment()))),
                            count(dayFacts, fact -> "negative".equals(normalize(fact.sentiment()))),
                            count(dayFacts, fact -> "mixed".equals(normalize(fact.sentiment())))
                    );
                })
                .toList();
    }

    private AfterHoursResponse afterHoursOf(List<CallFact> facts) {
        var afterHoursFacts = voice(facts).stream().filter(CallFact::afterHours).toList();
        var stats = summaryStats(afterHoursFacts);
        var behaviors = afterHoursFacts.stream()
                .collect(Collectors.groupingBy(fact -> blankTo(fact.afterHoursBehavior(), "unknown"), Collectors.counting()))
                .entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .map(entry -> new AfterHoursBehaviorEntry(entry.getKey(), entry.getValue()))
                .toList();
        return new AfterHoursResponse(stats.totalCalls(), stats.connectedCalls(), stats.completedCalls(), behaviors);
    }

    private TrendsResponse trendsOf(List<CallFact> facts, Range range, ZoneId zone) {
        var buckets = buckets(facts, range, zone);
        var channels = CHANNEL_ORDER.stream()
                .filter(channel -> facts.stream().anyMatch(fact -> channel.equals(channel(fact))))
                .toList();
        var languages = series(facts, this::language);
        var intents = series(facts, this::intent);
        var points = buckets.points().entrySet().stream()
                .map(entry -> new TrendPoint(
                        entry.getKey().toString(),
                        entry.getValue().size(),
                        tally(entry.getValue(), channels, AnalyticsService::channel),
                        tally(entry.getValue(), languages, this::language),
                        tally(entry.getValue(), intents, this::intent)))
                .toList();
        return new TrendsResponse(buckets.kind(), zone.getId(), channels, languages, intents, points);
    }

    /** Facts grouped into days (up to 31 days), weeks from Monday (up to 180) or calendar months. */
    private Buckets buckets(List<CallFact> facts, Range range, ZoneId zone) {
        var days = days(range, zone);
        var firstDay = days.get(0);
        var kind = days.size() <= MAX_DAILY_BUCKETS ? "day" : days.size() <= MAX_WEEKLY_BUCKET_DAYS ? "week" : "month";
        Function<LocalDate, LocalDate> bucketOf = date -> {
            var start = switch (kind) {
                case "week" -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                case "month" -> date.withDayOfMonth(1);
                default -> date;
            };
            return start.isBefore(firstDay) ? firstDay : start;
        };
        var points = new LinkedHashMap<LocalDate, List<CallFact>>();
        days.forEach(date -> points.putIfAbsent(bucketOf.apply(date), new ArrayList<>()));
        facts.forEach(fact -> {
            var bucket = points.get(bucketOf.apply(day(fact, zone)));
            if (bucket != null) bucket.add(fact);
        });
        return new Buckets(kind, points);
    }

    private List<IntegrationEventsEntry> integrationEvents(UUID tenantId, Range range, UUID agentId) {
        var query = """
                select d from IntegrationDelivery d
                join Call c on c.id = d.callId
                where d.tenantId = :tenantId
                  and c.direction <> 'test'
                  and d.createdAt between :from and :to
                """;
        if (agentId != null) {
            query += " and c.agent.id = :agentId";
        }
        var typedQuery = entityManager.createQuery(query, IntegrationDelivery.class)
                .setParameter("tenantId", tenantId)
                .setParameter("from", range.from())
                .setParameter("to", range.to());
        if (agentId != null) {
            typedQuery.setParameter("agentId", agentId);
        }
        return typedQuery.getResultList().stream()
                .collect(Collectors.groupingBy(delivery -> blankTo(delivery.getProvider(), "unknown"), Collectors.toList()))
                .entrySet().stream()
                .map(entry -> {
                    var deliveries = entry.getValue();
                    return new IntegrationEventsEntry(
                            entry.getKey(),
                            deliveries.size(),
                            count(deliveries, delivery -> "delivered".equals(normalize(delivery.getStatus()))),
                            count(deliveries, delivery -> "failed".equals(normalize(delivery.getStatus()))),
                            count(deliveries, delivery -> "retrying".equals(normalize(delivery.getStatus())) || "pending".equals(normalize(delivery.getStatus())))
                    );
                })
                .sorted(Comparator.comparingLong(IntegrationEventsEntry::attempted).reversed())
                .toList();
    }

    // ---- reading ----

    private List<CallFact> facts(UUID tenantId, Range range, UUID agentId) {
        return facts(tenantId, range.from(), range.to(), agentId);
    }

    /** The calls in the window, test calls left out, oldest first. Only the columns analytics needs. */
    private List<CallFact> facts(UUID tenantId, OffsetDateTime from, OffsetDateTime to, UUID agentId) {
        var query = """
                select new com.sauti.analytics.CallFact(
                    c.id, a.id, a.name, a.afterHoursBehavior, c.direction, c.startedAt, c.durationSeconds,
                    c.outcome, c.languageDetected, c.intent, c.sentiment, c.afterHours,
                    case when exists (select b.id from Booking b where b.call.id = c.id) then true else false end)
                from Call c join c.agent a
                where c.tenant.id = :tenantId
                  and c.direction <> 'test'
                  and c.startedAt between :from and :to
                """;
        if (agentId != null) {
            query += " and a.id = :agentId";
        }
        query += " order by c.startedAt asc";
        var typedQuery = entityManager.createQuery(query, CallFact.class)
                .setParameter("tenantId", tenantId)
                .setParameter("from", from)
                .setParameter("to", to);
        if (agentId != null) {
            typedQuery.setParameter("agentId", agentId);
        }
        return typedQuery.getResultList();
    }

    /** Turn counts and latencies for voice calls in the range (WhatsApp messages are not turns of a call). */
    private TurnStats turnStats(UUID tenantId, Range range, UUID agentId) {
        var query = """
                select count(t), coalesce(avg(t.sttLatencyMs), 0), coalesce(avg(t.llmLatencyMs), 0), coalesce(avg(t.ttsLatencyMs), 0)
                from CallTurn t
                where t.tenant.id = :tenantId
                  and t.call.direction in ('inbound', 'outbound', 'web')
                  and t.call.startedAt between :from and :to
                """;
        if (agentId != null) {
            query += " and t.call.agent.id = :agentId";
        }
        var typedQuery = entityManager.createQuery(query, Object[].class)
                .setParameter("tenantId", tenantId)
                .setParameter("from", range.from())
                .setParameter("to", range.to());
        if (agentId != null) {
            typedQuery.setParameter("agentId", agentId);
        }
        var row = typedQuery.getSingleResult();
        return new TurnStats(number(row[0]).longValue(), number(row[1]).doubleValue(), number(row[2]).doubleValue(), number(row[3]).doubleValue());
    }

    private ZoneId zone(UUID tenantId) {
        try {
            return tenantRepository.findById(tenantId)
                    .map(Tenant::getTimezone)
                    .filter(value -> value != null && !value.isBlank())
                    .map(ZoneId::of)
                    .orElse(ZoneOffset.UTC);
        } catch (RuntimeException invalid) {
            return ZoneOffset.UTC;
        }
    }

    // ---- classification ----

    private SummaryStats summaryStats(List<CallFact> facts) {
        var voice = voice(facts);
        long total = voice.size();
        long connected = count(voice, this::isConnected);
        long completed = count(voice, this::isCompleted);
        long faq = count(voice, fact -> "faq_answered".equals(outcome(fact)));
        long transferred = count(voice, fact -> "transferred".equals(outcome(fact)));
        long voicemail = count(voice, fact -> "voicemail".equals(outcome(fact)));
        long booking = count(facts, this::isBooked);
        long conversations = count(facts, fact -> WHATSAPP.equals(channel(fact)));
        var talked = voice.stream().mapToLong(this::talkSeconds).filter(seconds -> seconds > 0).toArray();
        long totalDuration = java.util.Arrays.stream(talked).sum();
        double averageDuration = talked.length == 0 ? 0.0 : (double) totalDuration / talked.length;
        return new SummaryStats(total, connected, completed, faq, transferred, voicemail, booking, conversations,
                totalDuration, percent(connected, total), averageDuration);
    }

    private List<CallFact> voice(List<CallFact> facts) {
        return facts.stream().filter(fact -> !WHATSAPP.equals(channel(fact))).toList();
    }

    private long talkSeconds(CallFact fact) {
        return fact.durationSeconds() == null ? 0 : Math.max(0, fact.durationSeconds());
    }

    private boolean isBooked(CallFact fact) {
        return fact.booked() || "booking_made".equals(outcome(fact));
    }

    private boolean isConnected(CallFact fact) {
        return !CallOutcomes.isMissed(fact.outcome());
    }

    private boolean isCompleted(CallFact fact) {
        return CallOutcomes.isAnswered(fact.outcome());
    }

    private String outcomeBucket(CallFact fact) {
        var outcome = outcome(fact);
        return switch (outcome) {
            case "transferred", "voicemail", "no_answer", "busy", "failed" -> outcome;
            default -> isCompleted(fact) ? "completed" : outcome;
        };
    }

    private String outcome(CallFact fact) {
        return normalize(fact.outcome());
    }

    private String language(CallFact fact) {
        return normalize(fact.language());
    }

    private String intent(CallFact fact) {
        return normalize(fact.intent());
    }

    /** Non-blank values by how often they occur, most common first (ties alphabetical). */
    private Map<String, Long> ranked(List<CallFact> facts, Function<CallFact, String> key) {
        return facts.stream()
                .map(key)
                .filter(value -> !value.isBlank())
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()))
                .entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));
    }

    /** The most common values as chart series, with "other" last when anything else occurs. */
    private List<String> series(List<CallFact> facts, Function<CallFact, String> key) {
        var ranked = new ArrayList<>(ranked(facts, key).keySet());
        if (ranked.size() <= SERIES_SIZE) return ranked;
        var top = new ArrayList<>(ranked.subList(0, SERIES_SIZE));
        top.add(OTHER);
        return top;
    }

    private Map<String, Long> tally(List<CallFact> facts, List<String> series, Function<CallFact, String> key) {
        var counts = new LinkedHashMap<String, Long>();
        series.forEach(name -> counts.put(name, 0L));
        var hasOther = series.contains(OTHER);
        for (var fact : facts) {
            var value = key.apply(fact);
            if (value.isBlank()) continue;
            if (counts.containsKey(value)) {
                counts.merge(value, 1L, Long::sum);
            } else if (hasOther) {
                counts.merge(OTHER, 1L, Long::sum);
            }
        }
        return counts;
    }

    private Map<LocalDate, List<CallFact>> byDay(List<CallFact> facts, ZoneId zone) {
        return facts.stream().collect(Collectors.groupingBy(fact -> day(fact, zone), Collectors.toList()));
    }

    private static LocalDate day(CallFact fact, ZoneId zone) {
        return fact.startedAt().atZoneSameInstant(zone).toLocalDate();
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private double sentimentScore(String sentiment) {
        return switch (normalize(sentiment)) {
            case "positive" -> 1.0;
            case "negative" -> -1.0;
            default -> 0.0;
        };
    }

    private <T> long count(List<T> values, Predicate<T> predicate) {
        return values.stream().filter(predicate).count();
    }

    private static Number number(Object value) {
        return value instanceof Number number ? number : 0;
    }

    private double percent(double numerator, double denominator) {
        return denominator <= 0 ? 0.0 : (numerator / denominator) * 100.0;
    }

    private MetricDelta delta(double current, double previous) {
        double percentChange = previous == 0.0 ? (current == 0.0 ? 0.0 : 100.0) : ((current - previous) / previous) * 100.0;
        return new MetricDelta(current, previous, percentChange);
    }

    /** Defaults to the last 30 days; never longer than {@link #MAX_RANGE_DAYS}. */
    private Range range(OffsetDateTime from, OffsetDateTime to) {
        var resolvedTo = to == null ? OffsetDateTime.now(ZoneOffset.UTC) : to;
        var resolvedFrom = from == null ? resolvedTo.minusDays(30) : from;
        if (!resolvedFrom.isBefore(resolvedTo)) {
            resolvedFrom = resolvedTo.minusDays(30);
        }
        if (resolvedFrom.isBefore(resolvedTo.minusDays(MAX_RANGE_DAYS))) {
            resolvedFrom = resolvedTo.minusDays(MAX_RANGE_DAYS);
        }
        long seconds = Math.max(1, ChronoUnit.SECONDS.between(resolvedFrom, resolvedTo));
        return new Range(resolvedFrom, resolvedTo, resolvedFrom.minusSeconds(seconds));
    }

    private List<LocalDate> days(Range range, ZoneId zone) {
        var start = range.from().atZoneSameInstant(zone).toLocalDate();
        var end = range.to().atZoneSameInstant(zone).toLocalDate();
        var days = new ArrayList<LocalDate>();
        for (var date = start; !date.isAfter(end); date = date.plusDays(1)) {
            days.add(date);
        }
        return days;
    }

    private record Range(OffsetDateTime from, OffsetDateTime to, OffsetDateTime previousFrom) {
    }

    private record Buckets(String kind, LinkedHashMap<LocalDate, List<CallFact>> points) {
    }

    private record TurnStats(long count, double avgSttMs, double avgLlmMs, double avgTtsMs) {
    }

    private record SummaryStats(
            long totalCalls,
            long connectedCalls,
            long completedCalls,
            long faqAnsweredCalls,
            long transferredCalls,
            long voicemailCalls,
            long bookingCalls,
            long conversations,
            long totalDurationSeconds,
            double connectRate,
            double averageDurationSeconds
    ) {
    }
}
