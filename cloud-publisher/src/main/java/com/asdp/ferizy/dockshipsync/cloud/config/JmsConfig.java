package com.asdp.ferizy.dockshipsync.cloud.config;

import com.asdp.ferizy.dockshipsync.contract.JndiEnvironment;
import jakarta.jms.ConnectionFactory;
import javax.naming.InitialContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jms.connection.UserCredentialsConnectionFactoryAdapter;
import org.springframework.jms.core.JmsTemplate;

@Configuration
public class JmsConfig {
    @Bean
    ConnectionFactory connectionFactory(
            @Value("${jms.jndi.initial-context-factory}") String factory,
            @Value("${jms.jndi.provider-url}") String providerUrl,
            @Value("${jms.jndi.connection-factory}") String connectionFactoryName,
            @Value("${jms.username:}") String username,
            @Value("${jms.password:}") String password,
            @Value("${jms.jndi.extra-properties-file:}") String extraPropertiesFile) throws Exception {
        var env = JndiEnvironment.build(factory, providerUrl, username, password, extraPropertiesFile);
        ConnectionFactory target = (ConnectionFactory) new InitialContext(env).lookup(connectionFactoryName);
        return withCredentials(target, username, password);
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
    JmsTemplate jmsTemplate(ConnectionFactory connectionFactory) {
        JmsTemplate template = new JmsTemplate(connectionFactory);
        template.setDeliveryPersistent(true);
        return template;
    }
}
