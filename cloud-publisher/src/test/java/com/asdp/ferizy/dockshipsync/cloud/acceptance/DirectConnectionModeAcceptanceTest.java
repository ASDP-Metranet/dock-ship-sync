package com.asdp.ferizy.dockshipsync.cloud.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.cloud.CloudPublisherApplication;
import com.asdp.ferizy.dockshipsync.cloud.DockShipOutboxService;
import com.asdp.ferizy.dockshipsync.cloud.OutboxPublisher;
import com.asdp.ferizy.dockshipsync.contract.DockShipEventType;
import jakarta.jms.TextMessage;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.jms.core.JmsTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/** Tes penerimaan TASK-4: mode koneksi langsung ke broker JMS di cloud-publisher. */
@Testcontainers
class DirectConnectionModeAcceptanceTest {
    private static final String QUEUE = "FERIZY.DOCK_SHIP.BRANCH.001.HARBOR.010";
    private static final String ARTEMIS_DIRECT_FACTORY =
            "org.apache.activemq.artemis.jms.client.ActiveMQConnectionFactory";
    private static final String ARTEMIS_JNDI_FACTORY =
            "org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory";

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>(
            DockerImageName.parse("mariadb:10.4").asCompatibleSubstituteFor("mysql"))
            .withDatabaseName("Core_ticketing")
            .withEnv("TZ", "Asia/Jakarta");

    @Container
    static final GenericContainer<?> artemis = new GenericContainer<>("apache/activemq-artemis:2.31.2")
            .withEnv("ANONYMOUS_LOGIN", "true")
            .withExposedPorts(61616)
            .waitingFor(Wait.forLogMessage(".*AMQ221007.*", 1).withStartupTimeout(Duration.ofMinutes(2)));

    @BeforeAll
    static void initSchema() {
        SingleConnectionDataSource ds = new SingleConnectionDataSource(
                mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword(), false);
        try {
            ResourceDatabasePopulator populator = new ResourceDatabasePopulator(
                    new ClassPathResource("test-dock-ship-schema.sql"),
                    new ClassPathResource("db/migration/V1__create_integration_outbox.sql"),
                    new ClassPathResource("db/migration/V2__add_outbox_processing_started_at.sql"),
                    new ClassPathResource("db/migration/V3__create_integration_poll_checkpoint.sql"),
                    new ClassPathResource("db/migration/V4__add_dock_ship_updated_at_index.sql"),
                    new ClassPathResource("db/migration/V5__create_integration_poll_error.sql"));
            populator.execute(ds);
        } finally {
            ds.destroy();
        }
    }

    private static String brokerUrl() {
        return "tcp://" + artemis.getHost() + ":" + artemis.getMappedPort(61616);
    }

