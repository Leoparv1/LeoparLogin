package com.leoparbox.leoparlogin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Level;

public final class LeoparLogin extends JavaPlugin {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private AccountStore store;
    private PasswordHasher hasher;
    private AuthManager auth;
    private LogFilter logFilter;
    private DiscordWebhook discord;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        store = new AccountStore(this);
        try {
            store.open();
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Veritabanı açılamadı, eklenti kapatılıyor.", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        hasher = new PasswordHasher(getConfig().getInt("security.pbkdf2-iterations", 210000));
        discord = new DiscordWebhook(this);
        auth = new AuthManager(this);
        refreshAllowedCommands(null);

        getServer().getPluginManager().registerEvents(new AuthListener(this, auth), this);

        AuthCommands cmds = new AuthCommands(this, auth);
        bind("kayit", cmds, cmds);
        bind("giris", cmds, cmds);
        bind("sifredegis", cmds, cmds);
        bind("cikis", cmds, cmds);
        AdminCommand admin = new AdminCommand(this, auth);
        bind("leoparlogin", admin, admin);

        installLogFilter();

        // /reload sonrası çevrimiçi olanları da kilitle
        for (Player p : Bukkit.getOnlinePlayers()) {
            auth.handleJoin(p);
        }

        getLogger().info("LeoparLogin aktif. Hoş geldin, leopar! \uD83D\uDC06");
    }

    @Override
    public void onDisable() {
        if (logFilter != null) logFilter.deactivate();
        if (auth != null) auth.shutdown();
        if (store != null) store.close();
    }

    private void bind(String name, CommandExecutor exec, TabCompleter tab) {
        PluginCommand pc = getCommand(name);
        if (pc == null) return;
        pc.setExecutor(exec);
        pc.setTabCompleter(tab);
    }

    private void installLogFilter() {
        try {
            logFilter = new LogFilter();
            ((org.apache.logging.log4j.core.Logger) org.apache.logging.log4j.LogManager.getRootLogger())
                    .addFilter(logFilter);
        } catch (Throwable t) {
            getLogger().warning("Log filtresi kurulamadı (şifreler konsol loguna düşebilir): " + t);
        }
    }

    /** Girişten önce kullanılabilen komutlar: kayit + giris (ve takma adları) + ayardaki ekstralar. */
    void refreshAllowedCommands(AuthManager target) {
        Set<String> allowed = new HashSet<>();
        for (String c : List.of("kayit", "giris")) {
            PluginCommand pc = getCommand(c);
            if (pc != null) {
                allowed.add(pc.getName().toLowerCase(Locale.ROOT));
                for (String a : pc.getAliases()) allowed.add(a.toLowerCase(Locale.ROOT));
            }
        }
        for (String s : getConfig().getStringList("settings.extra-allowed-commands")) {
            allowed.add(s.toLowerCase(Locale.ROOT));
        }
        (target != null ? target : auth).setAllowedCommands(allowed);
    }

    public void reload() {
        reloadConfig();
        hasher = new PasswordHasher(getConfig().getInt("security.pbkdf2-iterations", 210000));
        refreshAllowedCommands(null);
    }

    public AccountStore store() {
        return store;
    }

    public PasswordHasher hasher() {
        return hasher;
    }

    public AuthManager auth() {
        return auth;
    }

    public DiscordWebhook discord() {
        return discord;
    }

    public FileConfiguration cfg() {
        return getConfig();
    }

    // ───────── Mesaj yardımcıları ─────────

    public Component msg(String key, String... kv) {
        String raw = getConfig().getString("messages." + key, "<red>Eksik mesaj: " + key);
        return MM.deserialize(fill(raw, kv));
    }

    private String fill(String s, String... kv) {
        s = s.replace("{prefix}", getConfig().getString("messages.prefix", ""));
        s = s.replace("{server}", getConfig().getString("server-name", "LeoparBox"));
        for (int i = 0; i + 1 < kv.length; i += 2) {
            s = s.replace("{" + kv[i] + "}", kv[i + 1]);
        }
        return s;
    }
}
