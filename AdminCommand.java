package com.leoparbox.leoparlogin;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** /leoparlogin (/ll) yönetici komutları */
public final class AdminCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBS =
            List.of("reload", "unregister", "changepass", "forcelogin", "info", "unlockip");
    private static final DateTimeFormatter FMT =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.systemDefault());

    private final LeoparLogin plugin;
    private final AuthManager auth;

    public AdminCommand(LeoparLogin plugin, AuthManager auth) {
        this.plugin = plugin;
        this.auth = auth;
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (!s.hasPermission("leoparlogin.admin")) return true;
        if (a.length == 0) {
            s.sendMessage(plugin.msg("admin-usage"));
            return true;
        }
        String sub = a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "reload" -> {
                plugin.reload();
                s.sendMessage(plugin.msg("admin-reloaded"));
            }
            case "unlockip" -> {
                if (a.length < 2) {
                    s.sendMessage(plugin.msg("admin-usage"));
                    return true;
                }
                auth.unlockIp(a[1]);
                s.sendMessage(plugin.msg("admin-unlocked"));
            }
            case "unregister", "changepass", "forcelogin", "info" -> {
                if (a.length < 2 || (sub.equals("changepass") && a.length < 3)) {
                    s.sendMessage(plugin.msg("admin-usage"));
                    return true;
                }
                handleAccountCommand(s, sub, a);
            }
            default -> s.sendMessage(plugin.msg("admin-usage"));
        }
        return true;
    }

    private void handleAccountCommand(CommandSender s, String sub, String[] a) {
        Account acc = plugin.store().get(a[1]);
        Player online = Bukkit.getPlayerExact(a[1]);

        if (sub.equals("forcelogin")) {
            if (online == null) {
                s.sendMessage(plugin.msg("admin-not-online"));
            } else {
                auth.complete(online);
                s.sendMessage(plugin.msg("admin-forcelogin", "player", online.getName()));
            }
            return;
        }
        if (acc == null) {
            s.sendMessage(plugin.msg("admin-not-found", "player", MiniMessage.miniMessage().escapeTags(a[1])));
            return;
        }
        switch (sub) {
            case "unregister" -> {
                plugin.store().delete(acc.name());
                if (online != null) auth.forceLogout(online);
                plugin.discord().accountDeleted(acc.name(), s.getName());
                s.sendMessage(plugin.msg("admin-unregistered", "player", acc.name()));
            }
            case "changepass" -> {
                String newPass = a[2];
                PasswordHasher hasher = plugin.hasher();
                Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                    String hash;
                    try {
                        hash = hasher.hash(newPass);
                    } catch (Exception e) {
                        hash = null;
                    }
                    String fh = hash;
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        Account cur = plugin.store().get(acc.name());
                        if (fh == null || cur == null) {
                            s.sendMessage(plugin.msg("error"));
                            return;
                        }
                        plugin.store().save(cur.withHash(fh));
                        s.sendMessage(plugin.msg("admin-pass-changed", "player", acc.name()));
                    });
                });
            }
            case "info" -> s.sendMessage(plugin.msg("admin-info",
                    "player", acc.name(),
                    "reg", FMT.format(Instant.ofEpochMilli(acc.regTime())),
                    "last", FMT.format(Instant.ofEpochMilli(acc.lastLogin())),
                    "regip", String.valueOf(acc.regIp()),
                    "lastip", String.valueOf(acc.lastIp())));
            default -> {
            }
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String alias, String[] a) {
        if (!s.hasPermission("leoparlogin.admin")) return List.of();
        if (a.length == 1) {
            List<String> out = new ArrayList<>();
            for (String sub : SUBS) {
                if (sub.startsWith(a[0].toLowerCase(Locale.ROOT))) out.add(sub);
            }
            return out;
        }
        if (a.length == 2 && !a[0].equalsIgnoreCase("reload") && !a[0].equalsIgnoreCase("unlockip")) {
            List<String> out = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(a[1].toLowerCase(Locale.ROOT))) out.add(p.getName());
            }
            return out;
        }
        return List.of();
    }
}