    private static String causeChain(Throwable thrown) {
        StringBuilder chain = new StringBuilder();
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            chain.append(t.getMessage()).append('\n');
        }
        return chain.toString();
    }

    @Test
    void startsAndPublishesInDirectMode() throws Exception {
        ConfigurableApplicationContext context = null;
        Throwable thrown = null;
        try {
            try {
                context = new SpringApplicationBuilder(CloudPublisherApplication.class)
                        .web(WebApplicationType.NONE)
                        .run(
                                "--spring.datasource.url=" + mysql.getJdbcUrl(),
                                "--spring.datasource.username=" + mysql.getUsername(),
                                "--spring.datasource.password=" + mysql.getPassword(),
                                "--spring.sql.init.mode=never",
                                "--sync.scheduling.enabled=false",
                                "--sync.poller.enabled=false",
                                "--jms.jndi.initial-context-factory=",
                                "--jms.jndi.provider-url=",
                                "--jms.jndi.connection-factory=",
                                "--jms.username=",
                                "--jms.password=",
                                "--jms.connection-factory-class=" + ARTEMIS_DIRECT_FACTORY,
                                "--jms.server-url=" + brokerUrl());
            } catch (Throwable e) {
                thrown = e;
            }

            assertThat(thrown)
                    .as("cloud-publisher seharusnya bisa start pada mode langsung tanpa konfigurasi JNDI")
                    .isNull();

            JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
            DockShipOutboxService outbox = context.getBean(DockShipOutboxService.class);
            OutboxPublisher publisher = context.getBean(OutboxPublisher.class);

            String id = "direct-" + UUID.randomUUID();
            jdbc.update("""
                    INSERT INTO dock_ship (id,branch_id,harbor_id,route_id,ship_id,dock_id,dock_price,ship_grt,bea_call,bea_sandar,bea_kepil,
                      gs_shift,gs_regu,dock_time,created_at,updated_at,id_pkk,approve_manifest,tootlip)
                    VALUES (?,1,10,1001,25,4,1250000.00,850.50,1,425000.00,0,'1','A','2026-12-08 08:00:00','2026-12-08 07:00:00','2026-12-08 10:29:58','PKK-DIRECT',1,0)
                    """, id);

            String eventId = outbox.enqueueCurrentState(id, DockShipEventType.UPSERT);
            publisher.publishBatch();

            Map<String, Object> outboxRow = jdbc.queryForMap(
                    "SELECT status FROM integration_outbox WHERE event_id=?", eventId);
            assertThat(outboxRow.get("status")).isEqualTo("PUBLISHED");

            try (ActiveMQConnectionFactory cf = new ActiveMQConnectionFactory(brokerUrl())) {
                JmsTemplate receiver = new JmsTemplate(cf);
                receiver.setReceiveTimeout(10_000);
                TextMessage msg = (TextMessage) receiver.receiveSelected(QUEUE, "event_id = '" + eventId + "'");
                assertThat(msg).as("pesan seharusnya diterima di queue pelabuhan").isNotNull();
                assertThat(msg.getStringProperty("event_id")).isEqualTo(eventId);
            }
        } finally {
            if (context != null) {
                context.close();
            }
        }
    }

    @Test
    void rejectsHalfConfiguredDirectMode() {
        ConfigurableApplicationContext context = null;
        Throwable thrown = null;
        try {
            context = new SpringApplicationBuilder(CloudPublisherApplication.class)
                    .web(WebApplicationType.NONE)
                    .run(
                            "--spring.datasource.url=" + mysql.getJdbcUrl(),
                            "--spring.datasource.username=" + mysql.getUsername(),
                            "--spring.datasource.password=" + mysql.getPassword(),
                            "--spring.sql.init.mode=never",
                            "--sync.scheduling.enabled=false",
                            "--sync.poller.enabled=false",
                            "--jms.jndi.initial-context-factory=" + ARTEMIS_JNDI_FACTORY,
                            "--jms.jndi.provider-url=" + brokerUrl(),
                            "--jms.jndi.connection-factory=ConnectionFactory",
                            "--jms.server-url=" + brokerUrl());
        } catch (Throwable e) {
            thrown = e;
        } finally {
            if (context != null) {
                context.close();
            }
        }

        assertThat(thrown)
                .as("aplikasi seharusnya gagal start bila hanya jms.server-url yang terisi")
                .isNotNull();
        assertThat(causeChain(thrown)).contains("JMS_CONNECTION_FACTORY_CLASS");
    }

    @Test
    void rejectsUnknownFactoryClass() {
        ConfigurableApplicationContext context = null;
        Throwable thrown = null;
        try {
            context = new SpringApplicationBuilder(CloudPublisherApplication.class)
                    .web(WebApplicationType.NONE)
                    .run(
                            "--spring.datasource.url=" + mysql.getJdbcUrl(),
                            "--spring.datasource.username=" + mysql.getUsername(),
                            "--spring.datasource.password=" + mysql.getPassword(),
                            "--spring.sql.init.mode=never",
                            "--sync.scheduling.enabled=false",
                            "--sync.poller.enabled=false",
                            "--jms.jndi.initial-context-factory=" + ARTEMIS_JNDI_FACTORY,
                            "--jms.jndi.provider-url=" + brokerUrl(),
                            "--jms.jndi.connection-factory=ConnectionFactory",
                            "--jms.connection-factory-class=com.example.TidakAda",
                            "--jms.server-url=" + brokerUrl());
        } catch (Throwable e) {
            thrown = e;
        } finally {
            if (context != null) {
                context.close();
            }
        }

        assertThat(thrown)
                .as("aplikasi seharusnya gagal start bila kelas connection factory tidak ditemukan")
                .isNotNull();
        assertThat(causeChain(thrown)).contains("com.example.TidakAda");
    }
}
