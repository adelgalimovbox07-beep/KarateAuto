package com.adminhelper.karateauto;

import java.util.ArrayDeque;

/** Rolling CPS telemetry only: never restricts pointer-down events. */
final class PianoRateLimiter {
    private final ArrayDeque<Long> times=new ArrayDeque<>();
    int count(long now){while(!times.isEmpty()&&now-times.peekFirst()>=1000)times.removeFirst();return times.size();}
    boolean acquire(long now){count(now);times.addLast(now);return true;}
}
