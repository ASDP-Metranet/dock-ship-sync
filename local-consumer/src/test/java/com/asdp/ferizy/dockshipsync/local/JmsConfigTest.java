package com.asdp.ferizy.dockshipsync.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import jakarta.jms.ConnectionFactory;
import org.junit.jupiter.api.Test;

class JmsConfigTest {

    @Test
    void returnsSameFactoryWhenUsernameBlank() {
        ConnectionFactory cf = mock(ConnectionFactory.class);
        assertThat(JmsConfig.withCredentials(cf, "", "")).isSameAs(cf);
    }

    @Test
    void wrapsFactoryWithCredentialsWhenUsernameSet() throws Exception {
        ConnectionFactory cf = mock(ConnectionFactory.class);
        JmsConfig.withCredentials(cf, "u", "p").createConnection();
        verify(cf).createConnection("u", "p");
    }
}
