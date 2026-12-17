package com.asdp.ferizy.dockshipsync.cloud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

class DockShipRowMapperTest {
    private static ResultSet column(Object value) throws SQLException {
        ResultSet r = mock(ResultSet.class);
        when(r.getObject("c")).thenReturn(value);
        return r;
    }

    @Test
    void boolAcceptsConnectorJTypes() throws SQLException {
        assertThat(DockShipRowMapper.bool(column(Boolean.TRUE), "c")).isTrue();      // TINYINT(1), tinyInt1isBit=true
        assertThat(DockShipRowMapper.bool(column(0), "c")).isFalse();               // TINYINT(1), tinyInt1isBit=false
        assertThat(DockShipRowMapper.bool(column(new byte[]{1}), "c")).isTrue();     // BIT(1) di beberapa driver
        assertThat(DockShipRowMapper.bool(column(null), "c")).isNull();
    }

    @Test
    void integerAcceptsUnsignedAndBooleanColumns() throws SQLException {
        assertThat(DockShipRowMapper.integer(column(10L), "c")).isEqualTo(10);       // INT UNSIGNED -> Long
        assertThat(DockShipRowMapper.integer(column(Boolean.TRUE), "c")).isEqualTo(1);
        assertThat(DockShipRowMapper.integer(column(null), "c")).isNull();
    }

    @Test
    void integerRejectsOverflow() throws SQLException {
        ResultSet r = column(Long.MAX_VALUE);
        assertThatThrownBy(() -> DockShipRowMapper.integer(r, "c")).isInstanceOf(SQLException.class);
    }
}
