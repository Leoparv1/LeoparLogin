package com.leoparbox.leoparlogin;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/** Hesaplar bellekte tutulur, SQLite'a arka planda yazılır (sunucuyu kasmaz). */
public final class AccountStore {

    private final LeoparLogin plugin;
    private final Map<String, Account> accounts = new ConcurrentHashMap<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "LeoparLogin-DB");
        t.setDaemon(true);
        return t;
    });
    private Connection conn;

    public AccountStore(LeoparLogin plugin) {
        this.plugin = plugin;
    }

    public static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    public void open() throws Exception {
        Class.forName("org.sqlite.JDBC");
        File dir = plugin.getDataFolder();
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IllegalStateException("Eklenti klasörü oluşturulamadı: " + dir);
        }
        conn = DriverManager.getConnection("jdbc:sqlite:" + new File(dir, "accounts.db").getAbsolutePath());
        try (Statement st = conn.createStatement()) {
            st.executeUpdate("CREATE TABLE IF NOT EXISTS accounts ("
                    + "name TEXT PRIMARY KEY, real_name TEXT NOT NULL, hash TEXT NOT NULL, "
                    + "reg_ip TEXT, last_ip TEXT, reg_time INTEGER, last_login INTEGER)");
            try (ResultSet rs = st.executeQuery(
                    "SELECT name, real_name, hash, reg_ip, last_ip, reg_time, last_login FROM accounts")) {
                while (rs.next()) {
                    accounts.put(rs.getString(1), new Account(rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getString(5), rs.getLong(6), rs.getLong(7)));
                }
            }
        }
        plugin.getLogger().info(accounts.size() + " kayıtlı hesap yüklendi.");
    }

    public Account get(String name) {
        return accounts.get(key(name));
    }

    public boolean exists(String name) {
        return accounts.containsKey(key(name));
    }

    public int countByRegIp(String ip) {
        int n = 0;
        for (Account a : accounts.values()) {
            if (ip.equals(a.regIp())) n++;
        }
        return n;
    }

    public void save(Account a) {
        accounts.put(key(a.name()), a);
        submit(() -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT OR REPLACE INTO accounts (name, real_name, hash, reg_ip, last_ip, reg_time, last_login) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?)")) {
                ps.setString(1, key(a.name()));
                ps.setString(2, a.name());
                ps.setString(3, a.hash());
                ps.setString(4, a.regIp());
                ps.setString(5, a.lastIp());
                ps.setLong(6, a.regTime());
                ps.setLong(7, a.lastLogin());
                ps.executeUpdate();
            } catch (SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Hesap kaydedilemedi: " + a.name(), e);
            }
        });
    }

    public void delete(String name) {
        accounts.remove(key(name));
        submit(() -> {
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM accounts WHERE name = ?")) {
                ps.setString(1, key(name));
                ps.executeUpdate();
            } catch (SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Hesap silinemedi: " + name, e);
            }
        });
    }

    private void submit(Runnable r) {
        try {
            io.execute(r);
        } catch (RejectedExecutionException ignored) {
            // eklenti kapanırken
        }
    }

    public void close() {
        io.shutdown();
        try {
            io.awaitTermination(10, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        try {
            if (conn != null) conn.close();
        } catch (SQLException ignored) {
        }
    }
}
