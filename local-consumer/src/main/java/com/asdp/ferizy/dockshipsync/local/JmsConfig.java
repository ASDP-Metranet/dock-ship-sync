package com.asdp.ferizy.dockshipsync.local;
import com.asdp.ferizy.dockshipsync.contract.DockShipQueueName;

import jakarta.jms.ConnectionFactory;
import java.util.Hashtable;
import javax.naming.Context;
import javax.naming.InitialContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jms.config.DefaultJmsListenerContainerFactory;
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
                                        @Value("${jms.jndi.connection-factory}") String name) throws Exception {
        var env = new Hashtable<String, String>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, factory);
        env.put(Context.PROVIDER_URL, url);
        return (ConnectionFactory) new InitialContext(env).lookup(name);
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
