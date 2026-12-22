package com.leoparbox.leoparlogin;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Giriş/kayıt mantığının tamamı burada. */
public final class AuthManager {

    private static final Set<String> WEAK = new HashSet<>(Arrays.asList(
            "123456", "1234567", "12345678", "123456789", "1234567890", "12345", "111111", "000000",
            "123123", "654321", "112233", "121212", "password", "passw0rd", "qwerty", "qwerty123",
            "abc123", "123abc", "iloveyou", "1q2w3e", "1q2w3e4r", "sifre", "sifre123", "parola",
            "minecraft", "admin", "leopar", "leoparbox", "leopar123", "asdfgh", "asdasd", "123456a"));

    private static final class Pending {
        BossBar bar;
        BukkitTask task;
        int attempts;
        int ticks;
        long deadline;
        long totalMs;
    }

    private record Session(String ip, long expires) {
    }

    private final LeoparLogin plugin;
    private final Set<UUID> authed = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    private final Map<UUID, Component> heldJoinMessages = new ConcurrentHashMap<>();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final Map<String, Deque<Long>> ipFailures = new ConcurrentHashMap<>();
    private final Map<String, Long> ipLocks = new ConcurrentHashMap<>();
    private final Set<UUID> busy = ConcurrentHashMap.newKeySet();
    private final Set<String> onlineNames = ConcurrentHashMap.newKeySet();
    private volatile Set<String> allowedCommands = Set.of();

