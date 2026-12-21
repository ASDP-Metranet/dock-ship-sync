package com.asdp.ferizy.dockshipsync.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.asdp.ferizy.dockshipsync.contract.DockShipEvent;
import com.asdp.ferizy.dockshipsync.contract.DockShipEventType;
import com.asdp.ferizy.dockshipsync.contract.DockShipPayload;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.jms.TextMessage;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Menjalankan local-consumer sungguhan terhadap MySQL dan ActiveMQ Artemis (Jakarta JMS lewat JNDI,
 * pengganti TIBCO EMS). Situs test: branch 1, harbor 10.
 */
@Testcontainers
@SpringBootTest
class LocalConsumerIntegrationTest {
    static final String QUEUE = "FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010";
    static final String ERROR_QUEUE = "FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.010";
    static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 8, 10, 0, 0);

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.0").withDatabaseName("Core_ticketing")
            .withEnv("TZ", "Asia/Jakarta");

    @Container
    static final GenericContainer<?> artemis = new GenericContainer<>("apache/activemq-artemis:2.31.2")
            .withEnv("ANONYMOUS_LOGIN", "true")
            .withExposedPorts(61616)
            .waitingFor(Wait.forLogMessage(".*AMQ221007.*", 1).withStartupTimeout(Duration.ofMinutes(2)));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", mysql::getJdbcUrl);
        r.add("spring.datasource.username", mysql::getUsername);
        r.add("spring.datasource.password", mysql::getPassword);
        r.add("spring.sql.init.mode", () -> "always");
        r.add("spring.sql.init.schema-locations", () -> "classpath:test-dock-ship-schema.sql,"
                + "classpath:db/migration/V1__create_integration_inbox.sql,"
                + "classpath:db/migration/V2__add_sync_state_and_inbox_error.sql");
        r.add("site.branch-id", () -> "1");
        r.add("site.harbor-id", () -> "10");
        r.add("sync.error-queue", () -> ERROR_QUEUE);
        r.add("sync.listener-concurrency", () -> "4-4");
        r.add("jms.jndi.initial-context-factory", () -> "org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory");
        r.add("jms.jndi.provider-url", () -> "tcp://" + artemis.getHost() + ":" + artemis.getMappedPort(61616));
        r.add("jms.jndi.connection-factory", () -> "ConnectionFactory");
    }

    @Autowired JmsTemplate jms;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    // ---------- helpers ----------

    static DockShipPayload payload(String id, int harborId, LocalDateTime updatedAt, String gsRegu, String idPkk) {
        return new DockShipPayload(id, 1, harborId, BigInteger.valueOf(1001), 25, 4, new BigDecimal("1250000.00"),
                new BigDecimal("850.50"), 1, new BigDecimal("425000.00"), 0, "1", gsRegu, null, T0, T0.minusHours(1),
                null, null, null, updatedAt, idPkk, null, null, null, Boolean.FALSE, Boolean.FALSE);
    }

    static DockShipEvent event(DockShipPayload d, LocalDateTime occurredAt) {
        return new DockShipEvent(UUID.randomUUID().toString(), DockShipEvent.CURRENT_SCHEMA_VERSION,
                DockShipEventType.UPSERT, d.id(), occurredAt, d.updatedAt(), d);
    }

    void send(DockShipEvent e) throws Exception {
        send(json.writeValueAsString(e));
    }

    void send(String raw) {
        jms.convertAndSend(QUEUE, raw);
    }

    String inboxStatus(String eventId) {
        List<String> s = jdbc.queryForList("SELECT status FROM integration_inbox WHERE event_id=?", String.class, eventId);
        return s.isEmpty() ? null : s.get(0);
    }

    Map<String, Object> row(String id) {
        return jdbc.queryForMap("SELECT * FROM dock_ship WHERE id=?", id);
    }

    void awaitInbox(String eventId, String status) {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(inboxStatus(eventId)).isEqualTo(status));
    }

    String uniqueId() {
        return "it-" + UUID.randomUUID();
    }

    // ---------- tests ----------

    @Test
    void appliesNewEventAndRecordsVersion() throws Exception {
        String id = uniqueId();
        DockShipEvent e = event(payload(id, 10, T0, "A", null), T0.plusSeconds(1));
        send(e);
        awaitInbox(e.eventId(), "SUCCESS");

        Map<String, Object> r = row(id);
        assertThat(r.get("gs_regu")).isEqualTo("A");
        assertThat(new BigDecimal(String.valueOf(r.get("dock_price")))).isEqualByComparingTo("1250000.00");
        assertThat(jdbc.queryForObject("SELECT last_event_id FROM integration_sync_state WHERE aggregate_id=?", String.class, id))
                .isEqualTo(e.eventId());
    }

    @Test
    void duplicateEventIsProcessedOnce() throws Exception {
        String id = uniqueId();
        DockShipEvent e = event(payload(id, 10, T0, "A", null), T0);
        send(e);
        send(e);
        awaitInbox(e.eventId(), "SUCCESS");
        // Beri waktu pesan kedua diproses, lalu pastikan tetap satu catatan inbox.
        Thread.sleep(1500);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM integration_inbox WHERE event_id=?", Integer.class, e.eventId())).isEqualTo(1);
    }

    @Test
    void olderEventDoesNotOverwriteNewerData() throws Exception {
        String id = uniqueId();
        DockShipEvent newer = event(payload(id, 10, T0.plusMinutes(5), "NEW", null), T0.plusMinutes(5));
        DockShipEvent older = event(payload(id, 10, T0, "OLD", null), T0);
        send(newer);
        awaitInbox(newer.eventId(), "SUCCESS");
        send(older);
        awaitInbox(older.eventId(), "IGNORED_OLD_EVENT");
        assertThat(row(id).get("gs_regu")).isEqualTo("NEW");
    }

    @Test
    void secondUpdateWithinSameSecondIsApplied() throws Exception {
        String id = uniqueId();
        DockShipEvent first = event(payload(id, 10, T0, "FIRST", null), T0.plusNanos(100_000));
        DockShipEvent second = event(payload(id, 10, T0, "SECOND", null), T0.plusNanos(200_000));
        send(first);
        awaitInbox(first.eventId(), "SUCCESS");
        send(second);
        awaitInbox(second.eventId(), "SUCCESS");
        assertThat(row(id).get("gs_regu")).isEqualTo("SECOND");
    }

    @Test
    void nullDoesNotOverwriteProtectedColumns() throws Exception {
        String id = uniqueId();
        DockShipEvent withPkk = event(payload(id, 10, T0, "A", "PKK-123"), T0);
        DockShipEvent withoutPkk = event(payload(id, 10, T0.plusMinutes(1), "B", null), T0.plusMinutes(1));
        send(withPkk);
        awaitInbox(withPkk.eventId(), "SUCCESS");
        send(withoutPkk);
        awaitInbox(withoutPkk.eventId(), "SUCCESS");
        Map<String, Object> r = row(id);
        assertThat(r.get("gs_regu")).isEqualTo("B");
        assertThat(r.get("id_pkk")).isEqualTo("PKK-123");
    }

    @Test
    void manifestDocumentUrlApproveManifestAndTootlipAreSynchronized() throws Exception {
        String id = uniqueId();
        DockShipPayload first = new DockShipPayload(
                id, 1, 10, BigInteger.valueOf(1001), 25, 4, new BigDecimal("1250000.00"),
                new BigDecimal("850.50"), 1, new BigDecimal("425000.00"), 0, "1", "A", null, T0, T0.minusHours(1),
                null, null, null, T0, null, null, T0.plusMinutes(1),
                "https://files.example/manifest-1.pdf", Boolean.TRUE, Boolean.TRUE);
        DockShipEvent firstEvent = event(first, T0.plusSeconds(1));
        send(firstEvent);
        awaitInbox(firstEvent.eventId(), "SUCCESS");

        Map<String, Object> inserted = row(id);
        assertThat(inserted.get("manifest_document_url")).isEqualTo("https://files.example/manifest-1.pdf");
        assertThat(inserted.get("approve_manifest")).isIn(1, true);
        assertThat(inserted.get("tootlip")).isIn(1, true);

        DockShipPayload second = new DockShipPayload(
                id, 1, 10, BigInteger.valueOf(1001), 25, 4, new BigDecimal("1250000.00"),
                new BigDecimal("850.50"), 1, new BigDecimal("425000.00"), 0, "1", "B", null, T0, T0.minusHours(1),
                null, null, null, T0.plusMinutes(2), null, null, T0.plusMinutes(3),
                "https://files.example/manifest-2.pdf", Boolean.FALSE, Boolean.FALSE);
        DockShipEvent secondEvent = event(second, T0.plusMinutes(2));
        send(secondEvent);
        awaitInbox(secondEvent.eventId(), "SUCCESS");

        Map<String, Object> updated = row(id);
        assertThat(updated.get("manifest_document_url")).isEqualTo("https://files.example/manifest-2.pdf");
        assertThat(updated.get("approve_manifest")).isIn(0, false);
        assertThat(updated.get("tootlip")).isIn(0, false);
    }

    @Test
    void eventForOtherHarborIsRejectedAndForwardedToErrorQueue() throws Exception {
        String id = uniqueId();
        DockShipEvent e = event(payload(id, 11, T0, "A", null), T0);
        send(e);
        awaitInbox(e.eventId(), "REJECTED");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM dock_ship WHERE id=?", Integer.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT error_message FROM integration_inbox WHERE event_id=?", String.class, e.eventId()))
                .contains("pelabuhan lain");
        TextMessage forwarded = receiveErrorWithEventId(e.eventId());
        assertThat(forwarded).isNotNull();
        assertThat(forwarded.getText()).isEqualTo(json.writeValueAsString(e));
    }

    @Test
    void invalidJsonIsForwardedToErrorQueueInsteadOfLooping() throws Exception {
        String marker = "not-json-" + UUID.randomUUID();
        send(marker);
        TextMessage forwarded = null;
        long deadline = System.currentTimeMillis() + 20_000;
        jms.setReceiveTimeout(2000);
        while (forwarded == null && System.currentTimeMillis() < deadline) {
            var m = (TextMessage) jms.receive(ERROR_QUEUE);
            if (m != null && marker.equals(m.getText())) forwarded = m;
        }
        assertThat(forwarded).isNotNull();
        assertThat(forwarded.getStringProperty("rejection_reason")).contains("JSON tidak valid");
    }

    @Test
    void concurrentEventsForSameIdEndWithNewestVersion() throws Exception {
        String id = uniqueId();
        List<DockShipEvent> events = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            events.add(event(payload(id, 10, T0.plusSeconds(i), "V" + i, null), T0.plusSeconds(i)));
        }
        Collections.shuffle(events);
        for (DockShipEvent e : events) send(e);

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM integration_inbox WHERE aggregate_id=?", Integer.class, id))
                        .isEqualTo(30));
        assertThat(row(id).get("gs_regu")).isEqualTo("V29");
    }

    private TextMessage receiveErrorWithEventId(String eventId) throws Exception {
        jms.setReceiveTimeout(2000);
        long deadline = System.currentTimeMillis() + 20_000;
        while (System.currentTimeMillis() < deadline) {
            var m = (TextMessage) jms.receiveSelected(ERROR_QUEUE, "event_id = '" + eventId + "'");
            if (m != null) return m;
        }
        return null;
    }
}
