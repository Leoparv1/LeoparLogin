package com.leoparbox.leoparlogin;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.filter.AbstractFilter;
import org.apache.logging.log4j.message.Message;

import java.util.regex.Pattern;

/** "X issued server command: /login şifre" satırlarının konsola/log dosyasına yazılmasını engeller. */
final class LogFilter extends AbstractFilter {

    private static final Pattern SECRET_COMMAND = Pattern.compile(
            "issued server command: /(?:leoparlogin:)?"
                    + "(login|l|giris|register|reg|kayit|changepassword|sifredegis|leoparlogin|ll)\\b",
            Pattern.CASE_INSENSITIVE);

    private volatile boolean active = true;

    void deactivate() {
        active = false;
    }

    private Result check(String message) {
        if (active && message != null && SECRET_COMMAND.matcher(message).find()) {
            return Result.DENY;
        }
        return Result.NEUTRAL;
    }

    @Override
    public Result filter(LogEvent event) {
        return check(event.getMessage() == null ? null : event.getMessage().getFormattedMessage());
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, Message msg, Throwable t) {
        return check(msg == null ? null : msg.getFormattedMessage());
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, Object msg, Throwable t) {
        return check(msg == null ? null : msg.toString());
    }

    @Override
    public Result filter(Logger logger, Level level, Marker marker, String msg, Object... params) {
        return check(msg);
    }
}
