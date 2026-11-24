package com.abyssaldominion.pets.skill;
import java.util.*;
/** Requested bonus HP budget shared across every pet/action for an owner/victim pair. */
public final class BonusBudget {
 private record Key(UUID owner,UUID victim){}private static final class Window{long start;double spent;Window(long n){start=n;}}
 private final Map<Key,Window> windows=new HashMap<>();
 public double take(UUID owner,UUID victim,long now,double requested,double cap,long windowMillis){if(!Double.isFinite(requested)||!Double.isFinite(cap)||requested<0||cap<0||windowMillis<1)throw new IllegalArgumentException("Invalid damage budget");var w=windows.computeIfAbsent(new Key(owner,victim),k->new Window(now));if(now-w.start>=windowMillis){w.start=now;w.spent=0;}double allowed=Math.min(requested,Math.max(0,cap-w.spent));w.spent+=allowed;return allowed;}
 public void prune(long now){windows.entrySet().removeIf(e->now-e.getValue().start>10000);}public void clear(){windows.clear();}
}