    public AuthManager(LeoparLogin plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::cleanup, 6000L, 6000L);
    }

    private FileConfiguration cfg() {
        return plugin.getConfig();
    }

    // ───────── Durum sorguları ─────────

    public boolean isAuthed(Player p) {
        return authed.contains(p.getUniqueId()) || p.hasMetadata("NPC");
    }

    public void setAllowedCommands(Set<String> cmds) {
        this.allowedCommands = Set.copyOf(cmds);
    }

    public boolean isCommandAllowed(String label) {
        String l = label.toLowerCase(Locale.ROOT);
        if (l.startsWith("leoparlogin:")) l = l.substring("leoparlogin:".length());
        return allowedCommands.contains(l);
    }

    public boolean isNameOnline(String name) {
        return onlineNames.contains(AccountStore.key(name));
    }

    public static String ip(Player p) {
        InetSocketAddress a = p.getAddress();
        return a == null || a.getAddress() == null ? "unknown" : a.getAddress().getHostAddress();
    }

    // ───────── Giriş / çıkış olayları ─────────

    public void holdJoinMessage(Player p, Component message) {
        if (message != null) heldJoinMessages.put(p.getUniqueId(), message);
    }

    public void handleJoin(Player p) {
        String key = AccountStore.key(p.getName());
        onlineNames.add(key);

        Session s = sessions.remove(key);
        if (cfg().getBoolean("security.session.enabled", false)
                && s != null
                && s.expires() > System.currentTimeMillis()
                && s.ip().equals(ip(p))
                && plugin.store().exists(p.getName())) {
            complete(p);
            p.sendMessage(plugin.msg("session-login"));
            plugin.discord().login(p.getName(), ip(p), true);
            return;
        }
        beginAuth(p);
    }

    /** @return oyuncu giriş yapmış durumdaysa true */
    public boolean handleQuit(Player p) {
        UUID id = p.getUniqueId();
        boolean wasAuthed = authed.remove(id);
        Pending st = pending.remove(id);
        if (st != null) {
            if (st.task != null) st.task.cancel();
            if (cfg().getBoolean("settings.blindness", true)) p.removePotionEffect(PotionEffectType.BLINDNESS);
        }
        busy.remove(id);
        heldJoinMessages.remove(id);
        String key = AccountStore.key(p.getName());
        onlineNames.remove(key);
        if (wasAuthed && cfg().getBoolean("security.session.enabled", false)) {
            long ms = cfg().getLong("security.session.minutes", 10) * 60_000L;
            sessions.put(key, new Session(ip(p), System.currentTimeMillis() + ms));
        }
        return wasAuthed;
    }

    public void shutdown() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Pending st = pending.remove(p.getUniqueId());
            if (st != null) {
                if (st.task != null) st.task.cancel();
                p.hideBossBar(st.bar);
                p.removePotionEffect(PotionEffectType.BLINDNESS);
            }
        }
        pending.clear();
        authed.clear();
    }

    // ───────── Kilit ekranı ─────────

    public void beginAuth(Player p) {
        UUID id = p.getUniqueId();
        authed.remove(id);
        dropPending(p);

        long totalMs = Math.max(10L, cfg().getLong("settings.login-timeout-seconds", 60)) * 1000L;
        Pending st = new Pending();
        st.totalMs = totalMs;
        st.deadline = System.currentTimeMillis() + totalMs;
        st.bar = BossBar.bossBar(plugin.msg("bossbar-title", "seconds", String.valueOf(totalMs / 1000)),
                1.0f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
        pending.put(id, st);
        p.showBossBar(st.bar);

        if (cfg().getBoolean("settings.blindness", true)) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS,
                    PotionEffect.INFINITE_DURATION, 0, false, false, false));
        }
        p.updateCommands();
        showTitle(p);
        sendPrompt(p);
        String discord = cfg().getString("settings.discord-link", "");
        if (discord != null && !discord.isBlank()) {
            p.sendMessage(plugin.msg("prompt-discord", "discord", discord));
        }
        st.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(p, st), 20L, 20L);
    }

    private void dropPending(Player p) {
        Pending old = pending.remove(p.getUniqueId());
        if (old != null) {
            if (old.task != null) old.task.cancel();
            p.hideBossBar(old.bar);
        }
    }

    private void tick(Player p, Pending st) {
        if (!p.isOnline() || pending.get(p.getUniqueId()) != st) {
            if (st.task != null) st.task.cancel();
            return;
        }
        long left = st.deadline - System.currentTimeMillis();
        if (left <= 0) {
            p.kick(plugin.msg("kick-timeout"));
            return;
        }
        int sec = (int) Math.ceil(left / 1000.0);
        st.bar.progress(Math.max(0f, Math.min(1f, left / (float) st.totalMs)));
        st.bar.name(plugin.msg("bossbar-title", "seconds", String.valueOf(sec)));
        if (sec <= 10) st.bar.color(BossBar.Color.RED);

        st.ticks++;
        int refresh = Math.max(1, cfg().getInt("settings.title-refresh-seconds", 3));
        int remind = Math.max(1, cfg().getInt("settings.reminder-interval-seconds", 8));
        if (st.ticks % refresh == 0) showTitle(p);
        if (st.ticks % remind == 0) sendPrompt(p);
    }

    private void showTitle(Player p) {
        boolean registered = plugin.store().exists(p.getName());
        int refresh = Math.max(1, cfg().getInt("settings.title-refresh-seconds", 3));
        p.showTitle(Title.title(
                plugin.msg("title-main"),
                plugin.msg(registered ? "title-login" : "title-register"),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(refresh * 1000L + 500L), Duration.ZERO)));
    }

    private void sendPrompt(Player p) {
        p.sendMessage(plugin.msg(plugin.store().exists(p.getName()) ? "prompt-login" : "prompt-register"));
    }

    /** Giriş başarılı: kilidi aç (ana thread). */
    public void complete(Player p) {
        UUID id = p.getUniqueId();
        dropPending(p);
        if (cfg().getBoolean("settings.blindness", true)) p.removePotionEffect(PotionEffectType.BLINDNESS);
        p.clearTitle();
        authed.add(id);

        Account a = plugin.store().get(p.getName());
        if (a != null) plugin.store().save(a.withLogin(ip(p), System.currentTimeMillis()));

        p.updateCommands();
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.3f);
        p.showTitle(Title.title(
                plugin.msg("title-welcome-main"),
                plugin.msg("title-welcome-sub", "player", p.getName()),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(2), Duration.ofMillis(500))));

        Component jm = heldJoinMessages.remove(id);
        if (jm != null && cfg().getBoolean("settings.restore-join-quit-chat-after-login", false)) {
            Bukkit.broadcast(jm);
        }
    }

    // ───────── Komutların arkasındaki işlemler ─────────

    public void register(Player p, String pass, String confirm) {
        UUID id = p.getUniqueId();
        if (isAuthed(p)) {
            p.sendMessage(plugin.msg("already-logged-in"));
            return;
        }
        if (plugin.store().exists(p.getName())) {
            p.sendMessage(plugin.msg("already-registered"));
            return;
        }
        if (!pass.equals(confirm)) {
            p.sendMessage(plugin.msg("password-mismatch"));
            return;
        }
        if (!checkPassword(p, pass)) return;

        String ip = ip(p);
        int maxAcc = cfg().getInt("settings.max-accounts-per-ip", 3);
        if (maxAcc > 0 && plugin.store().countByRegIp(ip) >= maxAcc) {
            p.sendMessage(plugin.msg("too-many-accounts", "max", String.valueOf(maxAcc)));
            return;
        }
        if (!busy.add(id)) return;

        String name = p.getName();
        PasswordHasher hasher = plugin.hasher();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            String hash;
            try {
                hash = hasher.hash(pass);
            } catch (Exception e) {
                hash = null;
            }
            String finalHash = hash;
            Bukkit.getScheduler().runTask(plugin, () -> {
                busy.remove(id);
                if (!p.isOnline()) return;
                if (finalHash == null) {
                    p.sendMessage(plugin.msg("error"));
                    return;
                }
                if (plugin.store().exists(name)) {
                    p.sendMessage(plugin.msg("already-registered"));
                    return;
                }
                long now = System.currentTimeMillis();
                plugin.store().save(new Account(name, finalHash, ip, ip, now, now));
                p.sendMessage(plugin.msg("register-success"));
                plugin.discord().register(name, ip);
                complete(p);
            });
        });
    }

    public void login(Player p, String pass) {
        UUID id = p.getUniqueId();
        Pending st = pending.get(id);
        if (isAuthed(p) || st == null) {
            p.sendMessage(plugin.msg("already-logged-in"));
            return;
        }
        Account acc = plugin.store().get(p.getName());
        if (acc == null) {
            p.sendMessage(plugin.msg("not-registered"));
            return;
        }
        String ip = ip(p);
        long lock = ipLockRemainingMs(ip);
        if (lock > 0) {
            p.kick(plugin.msg("kick-ip-locked", "minutes", String.valueOf(minutes(lock))));
            return;
        }
        if (!busy.add(id)) return;

        PasswordHasher hasher = plugin.hasher();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok = hasher.verify(pass, acc.hash());
            String newHash = null;
            if (ok && hasher.needsRehash(acc.hash())) {
                try {
                    newHash = hasher.hash(pass);
                } catch (Exception ignored) {
                }
            }
            boolean fok = ok;
            String fNewHash = newHash;
            Bukkit.getScheduler().runTask(plugin, () -> {
                busy.remove(id);
                if (!p.isOnline() || pending.get(id) != st) return;
                if (fok) {
                    ipFailures.remove(ip);
                    if (fNewHash != null) {
                        Account cur = plugin.store().get(p.getName());
                        if (cur != null) plugin.store().save(cur.withHash(fNewHash));
                    }
                    p.sendMessage(plugin.msg("login-success"));
                    plugin.discord().login(p.getName(), ip, false);
                    complete(p);
                } else {
                    onWrongPassword(p, st, ip);
                }
            });
        });
    }

    private void onWrongPassword(Player p, Pending st, String ip) {
        st.attempts++;
        plugin.getLogger().warning("Hatalı şifre: " + p.getName() + " (" + ip + ")");
        p.playSound(p.getLocation(), Sound.ENTITY_CAT_HISS, 1f, 1f);
        int max = cfg().getInt("settings.max-attempts", 3);
        plugin.discord().wrongPassword(p.getName(), ip, st.attempts, max);

        if (recordFailure(ip, p.getName())) {
            int lockMinutes = (int) minutes(cfg().getLong("security.ip-lock.lock-minutes", 10) * 60_000L);
            plugin.discord().ipLocked(ip, p.getName(), lockMinutes);
            p.kick(plugin.msg("kick-ip-locked", "minutes", String.valueOf(lockMinutes)));
            return;
        }
        int left = max - st.attempts;
        if (left <= 0) {
            p.kick(plugin.msg("kick-attempts"));
        } else {
            p.sendMessage(plugin.msg("wrong-password", "left", String.valueOf(left)));
        }
    }

    public void changePassword(Player p, String oldPass, String newPass) {
        UUID id = p.getUniqueId();
        if (!isAuthed(p)) {
            p.sendMessage(plugin.msg("login-required"));
            return;
        }
        Account acc = plugin.store().get(p.getName());
        if (acc == null) {
            p.sendMessage(plugin.msg("error"));
            return;
        }
        if (!checkPassword(p, newPass)) return;
        if (!busy.add(id)) return;

        PasswordHasher hasher = plugin.hasher();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok = hasher.verify(oldPass, acc.hash());
            String nh = null;
            if (ok) {
                try {
                    nh = hasher.hash(newPass);
                } catch (Exception ignored) {
                }
            }
            boolean fok = ok;
            String fnh = nh;
            Bukkit.getScheduler().runTask(plugin, () -> {
                busy.remove(id);
                if (!p.isOnline()) return;
                Account cur = plugin.store().get(p.getName());
                if (!fok) {
                    p.sendMessage(plugin.msg("old-password-wrong"));
                } else if (fnh == null || cur == null) {
                    p.sendMessage(plugin.msg("error"));
                } else {
                    plugin.store().save(cur.withHash(fnh));
                    p.sendMessage(plugin.msg("password-changed"));
                }
            });
        });
    }

    public void logout(Player p) {
        if (!isAuthed(p)) {
            p.sendMessage(plugin.msg("login-required"));
            return;
        }
        p.sendMessage(plugin.msg("logged-out"));
        forceLogout(p);
    }

    /** Oturumu kapatıp kilit ekranına döndürür (yönetici veya /cikis). */
    public void forceLogout(Player p) {
        sessions.remove(AccountStore.key(p.getName()));
        beginAuth(p);
    }

    public void unlockIp(String ip) {
        ipLocks.remove(ip);
        ipFailures.remove(ip);
    }

    // ───────── Şifre kuralları ve IP koruması ─────────

    private boolean checkPassword(Player p, String pass) {
        int min = cfg().getInt("settings.min-password-length", 6);
        int max = cfg().getInt("settings.max-password-length", 64);
        String err = null;
        if (pass.length() < min) err = "password-short";
        else if (pass.length() > max) err = "password-long";
        else if (pass.equalsIgnoreCase(p.getName())) err = "password-name";
        else if (WEAK.contains(pass.toLowerCase(Locale.ROOT))) err = "password-weak";
        if (err == null) return true;
        p.sendMessage(plugin.msg(err, "min", String.valueOf(min), "max", String.valueOf(max)));
        return false;
    }

    /** Hatalı denemeyi kaydeder; IP kilitlendiyse true döner. */
    private boolean recordFailure(String ip, String name) {
        long now = System.currentTimeMillis();
        long window = cfg().getLong("security.ip-lock.window-minutes", 10) * 60_000L;
        int maxFail = cfg().getInt("security.ip-lock.max-failures", 8);
        Deque<Long> dq = ipFailures.computeIfAbsent(ip, k -> new ArrayDeque<>());
        synchronized (dq) {
            dq.addLast(now);
            while (!dq.isEmpty() && now - dq.peekFirst() > window) dq.pollFirst();
            if (maxFail > 0 && dq.size() >= maxFail) {
                long lock = cfg().getLong("security.ip-lock.lock-minutes", 10) * 60_000L;
                ipLocks.put(ip, now + lock);
                dq.clear();
                plugin.getLogger().warning("IP kilitlendi (çok fazla hatalı şifre): " + ip + " (son hedef: " + name + ")");
                return true;
            }
        }
        return false;
    }

    public long ipLockRemainingMs(String ip) {
        Long until = ipLocks.get(ip);
        if (until == null) return 0L;
        long left = until - System.currentTimeMillis();
        if (left <= 0) {
            ipLocks.remove(ip, until);
            return 0L;
        }
        return left;
    }

    private static long minutes(long ms) {
        return Math.max(1L, (ms + 59_999L) / 60_000L);
    }

    private void cleanup() {
        long now = System.currentTimeMillis();
        long window = cfg().getLong("security.ip-lock.window-minutes", 10) * 60_000L;
        ipLocks.values().removeIf(t -> t < now);
        sessions.values().removeIf(s -> s.expires() < now);
        ipFailures.entrySet().removeIf(e -> {
            Deque<Long> dq = e.getValue();
            synchronized (dq) {
                while (!dq.isEmpty() && now - dq.peekFirst() > window) dq.pollFirst();
                return dq.isEmpty();
            }
        });
    }
}
