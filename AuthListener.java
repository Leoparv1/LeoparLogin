package com.leoparbox.leoparlogin;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;

import java.util.Locale;
import java.util.regex.Pattern;

/** Giriş yapmamış oyuncuyu her yönden kilitler. */
public final class AuthListener implements Listener {

    private static final Pattern VALID_NAME = Pattern.compile("^[A-Za-z0-9_]{3,16}$");
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final AsyncPlayerPreLoginEvent.Result DENY = AsyncPlayerPreLoginEvent.Result.KICK_OTHER;

    private final LeoparLogin plugin;
    private final AuthManager auth;

    public AuthListener(LeoparLogin plugin, AuthManager auth) {
        this.plugin = plugin;
        this.auth = auth;
    }

    private boolean locked(Entity e) {
        return e instanceof Player p && !auth.isAuthed(p);
    }

    // ───────── Bağlantı aşaması ─────────

    @EventHandler(priority = EventPriority.HIGH)
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        if (e.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        String name = e.getName();

        if (!VALID_NAME.matcher(name).matches()) {
            e.disallow(DENY, plugin.msg("kick-invalid-name"));
            return;
        }
        long lock = auth.ipLockRemainingMs(e.getAddress().getHostAddress());
        if (lock > 0) {
            long min = Math.max(1L, (lock + 59_999L) / 60_000L);
            e.disallow(DENY, plugin.msg("kick-ip-locked", "minutes", String.valueOf(min)));
            return;
        }
        Account acc = plugin.store().get(name);
        if (acc != null && !acc.name().equals(name)) {
            e.disallow(DENY, plugin.msg("kick-name-case", "realname", acc.name()));
            return;
        }
        if (plugin.cfg().getBoolean("settings.block-duplicate-login", true) && auth.isNameOnline(name)) {
            e.disallow(DENY, plugin.msg("kick-duplicate"));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (plugin.cfg().getBoolean("settings.hide-join-quit-messages-until-login", true)) {
            auth.holdJoinMessage(p, e.joinMessage());
            e.joinMessage(null);
        }
        auth.handleJoin(p);
        announceJoin(p);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        boolean wasAuthed = auth.handleQuit(p);
        if (!wasAuthed && plugin.cfg().getBoolean("settings.hide-join-quit-messages-until-login", true)) {
            e.quitMessage(null);
        }
        announceQuit(p);
    }

    // ───────── Sohbet yerine action bar ile giriş/çıkış duyurusu ─────────

    private void announceJoin(Player p) {
        if (!plugin.cfg().getBoolean("join-quit-announcer.enabled", true)) return;
        long delay = Math.max(0, plugin.cfg().getLong("join-quit-announcer.join-delay-ticks", 10));
        String name = p.getName();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            broadcastActionbar("join-quit-announcer.join-format", name);
            playConfiguredSound("join-quit-announcer.join-sound",
                    "join-quit-announcer.join-sound-volume", "join-quit-announcer.join-sound-pitch");
        }, delay);
    }

    private void announceQuit(Player p) {
        if (!plugin.cfg().getBoolean("join-quit-announcer.enabled", true)) return;
        broadcastActionbar("join-quit-announcer.quit-format", p.getName());
        playConfiguredSound("join-quit-announcer.quit-sound",
                "join-quit-announcer.quit-sound-volume", "join-quit-announcer.quit-sound-pitch");
    }

    private void broadcastActionbar(String formatKey, String playerName) {
        String raw = plugin.cfg().getString(formatKey, "");
        if (raw == null || raw.isBlank()) return;
        Component msg = MM.deserialize(raw.replace("{player}", playerName));
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            viewer.sendActionBar(msg);
        }
    }

    private void playConfiguredSound(String soundKey, String volumeKey, String pitchKey) {
        String id = plugin.cfg().getString(soundKey, "");
        if (id == null || id.isBlank()) return;
        Sound sound = Registry.SOUNDS.get(NamespacedKey.minecraft(id.toLowerCase(Locale.ROOT)));
        if (sound == null) {
            plugin.getLogger().warning("Bilinmeyen ses ismi (" + soundKey + "): " + id);
            return;
        }
        float volume = (float) plugin.cfg().getDouble(volumeKey, 1.0);
        float pitch = (float) plugin.cfg().getDouble(pitchKey, 1.0);
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            viewer.playSound(viewer.getLocation(), sound, volume, pitch);
        }
    }

    // ───────── Hareket / sohbet / komut ─────────

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMove(PlayerMoveEvent e) {
        if (auth.isAuthed(e.getPlayer())) return;
        Location from = e.getFrom();
        Location to = e.getTo();
        if (to == null) return;
        if (from.getX() == to.getX() && from.getY() == to.getY() && from.getZ() == to.getZ()) return;
        Location back = from.clone();
        back.setYaw(to.getYaw());
        back.setPitch(to.getPitch());
        e.setTo(back);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        if (auth.isAuthed(e.getPlayer())) return;
        e.setCancelled(true);
        e.getPlayer().sendMessage(plugin.msg("login-required"));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (auth.isAuthed(e.getPlayer())) return;
        String m = e.getMessage();
        int sp = m.indexOf(' ');
        String label = (sp == -1 ? m.substring(1) : m.substring(1, sp)).toLowerCase(Locale.ROOT);
        if (auth.isCommandAllowed(label)) return;
        e.setCancelled(true);
        e.getPlayer().sendMessage(plugin.msg("login-required"));
    }

    /** Giriş yapmamışın komut listesinde sadece /giris ve /kayit görünsün. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCommandSend(PlayerCommandSendEvent e) {
        if (auth.isAuthed(e.getPlayer())) return;
        e.getCommands().removeIf(c -> !auth.isCommandAllowed(c));
    }

    // ───────── Dünya ile etkileşim ─────────

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreak(BlockBreakEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlace(BlockPlaceEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onConsume(PlayerItemConsumeEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickup(EntityPickupItemEvent e) {
        if (locked(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInvClick(InventoryClickEvent e) {
        if (locked(e.getWhoClicked())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInvOpen(InventoryOpenEvent e) {
        if (locked(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onFood(FoodLevelChangeEvent e) {
        if (locked(e.getEntity())) e.setCancelled(true);
    }

    // ───────── Hasar ─────────

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamage(EntityDamageEvent e) {
        if (locked(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamageBy(EntityDamageByEntityEvent e) {
        Entity damager = e.getDamager();
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Entity shooter) {
            damager = shooter;
        }
        if (locked(damager)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTarget(EntityTargetLivingEntityEvent e) {
        if (locked(e.getTarget())) e.setCancelled(true);
    }
}
