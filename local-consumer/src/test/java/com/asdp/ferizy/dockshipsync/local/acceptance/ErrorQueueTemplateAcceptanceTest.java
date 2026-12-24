package com.asdp.ferizy.dockshipsync.local.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.asdp.ferizy.dockshipsync.local.LocalConsumerApplication;
import com.asdp.ferizy.dockshipsync.local.OracleTestDatabase;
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
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Tes penerimaan PLAN-2 K3: JmsTemplate error queue di-cache, listener container tidak. */
@Testcontainers
@SpringBootTest(classes = LocalConsumerApplication.class)
class ErrorQueueTemplateAcceptanceTest {
    static final OracleTestDatabase.Schema DB = OracleTestDatabase.schema("T_LOCAL_ERRQ");

    @Container
    static final GenericContainer<?> artemis = new GenericContainer<>("apache/activemq-artemis:2.31.2")
            .withEnv("ANONYMOUS_LOGIN", "true")
            .withExposedPorts(61616)
            .waitingFor(Wait.forLogMessage(".*AMQ221007.*", 1).withStartupTimeout(Duration.ofMinutes(2)));

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        OracleTestDatabase.register(r, DB, OracleTestDatabase.ALL_SCRIPTS);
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
