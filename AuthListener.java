package com.leoparbox.leoparlogin;

import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Location;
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
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(PlayerQuitEvent e) {
        boolean wasAuthed = auth.handleQuit(e.getPlayer());
        if (!wasAuthed && plugin.cfg().getBoolean("settings.hide-join-quit-messages-until-login", true)) {
            e.quitMessage(null);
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
