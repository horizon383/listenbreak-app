package com.dsh.listenbreak;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;

/** 最近事件的环形缓冲，自检页用来排查。 */
public final class Diagnostics {
    private static final int MAX = 120;
    private static final ArrayDeque<String> LOG = new ArrayDeque<>();
    private static final SimpleDateFormat FMT =
            new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US);

    private Diagnostics() {}

    public static synchronized void add(String s) {
        try {
            LOG.addLast(FMT.format(new Date()) + "  " + s);
            while (LOG.size() > MAX) LOG.removeFirst();
        } catch (Throwable ignored) {
        }
    }

    public static synchronized String dump() {
        StringBuilder sb = new StringBuilder();
        Iterator<String> it = LOG.iterator();
        while (it.hasNext()) sb.append(it.next()).append('\n');
        return sb.toString();
    }

    public static synchronized int size() {
        return LOG.size();
    }
}
