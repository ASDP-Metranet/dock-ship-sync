package com.asdp.ferizy.dockshipsync.cloud.config;

import com.asdp.ferizy.dockshipsync.contract.DirectConnectionFactory;
import com.asdp.ferizy.dockshipsync.contract.JndiEnvironment;
import jakarta.jms.ConnectionFactory;
import javax.naming.Context;
import javax.naming.InitialContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
    private static final Logger log = LoggerFactory.getLogger(JmsConfig.class);

    @Bean
    ConnectionFactory connectionFactory(
            @Value("${jms.connection-factory-class:}") String connectionFactoryClass,
            @Value("${jms.server-url:}") String serverUrl,
            @Value("${jms.jndi.initial-context-factory:}") String factory,
            @Value("${jms.jndi.provider-url:}") String providerUrl,
            @Value("${jms.jndi.connection-factory:}") String connectionFactoryName,
            @Value("${jms.username:}") String username,
            @Value("${jms.password:}") String password,
            @Value("${jms.jndi.extra-properties-file:}") String extraPropertiesFile) throws Exception {
        ConnectionFactory target = resolveTargetConnectionFactory(
                connectionFactoryClass, serverUrl, factory, providerUrl, connectionFactoryName,
                username, password, extraPropertiesFile);
        // JmsTemplate membuka koneksi baru untuk setiap pengiriman; cache menjaga satu koneksi dan session tetap terbuka.
        CachingConnectionFactory cached = new CachingConnectionFactory(target);
        // JmsTemplate publisher hanya mengirim. Consumer yang di-cache akan tetap terbuka dan menahan pesan di buffer-nya.
        cached.setCacheConsumers(false);
        return cached;
    }

    static ConnectionFactory resolveTargetConnectionFactory(
            String connectionFactoryClass,
            String serverUrl,
            String jndiInitialContextFactory,
            String jndiProviderUrl,
            String jndiConnectionFactoryName,
            String username,
            String password,
            String extraPropertiesFile) throws Exception {
        boolean hasClass = connectionFactoryClass != null && !connectionFactoryClass.isBlank();
        boolean hasUrl = serverUrl != null && !serverUrl.isBlank();
        if (hasClass != hasUrl) {
            throw new IllegalStateException(
                    "Isi JMS_CONNECTION_FACTORY_CLASS dan JMS_SERVER_URL bersama-sama, atau kosongkan keduanya untuk memakai JNDI");
        }
        if (hasClass) {
            String trimmedClass = connectionFactoryClass.trim();
            String trimmedUrl = serverUrl.trim();
            Object instance = DirectConnectionFactory.create(trimmedClass, trimmedUrl);
            if (!(instance instanceof ConnectionFactory target)) {
                throw new IllegalStateException(
                        "Kelas " + trimmedClass + " bukan implementasi jakarta.jms.ConnectionFactory");
            }
            log.info("Koneksi JMS mode langsung: kelas={}, server={}", trimmedClass, trimmedUrl);
            return withCredentials(target, username, password);
        }
        requireNonBlank(jndiInitialContextFactory, "JMS_JNDI_INITIAL_CONTEXT_FACTORY");
        requireNonBlank(jndiProviderUrl, "JMS_JNDI_PROVIDER_URL");
        requireNonBlank(jndiConnectionFactoryName, "JMS_JNDI_CONNECTION_FACTORY");
        log.info("Koneksi JMS mode JNDI: provider={}, factory={}", jndiProviderUrl.trim(), jndiConnectionFactoryName.trim());
        var env = JndiEnvironment.build(
                jndiInitialContextFactory.trim(), jndiProviderUrl.trim(), username, password, extraPropertiesFile);
        return lookupConnectionFactory(new InitialContext(env), jndiConnectionFactoryName.trim(), username, password);
    }

    private static void requireNonBlank(String value, String envName) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    "Properti wajib untuk mode JNDI belum diisi: " + envName);
        }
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
