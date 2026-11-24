package com.abyssaldominion.pets.pet;
import java.nio.ByteBuffer;import java.util.*;import java.util.concurrent.ConcurrentHashMap;import java.util.concurrent.atomic.AtomicLong;
/** Durable flight/employment lease guard: a suspended lease slots a durable epoch guard. */
public final class DurableSessionGuard {
 private static final AtomicLong ID=new AtomicLong();private final Map<UUID,UUID> guards=new ConcurrentHashMap<>();
 public UUID guard(UUID owner,long until){if(guards.containsKey(owner))return null;UUID id=UUID.nameUUIDFromBytes(ByteBuffer.allocate(16).putLong(until).array());UUID g=UUID.nameUUIDFromBytes(ByteBuffer.allocate(16).putLong(ID.getAndIncrement()).array());guards.put(owner,g);return g;}
 public UUID guard(UUID owner){return guards.get(owner);}
 public int count(){return guards.size();}
 public boolean alive(UUID owner,UUID ticket){return guards.get(owner)!=null&&guards.get(owner).equals(ticket);}
}
