package com.abyssaldominion.pets.skill;
import java.util.*;
/** Per-thread nested attribution stack; exception-safe and never a global boolean. */
public final class DamageContext implements AutoCloseable {
 public record Attribution(UUID owner,UUID victim,String source){}
 private static final ThreadLocal<Deque<Attribution>> STACK=ThreadLocal.withInitial(ArrayDeque::new);private final Attribution value;
 private DamageContext(Attribution value){this.value=value;STACK.get().push(value);}public static DamageContext enter(UUID owner,UUID victim,String source){return new DamageContext(new Attribution(owner,victim,source));}public static boolean active(){return !STACK.get().isEmpty();}public static Attribution current(){return STACK.get().peek();}
 public void close(){var s=STACK.get();if(s.peek()!=value)throw new IllegalStateException("Damage context scope order violated");s.pop();if(s.isEmpty())STACK.remove();}
}
