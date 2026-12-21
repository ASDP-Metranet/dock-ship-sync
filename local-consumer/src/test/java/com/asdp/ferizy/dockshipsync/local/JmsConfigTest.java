package com.asdp.ferizy.dockshipsync.local;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.jms.ConnectionFactory;
import javax.naming.Context;
import javax.naming.NamingException;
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

    @Test
    void closesInitialContextAfterSuccessfulLookup() throws Exception {
        Context ctx = mock(Context.class);
        ConnectionFactory cf = mock(ConnectionFactory.class);
        when(ctx.lookup("QueueConnectionFactory")).thenReturn(cf);

        ConnectionFactory result = JmsConfig.lookupConnectionFactory(ctx, "QueueConnectionFactory", "", "");

        assertThat(result).isSameAs(cf);
        verify(ctx).close();
    }

    @Test
    void closesInitialContextWhenLookupFails() throws Exception {
        Context ctx = mock(Context.class);
        when(ctx.lookup("QueueConnectionFactory")).thenThrow(new NamingException("lookup gagal"));

        assertThatThrownBy(() -> JmsConfig.lookupConnectionFactory(ctx, "QueueConnectionFactory", "", ""))
                .isInstanceOf(NamingException.class);
        verify(ctx).close();
    }
}
