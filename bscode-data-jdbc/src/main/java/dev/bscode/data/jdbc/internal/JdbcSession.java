package dev.bscode.data.jdbc.internal;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import dev.bscode.data.DataException;
import dev.bscode.data.RowMapper;
import dev.bscode.data.Session;

/** A session on one connection, valid until its transaction ends. */
final class JdbcSession implements Session {

    private final Connection connection;
    private volatile boolean valid = true;

    JdbcSession(Connection connection) {
        this.connection = connection;
    }

    void invalidate() {
        valid = false;
    }

    @Override
    public <T> List<T> query(String sql, RowMapper<T> mapper, Object... params) {
        check();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, params);
            try (ResultSet rs = statement.executeQuery()) {
                JdbcRow row = new JdbcRow(rs);
                List<T> result = new ArrayList<>();
                while (rs.next()) {
                    result.add(mapper.map(row));
                }
                return result;
            }
        } catch (SQLException e) {
            throw failed(e);
        }
    }

    @Override
    public <T> Optional<T> queryOne(String sql, RowMapper<T> mapper, Object... params) {
        check();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, params);
            statement.setMaxRows(1);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? Optional.ofNullable(mapper.map(new JdbcRow(rs))) : Optional.empty();
            }
        } catch (SQLException e) {
            throw failed(e);
        }
    }

    @Override
    public int update(String sql, Object... params) {
        check();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, params);
            return statement.executeUpdate();
        } catch (SQLException e) {
            throw failed(e);
        }
    }

    @Override
    public int[] batch(String sql, List<Object[]> rows) {
        check();
        if (rows.isEmpty()) {
            return new int[0];
        }
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (Object[] params : rows) {
                bind(statement, params);
                statement.addBatch();
            }
            return statement.executeBatch();
        } catch (SQLException e) {
            throw failed(e);
        }
    }

    @Override
    public void execute(String sql) {
        check();
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException e) {
            throw failed(e);
        }
    }

    @Override
    public Connection connection() {
        check();
        return connection;
    }

    private void check() {
        if (!valid) {
            throw new IllegalStateException("This session's transaction has ended");
        }
    }

    static void bind(PreparedStatement statement, Object[] params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            int index = i + 1;
            switch (params[i]) {
                case null -> statement.setNull(index, Types.NULL);
                case String v -> statement.setString(index, v);
                case Integer v -> statement.setInt(index, v);
                case Long v -> statement.setLong(index, v);
                case Short v -> statement.setShort(index, v);
                case Double v -> statement.setDouble(index, v);
                case Float v -> statement.setFloat(index, v);
                case Boolean v -> statement.setBoolean(index, v);
                case byte[] v -> statement.setBytes(index, v);
                case Instant v -> statement.setLong(index, v.toEpochMilli());
                case Enum<?> v -> statement.setString(index, v.name());
                default -> throw new IllegalArgumentException("Parameter " + index + " has an unsupported type: "
                        + params[i].getClass().getName());
            }
        }
    }

    static DataException failed(SQLException e) {
        return new DataException(e.getMessage(), e);
    }
}
