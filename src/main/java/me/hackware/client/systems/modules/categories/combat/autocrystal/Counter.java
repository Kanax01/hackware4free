package me.hackware.client.systems.modules.categories.combat.autocrystal;

import java.util.concurrent.ConcurrentLinkedQueue;

public class Counter {
    private final ConcurrentLinkedQueue<Long> counter = new ConcurrentLinkedQueue<>();

    public void updateCounter() {
        counter.add(System.currentTimeMillis() + 1000L);
    }

    public int getPerSecond() {
        long time = System.currentTimeMillis();
        while (!counter.isEmpty()) {
            Long peek = counter.peek();
            if (peek != null && peek < time) {
                counter.poll();
            } else {
                break;
            }
        }
        return counter.size();
    }

    public void reset() {
        counter.clear();
    }
}
