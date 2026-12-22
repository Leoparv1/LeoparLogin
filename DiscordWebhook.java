package com.leoparbox.leoparlogin;

import org.bukkit.Bukkit;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.logging.Level;

/** Discord webhook'una şifresiz olay bildirimleri gönderir (kayıt, giriş, yanlış şifre, IP kilidi, hesap silme). */
public final class DiscordWebhook {

    private final LeoparLogin plugin;
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public DiscordWebhook(LeoparLogin plugin) {
        this.plugin = plugin;
    }

    public void register(String player, String ip) {
        send("register", 0x57F287, "📝 Yeni Kayıt", "**" + player + "** sunucuya kayıt oldu.", player, ip, null);
    }

    public void login(String player, String ip, boolean viaSession) {
        String desc = "**" + player + "** giriş yaptı." + (viaSession ? " (oturumla, şifre girmedi)" : "");
        send("login", 0x5865F2, "✅ Giriş Yapıldı", desc, player, ip, null);
    }

    public void wrongPassword(String player, String ip, int attempt, int max) {
        send("wrong-password", 0xFEE75C, "⚠️ Yanlış Şifre",
                "**" + player + "** yanlış şifre girdi.", player, ip, "Deneme: " + attempt + "/" + max);
    }

    public void ipLocked(String ip, String lastTarget, int minutes) {
        send("ip-locked", 0xED4245, "🔒 IP Kilitlendi",
                "**" + ip + "** adresi çok fazla hatalı denemeden **" + minutes + " dk** kilitlendi.",
                null, ip, "Son hedeflenen hesap: " + lastTarget);
    }

    public void accountDeleted(String player, String admin) {
        send("account-deleted", 0xED4245, "🗑️ Hesap Silindi",
                "**" + player + "** hesabı yönetici **" + admin + "** tarafından silindi.", player, null, null);
    }

    private void send(String event, int color, String title, String description,
                       String player, String ip, String extraField) {
        if (!plugin.cfg().getBoolean("discord-webhook.enabled", false)) return;
        if (!plugin.cfg().getBoolean("discord-webhook.events." + event, false)) return;
        String url = plugin.cfg().getString("discord-webhook.url", "");
        if (url == null || url.isBlank() || url.contains("WEBHOOK_URL_BURAYA")) return;

        boolean includeIp = plugin.cfg().getBoolean("discord-webhook.include-ip", true);
        String username = plugin.cfg().getString("discord-webhook.username", "LeoparBox");

        StringBuilder fields = new StringBuilder();
        boolean first = true;
        if (player != null) {
            fields.append(field("Oyuncu", player, true));
            first = false;
        }
        if (includeIp && ip != null) {
            if (!first) fields.append(",");
            fields.append(field("IP", ip, true));
            first = false;
        }
        if (extraField != null) {
            if (!first) fields.append(",");
            fields.append(field("Detay", extraField, false));
        }

        String json = "{"
                + "\"username\":\"" + esc(username) + "\","
                + "\"embeds\":[{"
                + "\"title\":\"" + esc(title) + "\","
                + "\"description\":\"" + esc(description) + "\","
                + "\"color\":" + color + ","
                + "\"timestamp\":\"" + Instant.now() + "\","
                + "\"fields\":[" + fields + "]"
                + "}]}";

        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(8))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                HttpResponse<Void> resp = client.send(req, HttpResponse.BodyHandlers.discarding());
                if (resp.statusCode() >= 300) {
                    plugin.getLogger().warning("Discord webhook hata kodu: " + resp.statusCode());
                }
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING, "Discord webhook gönderilemedi", e);
            }
        });
    }

    private static String field(String name, String value, boolean inline) {
        return "{\"name\":\"" + esc(name) + "\",\"value\":\"" + esc(value) + "\",\"inline\":" + inline + "}";
    }

    private static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
                }
            }
        }
        return b.toString();
    }
}
