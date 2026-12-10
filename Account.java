package com.leoparbox.leoparlogin;

/** Kayıtlı bir oyuncu hesabı. name = kayıt sırasındaki orijinal yazım. */
public record Account(String name, String hash, String regIp, String lastIp, long regTime, long lastLogin) {

    public Account withHash(String newHash) {
        return new Account(name, newHash, regIp, lastIp, regTime, lastLogin);
    }

    public Account withLogin(String ip, long time) {
        return new Account(name, hash, regIp, ip, regTime, time);
    }
}
