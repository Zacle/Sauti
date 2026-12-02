package com.sauti.analytics;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AnalyticsDtos {
    private AnalyticsDtos() {
    }

    public record MetricDelta(double value, double previousValue, double percentChange) {
    }

    /**
     * Call figures cover voice calls (phone and website). WhatsApp conversations are counted apart in
     * {@code conversations}. Bookings count every channel.
     */
    public record AnalyticsSummaryResponse(
            long totalCalls,
            long attemptedCalls,
            long connectedCalls,
            long completedCalls,
            long faqAnsweredCalls,
            long transferredCalls,
            long voicemailCalls,
            long bookingCalls,
            long totalDurationSeconds,
            double connectRate,
            double averageDurationSeconds,
            double avgTurnsPerCall,
            double avgSttLatencyMs,
            double avgLlmLatencyMs,
            double avgTtsLatencyMs,
            MetricDelta totalCallsDelta,
            MetricDelta connectRateDelta,
            MetricDelta totalDurationSecondsDelta,
            MetricDelta averageDurationSecondsDelta,
            MetricDelta bookingCallsDelta,
            MetricDelta transferredCallsDelta,
            long conversations,
            MetricDelta conversationsDelta
    ) {
    }

    public record LanguageBreakdownEntry(String language, long callCount) {
    }

    public record AgentSummaryEntry(
            UUID agentId,
            String agentName,
            long totalCalls,
            long connectedCalls,
            long bookingCalls,
            double connectRate,
            double avgDurationSeconds,
            long conversations
    ) {
    }

    public record DailyVolumeEntry(String date, long callCount) {
    }

    public record OutcomeByDayEntry(
            String date,
            long completed,
            long transferred,
            long voicemail,
            long noAnswer,
            long busy,
            long failed,
            long afterHours
    ) {
    }

    public record ConnectRateByDayEntry(String date, long attempts, long connected, double rate) {
    }

    public record FunnelResponse(long attempted, long connected, long completed) {
    }

    public record ChannelBreakdownEntry(
            String channel,
            long totalCalls,
            long connectedCalls,
            long completedCalls,
            long bookingCalls,
            double connectRate
    ) {
    }

    public record TopIntentEntry(String intent, long callCount) {
    }

    public record SentimentByDayEntry(
            String date,
            long analysedCalls,
            double averageScore,
            long positive,
            long neutral,
            long negative,
            long mixed
    ) {
    }

    public record AfterHoursResponse(long totalCalls, long connectedCalls, long completedCalls, List<AfterHoursBehaviorEntry> behaviors) {
    }

    public record AfterHoursBehaviorEntry(String behavior, long callCount) {
    }

    public record IntegrationEventsEntry(String provider, long attempted, long delivered, long failed, long retrying) {
    }

    /**
     * Calls per period, split by channel, language and intent. {@code bucket} is "day" for ranges up
     * to 31 days, "week" (weeks start on Monday) up to 180 days and "month" beyond. The language and intent series
     * hold the five most common values; the rest are counted under "other".
     */
    public record TrendsResponse(
            String bucket,
            String timezone,
            List<String> channels,
            List<String> languages,
            List<String> intents,
            List<TrendPoint> points
    ) {
    }

    /** Everything the Analytics page shows, from one read of the calls in the range. */
    public record AnalyticsOverviewResponse(
            String from,
            String to,
            AnalyticsSummaryResponse summary,
            List<OutcomeByDayEntry> outcomesByDay,
            List<ConnectRateByDayEntry> connectRateByDay,
            FunnelResponse funnel,
            List<LanguageBreakdownEntry> languages,
            List<ChannelBreakdownEntry> channels,
            List<TopIntentEntry> topIntents,
            List<SentimentByDayEntry> sentimentByDay,
            List<AgentSummaryEntry> agents,
            AfterHoursResponse afterHours,
            List<IntegrationEventsEntry> integrationEvents,
            TrendsResponse trends
    ) {
    }

    public record TrendPoint(
            String date,
            long total,
            Map<String, Long> channels,
            Map<String, Long> languages,
            Map<String, Long> intents
    ) {
    }
}
