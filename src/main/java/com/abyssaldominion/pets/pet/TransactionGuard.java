package com.abyssaldominion.pets.pet;
import java.util.*;
/** Main-thread transaction capabilities. A UUID alone is never an asynchronous operation identity. */
public final class TransactionGuard {
 private final Map<UUID,UUID> tokens=new HashMap<>();
 public UUID begin(UUID owner){if(tokens.containsKey(owner))return null;UUID token=UUID.randomUUID();tokens.put(owner,token);return token;}
 public UUID token(UUID owner){return tokens.get(owner);}public boolean busy(UUID owner){return tokens.containsKey(owner);}
 public boolean matches(UUID owner,UUID token){return token!=null&&token.equals(tokens.get(owner));}
 public boolean finish(UUID owner,UUID token){return token!=null&&tokens.remove(owner,token);}
}
