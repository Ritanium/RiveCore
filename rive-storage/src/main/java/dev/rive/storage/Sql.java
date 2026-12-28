package dev.rive.storage;

import java.sql.*;
import java.util.*;

public final class Sql {
    @FunctionalInterface public interface Row<T> { T map(ResultSet rs) throws SQLException; }
    private final Connection db;
    Sql(Connection db) { this.db = db; }

    private PreparedStatement prepare(String sql, Object... args) throws SQLException {
        var ps = db.prepareStatement(sql);
        try {
            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                ps.setObject(i + 1, arg instanceof UUID ? arg.toString() : arg);
            }
            return ps;
        } catch (SQLException e) {
            ps.close();
            throw e;
        }
    }
    public int update(String sql, Object... args) throws SQLException {
        try (var ps = prepare(sql, args)) { return ps.executeUpdate(); }
    }
    public <T> List<T> rows(String query, Row<T> mapper, Object... args) throws SQLException {
        try (var ps = prepare(query, args); var rs = ps.executeQuery()) {
            var out = new ArrayList<T>();
            while (rs.next()) out.add(mapper.map(rs));
            return List.copyOf(out);
        }
    }
    public <T> Optional<T> first(String query, Row<T> mapper, Object... args) throws SQLException {
        try (var ps = prepare(query, args); var rs = ps.executeQuery()) {
            return rs.next() ? Optional.of(mapper.map(rs)) : Optional.empty();
        }
    }
}
