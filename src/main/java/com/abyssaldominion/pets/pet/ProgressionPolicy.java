package com.abyssaldominion.pets.pet;

/** The single freeze gate: no counters or deferred XP exist in the disabled path. */
public final class ProgressionPolicy {
    private ProgressionPolicy() {}
    public static String reason(boolean global,boolean requirePermission,boolean permission,
                                boolean ready,boolean worldAllowed,boolean modeAllowed,boolean preference) {
        if(!ready)return "profile unavailable";
        if(!global)return "global switch off";
        if(requirePermission&&!permission)return "earning permission denied";
        if(!worldAllowed)return "world disabled";
        if(!modeAllowed)return "game mode excluded";
        if(!preference)return "player/admin preference off";
        return "enabled";
    }
}
