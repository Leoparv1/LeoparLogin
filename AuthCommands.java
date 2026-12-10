package com.leoparbox.leoparlogin;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/** /kayit  /giris  /sifredegis  /cikis */
public final class AuthCommands implements CommandExecutor, TabCompleter {

    private final LeoparLogin plugin;
    private final AuthManager auth;

    public AuthCommands(LeoparLogin plugin, AuthManager auth) {
        this.plugin = plugin;
        this.auth = auth;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage(plugin.msg("players-only"));
            return true;
        }
        switch (command.getName().toLowerCase(Locale.ROOT)) {
            case "kayit" -> {
                if (args.length != 2) p.sendMessage(plugin.msg("usage-register"));
                else auth.register(p, args[0], args[1]);
            }
            case "giris" -> {
                if (args.length != 1) p.sendMessage(plugin.msg("usage-login"));
                else auth.login(p, args[0]);
            }
            case "sifredegis" -> {
                if (args.length != 2) p.sendMessage(plugin.msg("usage-changepass"));
                else auth.changePassword(p, args[0], args[1]);
            }
            case "cikis" -> auth.logout(p);
            default -> {
                return false;
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return List.of(); // şifre yazarken oyuncu adı önerme
    }
}
