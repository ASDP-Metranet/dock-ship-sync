package com.asdp.ferizy.dockshipsync.cloud.config;

import jakarta.jms.ConnectionFactory;
import java.util.Hashtable;
import javax.naming.Context;
import javax.naming.InitialContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jms.core.JmsTemplate;

@Configuration
public class JmsConfig {
    @Bean
    ConnectionFactory connectionFactory(
            @Value("${jms.jndi.initial-context-factory}") String factory,
            @Value("${jms.jndi.provider-url}") String providerUrl,
            @Value("${jms.jndi.connection-factory}") String connectionFactoryName) throws Exception {
        Hashtable<String, String> env = new Hashtable<>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, factory);
        env.put(Context.PROVIDER_URL, providerUrl);
        return (ConnectionFactory) new InitialContext(env).lookup(connectionFactoryName);
    }

    @Bean
    JmsTemplate jmsTemplate(ConnectionFactory connectionFactory) {
        JmsTemplate template = new JmsTemplate(connectionFactory);
        template.setDeliveryPersistent(true);
        return template;
    }
}
