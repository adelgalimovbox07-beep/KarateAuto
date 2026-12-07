package com.adminhelper.karateauto;

import java.util.ArrayDeque;

/** At most 20 new pointer-down events in any rolling 1000 ms window. */
final class PianoRateLimiter {
    static final int LIMIT=20;
    private final ArrayDeque<Long> times=new ArrayDeque<>();
    int count(long now){while(!times.isEmpty()&&now-times.peekFirst()>=1000)times.removeFirst();return times.size();}
    boolean acquire(long now){if(count(now)>=LIMIT)return false;times.addLast(now);return true;}
}
