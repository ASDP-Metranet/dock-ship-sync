package com.asdp.ferizy.dockshipsync.contract;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;

/**
 * Membuat instance JMS ConnectionFactory secara langsung lewat reflection (konstruktor satu argumen String URL).
 */
public final class DirectConnectionFactory {
    private DirectConnectionFactory() {}

    public static Object create(String className, String serverUrl) {
        if (className == null || className.isBlank() || serverUrl == null || serverUrl.isBlank()) {
            throw new IllegalStateException(
                    "Isi JMS_CONNECTION_FACTORY_CLASS dan JMS_SERVER_URL bersama-sama, atau kosongkan keduanya untuk memakai JNDI");
        }
        String trimmedClass = className.trim();
        String trimmedUrl = serverUrl.trim();
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        if (cl == null) {
            cl = DirectConnectionFactory.class.getClassLoader();
        }
        Class<?> clazz;
        try {
            clazz = Class.forName(trimmedClass, true, cl);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(
                    "Kelas JMS ConnectionFactory tidak ditemukan: " + trimmedClass, e);
        }
        Constructor<?> ctor;
        try {
            ctor = clazz.getConstructor(String.class);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(
                    "Kelas JMS ConnectionFactory tidak memiliki konstruktor publik (String): " + trimmedClass, e);
        }
        try {
            return ctor.newInstance(trimmedUrl);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new IllegalStateException(
                    "Gagal membuat instance JMS ConnectionFactory " + trimmedClass + ": " + cause.getMessage(), cause);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(
                    "Gagal membuat instance JMS ConnectionFactory " + trimmedClass + ": " + e.getMessage(), e);
        }
    }
}
