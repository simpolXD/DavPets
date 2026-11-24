package com.abyssaldominion.pets.pet;
import java.util.*;import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
class TransactionGuardTest {
 @Test void olderCallbackCannotReleaseNewTransaction(){var g=new TransactionGuard();var owner=UUID.randomUUID();var first=g.begin(owner);assertNotNull(first);assertNull(g.begin(owner));assertTrue(g.finish(owner,first));var second=g.begin(owner);assertNotEquals(first,second);assertFalse(g.finish(owner,first));assertTrue(g.busy(owner));assertTrue(g.finish(owner,second));assertFalse(g.busy(owner));}
}
