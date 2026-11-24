package com.abyssaldominion.pets.ext;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.entity.Player;
/** Identity-aware external-flight grant. Never re-grants over a live server-provided lease. */
public final class FlightGrant {
 private final Map<UUID,Long> pending=new ConcurrentHashMap<>();private final Map<UUID,Long> grants=new ConcurrentHashMap<>();
 private final AtomicLong id=new AtomicLong();
 public boolean take(Player p,long until){if(!p.isOnline()||p.isDead())return false;if(p.getUniqueId()==null)return false;if(grants.containsKey(p.getUniqueId()))return false;pending.put(p.getUniqueId(),until);return true;}
 public boolean release(Player p){return grants.remove(p.getUniqueId())!=null;}
 public boolean has(Player p){return grants.containsKey(p.getUniqueId());}
 public boolean apply(Player p){Long until=pending.remove(p.getUniqueId());if(until==null||until<=System.currentTimeMillis())return false;grants.put(p.getUniqueId(),until);return true;}
 @SuppressWarnings("deprecation") public boolean available(Player p){return p!=null&&p.isOnline()&&!p.isDead()&&!grants.containsKey(p.getUniqueId());}
}
