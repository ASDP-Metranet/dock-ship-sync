package com.asdp.ferizy.dockshipsync.cloud.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.cloud.CloudPublisherApplication;
import com.asdp.ferizy.dockshipsync.cloud.OracleTestDatabase;
import com.asdp.ferizy.dockshipsync.cloud.OutboxPublisher;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Tes penerimaan PLAN-2 K4: batas sync.max-retries dan status FAILED. */
@Testcontainers
@SpringBootTest(classes = CloudPublisherApplication.class)
class OutboxRetryLimitAcceptanceTest {
    static final String VALID_QUEUE = "FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010";
    static final OracleTestDatabase.Schema DB = OracleTestDatabase.schema("T_RETRY_LIMIT");

    @Container
    static final GenericContainer<?> artemis = new GenericContainer<>("apache/activemq-artemis:2.31.2")
            .withEnv("ANONYMOUS_LOGIN", "true")
            .withExposedPorts(61616)
            .waitingFor(Wait.forLogMessage(".*AMQ221007.*", 1).withStartupTimeout(Duration.ofMinutes(2)));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        OracleTestDatabase.register(r, DB, OracleTestDatabase.ALL_SCRIPTS);
        r.add("sync.scheduling.enabled", () -> "false");
        r.add("sync.publisher-delay-ms", () -> "3600000");
        r.add("sync.stuck-check-delay-ms", () -> "3600000");
        r.add("sync.poller.enabled", () -> "false");
        r.add("sync.max-retries", () -> "2");
        r.add("jms.jndi.initial-context-factory", () -> "org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory");
        r.add("jms.jndi.provider-url", () -> "tcp://" + artemis.getHost() + ":" + artemis.getMappedPort(61616));
        r.add("jms.jndi.connection-factory", () -> "ConnectionFactory");
    }

    @Autowired OutboxPublisher publisher;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void resetState() {
        jdbc.update("DELETE FROM integration_outbox");
    }

    /** destinationQueue '::' membuat pengiriman gagal di Artemis tanpa melanggar NOT NULL Oracle. */
    String insertOutbox(String status, int retryCount, String destinationQueue, String nextAttemptSql, String processingStartedSql) {
        String eventId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO integration_outbox(event_id,aggregate_id,branch_id,harbor_id,destination_queue,payload,status,retry_count,"
                + "created_at,next_attempt_at,processing_started_at) VALUES (?,'agg',1,10,?,'{}',?,?,"
                + OracleTestDatabase.NOW_WIB + " - NUMTODSINTERVAL(86400, 'SECOND')," + nextAttemptSql + "," + processingStartedSql + ")",
                eventId, destinationQueue, status, retryCount);
        return eventId;
    }

    Map<String, Object> row(String eventId) {
        Map<String, Object> m = jdbc.queryForMap(
                "SELECT status, retry_count, last_error, published_at FROM integration_outbox WHERE event_id=?", eventId);
        if (m.get("retry_count") instanceof Number n) {
            m.put("retry_count", n.intValue());
        }
        return m;
    }

    @Test
    void reachingMaxRetriesMarksFailed() {
        String eventId = insertOutbox("RETRY", 1, "::", OracleTestDatabase.NOW_WIB, "NULL");

        publisher.publishBatch();

        Map<String, Object> row = row(eventId);
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("retry_count")).isEqualTo(2);
        assertThat(row.get("last_error")).isNotNull();
    }

    @Test
    void belowMaxRetriesStaysRetry() {
        String eventId = insertOutbox("PENDING", 0, "::", OracleTestDatabase.NOW_WIB, "NULL");

        publisher.publishBatch();

        Map<String, Object> row = row(eventId);
        assertThat(row.get("status")).isEqualTo("RETRY");
        assertThat(row.get("retry_count")).isEqualTo(1);
    }

    @Test
    void failedRowIsNeverResent() {
        String eventId = insertOutbox("FAILED", 2, VALID_QUEUE,
                OracleTestDatabase.NOW_WIB + " - NUMTODSINTERVAL(86400, 'SECOND')",
                OracleTestDatabase.NOW_WIB + " - NUMTODSINTERVAL(3600, 'SECOND')");

        publisher.publishBatch();
        publisher.requeueStuck();

        Map<String, Object> row = row(eventId);
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("published_at")).isNull();
    }
}
