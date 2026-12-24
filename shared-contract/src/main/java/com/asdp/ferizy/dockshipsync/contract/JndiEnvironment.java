package com.asdp.ferizy.dockshipsync.contract;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Hashtable;
import java.util.Properties;
import javax.naming.Context;

/**
 * Menyusun environment JNDI untuk koneksi JMS/EMS, termasuk kredensial opsional dan properti tambahan (mis. TLS).
 */
public final class JndiEnvironment {
    private JndiEnvironment() {}

    public static Hashtable<String, String> build(
            String initialContextFactory,
            String providerUrl,
            String username,
            String password,
            String extraPropertiesFile) {
        Hashtable<String, String> env = new Hashtable<>();

        if (extraPropertiesFile != null && !extraPropertiesFile.isBlank()) {
            Path path = Path.of(extraPropertiesFile.trim());
            if (!Files.exists(path)) {
                throw new IllegalStateException("File properti JNDI tidak ditemukan: " + extraPropertiesFile);
            }
            Properties props = new Properties();
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                props.load(reader);
            } catch (IOException e) {
                throw new IllegalStateException("Gagal membaca file properti JNDI: " + extraPropertiesFile, e);
            }
            for (String key : props.stringPropertyNames()) {
                env.put(key, props.getProperty(key));
            }
        }

        env.put(Context.INITIAL_CONTEXT_FACTORY, initialContextFactory);
        env.put(Context.PROVIDER_URL, providerUrl);

        if (username != null && !username.isBlank()) {
            env.put(Context.SECURITY_PRINCIPAL, username);
            env.put(Context.SECURITY_CREDENTIALS, password == null ? "" : password);
        }

        return env;
    }
}
