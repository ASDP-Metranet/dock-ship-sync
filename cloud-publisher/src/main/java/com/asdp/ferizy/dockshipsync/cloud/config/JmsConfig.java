package com.asdp.ferizy.dockshipsync.cloud.config;

import com.asdp.ferizy.dockshipsync.contract.JndiEnvironment;
import jakarta.jms.ConnectionFactory;
import javax.naming.Context;
import javax.naming.InitialContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jms.connection.CachingConnectionFactory;
import org.springframework.jms.connection.UserCredentialsConnectionFactoryAdapter;
import org.springframework.jms.core.JmsTemplate;

@Configuration
@ConditionalOnProperty(prefix = "sync.resync", name = "enabled", havingValue = "false", matchIfMissing = true)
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
        ConnectionFactory target = lookupConnectionFactory(new InitialContext(env), connectionFactoryName, username, password);
        // JmsTemplate membuka koneksi baru untuk setiap pengiriman; cache menjaga satu koneksi dan session tetap terbuka.
        CachingConnectionFactory cached = new CachingConnectionFactory(target);
        // JmsTemplate publisher hanya mengirim. Consumer yang di-cache akan tetap terbuka dan menahan pesan di buffer-nya.
        cached.setCacheConsumers(false);
        return cached;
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
    JmsTemplate jmsTemplate(ConnectionFactory connectionFactory) {
        JmsTemplate template = new JmsTemplate(connectionFactory);
        template.setDeliveryPersistent(true);
        return template;
    }
}
