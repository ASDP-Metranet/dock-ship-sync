package com.asdp.ferizy.dockshipsync.local;

import com.asdp.ferizy.dockshipsync.contract.DockShipQueueName;
import com.asdp.ferizy.dockshipsync.contract.JndiEnvironment;
import jakarta.jms.ConnectionFactory;
import javax.naming.Context;
import javax.naming.InitialContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jms.config.DefaultJmsListenerContainerFactory;
import org.springframework.jms.connection.UserCredentialsConnectionFactoryAdapter;
import org.springframework.jms.core.JmsTemplate;

@Configuration
public class JmsConfig {
    @Bean
    String dockShipQueueName(SiteProperties site) {
        return DockShipQueueName.from(site.branchId(), site.harborId());
    }

    @Bean
    ConnectionFactory connectionFactory(@Value("${jms.jndi.initial-context-factory}") String factory,
                                        @Value("${jms.jndi.provider-url}") String url,
                                        @Value("${jms.jndi.connection-factory}") String name,
                                        @Value("${jms.username:}") String username,
                                        @Value("${jms.password:}") String password,
                                        @Value("${jms.jndi.extra-properties-file:}") String extraPropertiesFile) throws Exception {
        var env = JndiEnvironment.build(factory, url, username, password, extraPropertiesFile);
        return lookupConnectionFactory(new InitialContext(env), name, username, password);
    }

    static ConnectionFactory lookupConnectionFactory(
            Context ctx, String connectionFactoryName, String username, String password) throws Exception {
        try {
            ConnectionFactory target = (ConnectionFactory) ctx.lookup(connectionFactoryName);
            return withCredentials(target, username, password);
        } finally {
            ctx.close();
        }
    }

    static ConnectionFactory withCredentials(ConnectionFactory target, String username, String password) {
        if (username == null || username.isBlank()) {
            return target;
        }
        UserCredentialsConnectionFactoryAdapter adapter = new UserCredentialsConnectionFactoryAdapter();
        adapter.setTargetConnectionFactory(target);
        adapter.setUsername(username);
        adapter.setPassword(password == null ? "" : password);
        adapter.afterPropertiesSet();
        return adapter;
    }

    @Bean
    DefaultJmsListenerContainerFactory jmsListenerContainerFactory(ConnectionFactory cf,
                                                                   @Value("${sync.listener-concurrency:1-4}") String concurrency) {
        var f = new DefaultJmsListenerContainerFactory();
        f.setConnectionFactory(cf);
        f.setSessionTransacted(true);
        f.setConcurrency(concurrency);
        return f;
    }

    /** Dipakai untuk meneruskan event yang ditolak ke error queue. */
    @Bean
    JmsTemplate jmsTemplate(ConnectionFactory cf) {
        JmsTemplate template = new JmsTemplate(cf);
        template.setDeliveryPersistent(true);
        return template;
    }
}
