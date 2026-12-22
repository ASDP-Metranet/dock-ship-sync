package com.asdp.ferizy.dockshipsync.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DirectConnectionFactoryTest {

    public static class SampleFactory {
        private final String serverUrl;

        public SampleFactory(String serverUrl) {
            this.serverUrl = serverUrl;
        }

        public String serverUrl() {
            return serverUrl;
        }
    }

    public static class NoStringConstructorFactory {
        public NoStringConstructorFactory() {}
    }

    @Test
    void createsInstanceWithStringConstructor() {
        Object result = DirectConnectionFactory.create(SampleFactory.class.getName(), "tcp://broker:7222");
        SampleFactory factory = assertInstanceOf(SampleFactory.class, result);
        assertEquals("tcp://broker:7222", factory.serverUrl());
    }

    @Test
    void failsWhenClassNotFound() {
        String missingClass = "com.example.TidakAdaFactory";
        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> DirectConnectionFactory.create(missingClass, "tcp://broker:7222"));
        assertTrue(ex.getMessage().contains(missingClass));
    }

    @Test
    void failsWhenStringConstructorMissing() {
        String className = NoStringConstructorFactory.class.getName();
        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> DirectConnectionFactory.create(className, "tcp://broker:7222"));
        assertTrue(ex.getMessage().contains(className));
    }
}
