package com.abyssaldominion.pets.gui;
import java.util.*;
/** Pure identity/range gate shared by inventory handling and regression tests. */
public final class MenuSessionPolicy {
 private MenuSessionPolicy(){}
 public static boolean valid(UUID actualViewer,UUID expectedViewer,UUID holderSession,UUID currentSession,boolean clickedTop,int rawSlot,int size){
  return actualViewer!=null&&actualViewer.equals(expectedViewer)&&holderSession!=null&&holderSession.equals(currentSession)&&clickedTop&&rawSlot>=0&&rawSlot<size;
 }
}
