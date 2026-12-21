package com.asdp.ferizy.dockshipsync.cloud.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.cloud.CloudPublisherApplication;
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
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** Tes penerimaan PLAN-2 K4: batas sync.max-retries dan status FAILED. */
@Testcontainers
@SpringBootTest(classes = CloudPublisherApplication.class)
class OutboxRetryLimitAcceptanceTest {
    static final String VALID_QUEUE = "FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010";

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>(DockerImageName.parse("mariadb:10.4").asCompatibleSubstituteFor("mysql"))
            .withDatabaseName("Core_ticketing")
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
                + "classpath:db/migration/V1__create_integration_outbox.sql,"
                + "classpath:db/migration/V2__add_outbox_processing_started_at.sql,"
                + "classpath:db/migration/V3__create_integration_poll_checkpoint.sql,"
                + "classpath:db/migration/V4__add_dock_ship_updated_at_index.sql,"
                + "classpath:db/migration/V5__create_integration_poll_error.sql");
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

    /** destinationQueue kosong membuat pengiriman gagal (AMQ229216: Invalid queue name). */
    String insertOutbox(String status, int retryCount, String destinationQueue, String nextAttemptSql, String processingStartedSql) {
        String eventId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO integration_outbox(event_id,aggregate_id,branch_id,harbor_id,destination_queue,payload,status,retry_count,"
                + "created_at,next_attempt_at,processing_started_at) VALUES (?,'agg',1,10,?,'{}',?,?,"
                + "DATE_SUB(NOW(), INTERVAL 1 DAY)," + nextAttemptSql + "," + processingStartedSql + ")",
                eventId, destinationQueue, status, retryCount);
        return eventId;
    }

    Map<String, Object> row(String eventId) {
        return jdbc.queryForMap("SELECT status, retry_count, last_error, published_at FROM integration_outbox WHERE event_id=?", eventId);
    }

    @Test
    void reachingMaxRetriesMarksFailed() {
        String eventId = insertOutbox("RETRY", 1, "", "NOW()", "NULL");

        publisher.publishBatch();

        Map<String, Object> row = row(eventId);
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("retry_count")).isEqualTo(2);
        assertThat(row.get("last_error")).isNotNull();
    }

    @Test
    void belowMaxRetriesStaysRetry() {
        String eventId = insertOutbox("PENDING", 0, "", "NOW()", "NULL");

        publisher.publishBatch();

        Map<String, Object> row = row(eventId);
        assertThat(row.get("status")).isEqualTo("RETRY");
        assertThat(row.get("retry_count")).isEqualTo(1);
    }

    @Test
    void failedRowIsNeverResent() {
        String eventId = insertOutbox("FAILED", 2, VALID_QUEUE, "DATE_SUB(NOW(), INTERVAL 1 DAY)", "DATE_SUB(NOW(), INTERVAL 1 HOUR)");

        publisher.publishBatch();
        publisher.requeueStuck();

        Map<String, Object> row = row(eventId);
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("published_at")).isNull();
    }
}
