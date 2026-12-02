package com.sauti.analytics;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sauti.agent.AgentRepository;
import com.sauti.auth.application.AuthRateLimitService;
import com.sauti.calendar.Booking;
import com.sauti.calendar.BookingRepository;
import com.sauti.call.Call;
import com.sauti.call.CallRepository;
import com.sauti.testsupport.TestAccounts;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The owner sees real customer calls over time: by channel, language and intent, in their own timezone. */
@SpringBootTest
@AutoConfigureMockMvc
class AnalyticsApiTest {
    private static final ZoneId NAIROBI = ZoneId.of("Africa/Nairobi");

    @Autowired MockMvc mvc;
    @Autowired TestAccounts accounts;
    @Autowired ObjectMapper json;
    @Autowired AgentRepository agents;
    @Autowired CallRepository calls;
    @Autowired BookingRepository bookings;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean AuthRateLimitService rateLimits;

    @Test
    void countsCustomerCallsByChannelLanguageAndIntentInTheWorkspaceTimezone() throws Exception {
        var owner = accounts.owner("Trend Clinic", "trends-" + System.nanoTime() + "@example.com", "KE");
        jdbc.update("update tenants set timezone = 'Africa/Nairobi' where id = ?", owner.workspaceId());
        var agentId = agent(owner);

        var todayStart = OffsetDateTime.now(ZoneOffset.UTC).atZoneSameInstant(NAIROBI).toLocalDate().atStartOfDay(NAIROBI);
        var yesterday = todayStart.minusDays(1).toLocalDate();
        // 00:30 in Nairobi is 21:30 UTC the day before: it belongs to "yesterday", not the day before.
        var justAfterMidnight = todayStart.minusDays(1).plusMinutes(30).toOffsetDateTime();
        var earlier = todayStart.minusDays(3).plusHours(10).toOffsetDateTime();

        // A phone call where a booking was made, though the call itself only says "completed".
        var booked = call(agentId, "inbound", "completed", "en", "book_cleaning", justAfterMidnight, 120);
        booking(booked);
        call(agentId, "web", "completed", "en", "book_cleaning", earlier, 60);
        call(agentId, "whatsapp", "conversation_closed", "sw", "opening_hours", earlier, 7200);
        call(agentId, "inbound", "unanswered", null, null, earlier, 0);
        // Console test calls never count.
        call(agentId, "test", "completed", "fr", "testing_the_agent", earlier, 300);

        var from = todayStart.minusDays(6).toOffsetDateTime().toString();
        var to = OffsetDateTime.now(ZoneOffset.UTC).toString();
        var range = "from=" + from + "&to=" + to;

        // Calls are phone and website; the WhatsApp thread is a conversation, counted apart.
        analytics(owner, "/summary", range)
                .andExpect(jsonPath("$.totalCalls").value(3))
                .andExpect(jsonPath("$.connectedCalls").value(2))
                .andExpect(jsonPath("$.conversations").value(1))
                .andExpect(jsonPath("$.bookingCalls").value(1))
                // Talk time is voice only: 120 + 60 seconds, not the two-hour WhatsApp thread.
                .andExpect(jsonPath("$.totalDurationSeconds").value(180));

        analytics(owner, "/by-channel", range)
                .andExpect(jsonPath("$[*].channel", not(hasItem("inbound"))))
                .andExpect(jsonPath("$[*].channel", not(hasItem("test"))))
                .andExpect(jsonPath("$[?(@.channel == 'phone')].totalCalls").value(2))
                .andExpect(jsonPath("$[?(@.channel == 'web')].totalCalls").value(1))
                .andExpect(jsonPath("$[?(@.channel == 'whatsapp')].totalCalls").value(1));

        analytics(owner, "/by-language", range)
                .andExpect(jsonPath("$[*].language", contains("en", "sw")));
        analytics(owner, "/top-intents", range)
                .andExpect(jsonPath("$[0].intent").value("book_cleaning"))
                .andExpect(jsonPath("$[0].callCount").value(2))
                .andExpect(jsonPath("$[*].intent", not(hasItem("testing_the_agent"))));

        analytics(owner, "/outcomes-by-day", range)
                .andExpect(jsonPath("$[?(@.date == '" + yesterday + "')].completed").value(1))
                .andExpect(jsonPath("$[?(@.date == '" + yesterday.minusDays(1) + "')].completed").value(0));

        analytics(owner, "/trends", range)
                .andExpect(jsonPath("$.bucket").value("day"))
                .andExpect(jsonPath("$.timezone").value("Africa/Nairobi"))
                .andExpect(jsonPath("$.channels", contains("phone", "web", "whatsapp")))
                .andExpect(jsonPath("$.languages", contains("en", "sw")))
                .andExpect(jsonPath("$.intents", contains("book_cleaning", "opening_hours")))
                .andExpect(jsonPath("$.points.length()").value(7))
                .andExpect(jsonPath("$.points[?(@.date == '" + yesterday + "')].total").value(1))
                .andExpect(jsonPath("$.points[?(@.date == '" + yesterday + "')].channels.phone").value(1))
                .andExpect(jsonPath("$.points[?(@.date == '" + yesterday.minusDays(2) + "')].total").value(3))
                .andExpect(jsonPath("$.points[?(@.date == '" + yesterday.minusDays(2) + "')].languages.sw").value(1));

        // The page reads all of this in one request.
        analytics(owner, "/overview", range)
                .andExpect(jsonPath("$.summary.totalCalls").value(3))
                .andExpect(jsonPath("$.summary.conversations").value(1))
                .andExpect(jsonPath("$.funnel.attempted").value(3))
                .andExpect(jsonPath("$.channels.length()").value(3))
                .andExpect(jsonPath("$.agents[0].totalCalls").value(3))
                .andExpect(jsonPath("$.agents[0].conversations").value(1))
                .andExpect(jsonPath("$.trends.points.length()").value(7));

        var csv = mvc.perform(get(owner.path("/analytics/export")).header("Authorization", owner.bearer())
                        .param("from", from).param("to", to))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("sauti-analytics.csv")))
                .andReturn().getResponse().getContentAsString();
        var lines = csv.split("\r\n");
        org.assertj.core.api.Assertions.assertThat(lines[0]).isEqualTo("period_start,calls,phone_calls,website_calls,whatsapp_conversations,answered_calls,missed_calls,bookings,transfers,talk_time_seconds");
        org.assertj.core.api.Assertions.assertThat(lines).hasSize(8)
                .contains(yesterday + ",1,1,0,0,1,0,1,0,120")
                .contains(yesterday.minusDays(2) + ",2,1,1,1,1,1,0,0,60");

        // The Agents page booking rate counts the booking made on the "completed" phone call.
        mvc.perform(get(owner.path("/agents/stats")).header("Authorization", owner.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].bookingCalls").value(1));
    }

    @Test
    void rangesOverHalfAYearAreGroupedByMonthAndCappedAtAYear() throws Exception {
        var owner = accounts.owner("Month Clinic", "months-" + System.nanoTime() + "@example.com", "KE");
        jdbc.update("update tenants set timezone = 'UTC' where id = ?", owner.workspaceId());
        var agentId = agent(owner);
        var to = OffsetDateTime.now(ZoneOffset.UTC);
        call(agentId, "inbound", "completed", "en", "pricing", to.minusDays(40), 30);
        // Older than a year: outside even the longest range.
        call(agentId, "inbound", "completed", "en", "pricing", to.minusDays(500), 30);

        analytics(owner, "/overview", "from=" + to.minusYears(5) + "&to=" + to)
                .andExpect(jsonPath("$.from").value(to.minusDays(366).toString()))
                .andExpect(jsonPath("$.trends.bucket").value("month"))
                .andExpect(jsonPath("$.summary.totalCalls").value(1))
                .andExpect(jsonPath("$.trends.points[1].date").value(to.minusDays(366).toLocalDate().plusMonths(1).withDayOfMonth(1).toString()));
    }

    @Test
    void longRangesAreGroupedByWeekAndRareValuesFallUnderOther() throws Exception {
        var owner = accounts.owner("Week Clinic", "weeks-" + System.nanoTime() + "@example.com", "KE");
        jdbc.update("update tenants set timezone = 'UTC' where id = ?", owner.workspaceId());
        var agentId = agent(owner);
        var when = OffsetDateTime.now(ZoneOffset.UTC).minusDays(2).withNano(0);
        for (var intent : new String[] {"a", "a", "b", "c", "d", "e", "f", "g"}) {
            call(agentId, "inbound", "completed", "en", intent, when, 30);
        }
        var week = when.toLocalDate().with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));

        var to = OffsetDateTime.now(ZoneOffset.UTC);
        analytics(owner, "/trends", "from=" + to.minusDays(90) + "&to=" + to)
                .andExpect(jsonPath("$.bucket").value("week"))
                .andExpect(jsonPath("$.intents", contains("a", "b", "c", "d", "e", "other")))
                .andExpect(jsonPath("$.points[?(@.date == '" + week + "')].intents.a").value(2))
                .andExpect(jsonPath("$.points[?(@.date == '" + week + "')].intents.other").value(2));
    }

    @Test
    void neverCountsAnotherWorkspacesCalls() throws Exception {
        var owner = accounts.owner("Own Analytics", "own-an-" + System.nanoTime() + "@example.com", "KE");
        var other = accounts.owner("Other Analytics", "other-an-" + System.nanoTime() + "@example.com", "KE");
        agent(owner);
        call(agent(other), "inbound", "completed", "en", "private", OffsetDateTime.now(ZoneOffset.UTC).minusHours(2), 60);

        var to = OffsetDateTime.now(ZoneOffset.UTC);
        var range = "from=" + to.minusDays(7) + "&to=" + to;
        analytics(owner, "/summary", range).andExpect(jsonPath("$.totalCalls").value(0));
        analytics(owner, "/trends", range)
                .andExpect(jsonPath("$.channels.length()").value(0))
                .andExpect(jsonPath("$.intents.length()").value(0));
    }

    private ResultActions analytics(TestAccounts.Member owner, String path, String query) throws Exception {
        var request = get(owner.path("/analytics" + path)).header("Authorization", owner.bearer());
        for (var pair : query.split("&")) {
            var split = pair.indexOf('=');
            request.param(pair.substring(0, split), pair.substring(split + 1));
        }
        return mvc.perform(request).andExpect(status().isOk());
    }

    private Call call(UUID agentId, String direction, String outcome, String language, String intent,
                      OffsetDateTime startedAt, int durationSeconds) {
        return new TransactionTemplate(transactions).execute(status -> {
            var agent = agents.findById(agentId).orElseThrow();
            var call = new Call(agent.getTenant(), agent, "v3:analytics-" + UUID.randomUUID(), "+254700000000", direction);
            if (language != null) call.selectLanguage(language);
            if ("unanswered".equals(outcome)) {
                call.markUnanswered("workspace_blocked");
            } else {
                call.complete(outcome, OffsetDateTime.now().plusSeconds(durationSeconds));
            }
            call.applyAnalysis(null, null, null, intent);
            var saved = calls.save(call);
            calls.flush();
            jdbc.update("update calls set started_at = ?, ended_at = ?, duration_seconds = ? where id = ?",
                    startedAt, startedAt.plusSeconds(durationSeconds), durationSeconds, saved.getId());
            return saved;
        });
    }

    private void booking(Call call) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            var saved = calls.findById(call.getId()).orElseThrow();
            bookings.save(new Booking(saved.getTenant(), saved.getAgent(), saved, "Amina", "+254700000000", null,
                    "Dental cleaning", OffsetDateTime.now().plusDays(2), 30, "{}"));
        });
    }

    private UUID agent(TestAccounts.Member owner) throws Exception {
        var created = mvc.perform(post(owner.path("/agents/setup")).header("Authorization", owner.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"agent":{"name":"Front desk","greetingMessage":"Hello.",
                                  "systemPrompt":"You answer the phone.","defaultLanguage":"en","supportedLanguages":["en"]}}
                                """))
                .andExpect(status().isCreated()).andReturn();
        return UUID.fromString(json.readTree(created.getResponse().getContentAsString()).path("id").asText());
    }
}
