package dev.bscode.data.jdbc.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;

import dev.bscode.data.DataException;
import dev.bscode.data.Row;

/** The current row of a result set. */
final class JdbcRow implements Row {

    private final ResultSet rs;

    JdbcRow(ResultSet rs) {
        this.rs = rs;
    }

    @Override
    public String getString(String column) {
        try {
            return rs.getString(column);
        } catch (SQLException e) {
            throw JdbcSession.failed(e);
        }
    }

    @Override
    public long getLong(String column) {
        try {
            return rs.getLong(column);
        } catch (SQLException e) {
            throw JdbcSession.failed(e);
        }
    }

    @Override
    public int getInt(String column) {
        try {
            return rs.getInt(column);
        } catch (SQLException e) {
            throw JdbcSession.failed(e);
        }
    }

    @Override
    public double getDouble(String column) {
        try {
            return rs.getDouble(column);
        } catch (SQLException e) {
            throw JdbcSession.failed(e);
        }
    }

    @Override
    public boolean getBoolean(String column) {
        try {
            return rs.getBoolean(column);
        } catch (SQLException e) {
            throw JdbcSession.failed(e);
        }
    }

    @Override
    public byte[] getBytes(String column) {
        try {
            return rs.getBytes(column);
        } catch (SQLException e) {
            throw JdbcSession.failed(e);
        }
    }

    @Override
    public Instant getInstant(String column) {
        try {
            long millis = rs.getLong(column);
            return rs.wasNull() ? null : Instant.ofEpochMilli(millis);
        } catch (SQLException e) {
            throw JdbcSession.failed(e);
        }
    }

    @Override
    public <E extends Enum<E>> E getEnum(String column, Class<E> type) {
        String name = getString(column);
        if (name == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException e) {
            throw new DataException("Column " + column + " holds " + name + ", which is not a " + type.getSimpleName(), e);
        }
    }

    @Override
    public boolean isNull(String column) {
        try {
            rs.getObject(column);
            return rs.wasNull();
        } catch (SQLException e) {
            throw JdbcSession.failed(e);
        }
    }
}
