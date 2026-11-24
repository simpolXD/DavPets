package com.abyssaldominion.pets.gui;
import java.util.*;import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
class MenuSessionPolicyTest {
 @Test void rejectsForgedViewerStaleSessionAndBottomInventory(){var viewer=UUID.randomUUID();var other=UUID.randomUUID();var session=UUID.randomUUID();assertTrue(MenuSessionPolicy.valid(viewer,viewer,session,session,true,0,54));assertFalse(MenuSessionPolicy.valid(other,viewer,session,session,true,0,54));assertFalse(MenuSessionPolicy.valid(viewer,viewer,session,UUID.randomUUID(),true,0,54));assertFalse(MenuSessionPolicy.valid(viewer,viewer,session,session,false,0,54));assertFalse(MenuSessionPolicy.valid(viewer,viewer,session,session,true,54,54));assertFalse(MenuSessionPolicy.valid(viewer,viewer,session,session,true,-999,54));}
}
