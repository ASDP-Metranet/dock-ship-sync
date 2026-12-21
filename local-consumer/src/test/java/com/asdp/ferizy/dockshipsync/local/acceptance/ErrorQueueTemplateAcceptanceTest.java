package com.asdp.ferizy.dockshipsync.local.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.local.LocalConsumerApplication;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jms.config.DefaultJmsListenerContainerFactory;
import org.springframework.jms.connection.CachingConnectionFactory;
import org.springframework.jms.core.JmsTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Tes penerimaan PLAN-2 K3: JmsTemplate error queue di-cache, listener container tidak. */
@Testcontainers
@SpringBootTest(classes = LocalConsumerApplication.class)
class ErrorQueueTemplateAcceptanceTest {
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
        r.add("sync.error-queue", () -> "FERIZY.DOCK_SHIP.ERROR.BRANCH.001.HARBOR.010");
        r.add("jms.jndi.initial-context-factory", () -> "org.apache.activemq.artemis.jndi.ActiveMQInitialContextFactory");
        r.add("jms.jndi.provider-url", () -> "tcp://" + artemis.getHost() + ":" + artemis.getMappedPort(61616));
        r.add("jms.jndi.connection-factory", () -> "ConnectionFactory");
    }

    @Autowired JmsTemplate jmsTemplate;
    @Autowired DefaultJmsListenerContainerFactory jmsListenerContainerFactory;

    @Test
    void errorQueueTemplateCachesButListenerDoesNot() {
        assertThat(jmsTemplate.getConnectionFactory()).isInstanceOf(CachingConnectionFactory.class);

        Object listenerConnectionFactory = ReflectionTestUtils.getField(jmsListenerContainerFactory, "connectionFactory");
        assertThat(listenerConnectionFactory).isNotNull().isNotInstanceOf(CachingConnectionFactory.class);
    }
}
