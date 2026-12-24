package com.asdp.ferizy.dockshipsync.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import javax.naming.Context;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JndiEnvironmentTest {

    @Test
    void containsOnlyBaseKeysWithoutCredentials() {
        var env = JndiEnvironment.build("f.Factory", "tcp://h:7222", "", "", "");
        assertEquals(Map.of(Context.INITIAL_CONTEXT_FACTORY, "f.Factory", Context.PROVIDER_URL, "tcp://h:7222"), env);
    }

    @Test
    void addsSecurityPrincipalAndCredentialsWhenUsernameSet() {
        var env = JndiEnvironment.build("f.Factory", "tcp://h:7222", "u", "p", "");
        assertEquals("u", env.get(Context.SECURITY_PRINCIPAL));
        assertEquals("p", env.get(Context.SECURITY_CREDENTIALS));
    }

    @Test
    void loadsExtraPropertiesFile(@TempDir Path dir) throws Exception {
        Path props = dir.resolve("jndi.properties");
        Files.writeString(props, "com.tibco.tibjms.naming.security_protocol=ssl\n", StandardCharsets.UTF_8);

        var env = JndiEnvironment.build("f.Factory", "tcp://h:7222", "", "", props.toString());
        assertEquals("ssl", env.get("com.tibco.tibjms.naming.security_protocol"));
    }

    @Test
    void explicitFactoryAndUrlWinOverExtraProperties(@TempDir Path dir) throws Exception {
        Path props = dir.resolve("jndi.properties");
        Files.writeString(props, "java.naming.provider.url=tcp://lain:1\n", StandardCharsets.UTF_8);

        var env = JndiEnvironment.build("f.Factory", "tcp://h:7222", "", "", props.toString());
        assertEquals("tcp://h:7222", env.get(Context.PROVIDER_URL));
    }

    @Test
    void missingExtraPropertiesFileFails() {
        String missing = "/path/tidak/ada/ems-jndi.properties";
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> JndiEnvironment.build("f.Factory", "tcp://h:7222", "", "", missing));
        assertTrue(ex.getMessage().contains(missing));
    }
}
