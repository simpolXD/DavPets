package com.abyssaldominion.pets.data;

import java.io.*;
import java.util.*;

/** Canonical bounded binary transfer payload. A signature is necessary, never sufficient. */
public record EggPayload(UUID serial,String petId,int tier,double xp,UUID instanceId,long rescueUntil,
                         Map<String,Long> cooldowns,Set<String> claims) {
    public EggPayload {
        Objects.requireNonNull(serial);Objects.requireNonNull(instanceId);
        if(petId==null || !petId.matches("[a-z0-9_]{1,64}"))throw new IllegalArgumentException("Invalid canonical species");
        if(tier<1||tier>1000||!Double.isFinite(xp)||xp<0||xp>9e15||rescueUntil<0)throw new IllegalArgumentException("Invalid egg progression/cooldown");
        if(cooldowns==null||cooldowns.size()>1024||claims==null||claims.size()>4096)throw new IllegalArgumentException("Oversized transfer state");
        cooldowns=Map.copyOf(cooldowns);claims=Set.copyOf(claims);
        for(var e:cooldowns.entrySet())if(!e.getKey().matches("[a-z0-9_/:.-]{1,128}")||e.getValue()<0)throw new IllegalArgumentException("Invalid transfer cooldown");
        for(String c:claims)if(c.length()>160)throw new IllegalArgumentException("Invalid transfer claim");
    }
    public byte[] encode() {
        try {
            var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
            out.writeInt(2);out.writeUTF(serial.toString());out.writeUTF(petId);out.writeInt(tier);out.writeDouble(xp);out.writeUTF(instanceId.toString());out.writeLong(rescueUntil);
            out.writeInt(cooldowns.size());for(var e:new TreeMap<>(cooldowns).entrySet()){out.writeUTF(e.getKey());out.writeLong(e.getValue());}
            out.writeInt(claims.size());for(String c:new TreeSet<>(claims))out.writeUTF(c);
            out.flush();if(bytes.size()>100_000)throw new IllegalArgumentException("Oversized egg");return bytes.toByteArray();
        }catch(IOException e){throw new IllegalArgumentException("Cannot encode egg",e);}
    }
    public String encoded(){return Base64.getEncoder().encodeToString(encode());}
    public static EggPayload decode(byte[] bytes) {
        if(bytes==null||bytes.length>100_000)throw new IllegalArgumentException("Oversized/missing egg payload");
        try {
            var in=new DataInputStream(new ByteArrayInputStream(bytes));
            if(in.readInt()!=2)throw new IllegalArgumentException("Unsupported egg schema");
            var serial=UUID.fromString(in.readUTF());String pet=in.readUTF();int tier=in.readInt();double xp=in.readDouble();var instance=UUID.fromString(in.readUTF());long rescue=in.readLong();
            int count=in.readInt();if(count<0||count>1024)throw new IllegalArgumentException("Invalid cooldown count");
            var cooldowns=new LinkedHashMap<String,Long>();for(int i=0;i<count;i++)if(cooldowns.put(in.readUTF(),in.readLong())!=null)throw new IllegalArgumentException("Duplicate cooldown key");
            count=in.readInt();if(count<0||count>4096)throw new IllegalArgumentException("Invalid claim count");
            var claims=new LinkedHashSet<String>();for(int i=0;i<count;i++)if(!claims.add(in.readUTF()))throw new IllegalArgumentException("Duplicate claim");
            if(in.available()!=0)throw new IllegalArgumentException("Trailing egg data");
            return new EggPayload(serial,pet,tier,xp,instance,rescue,cooldowns,claims);
        }catch(IOException|RuntimeException e){throw new IllegalArgumentException("Malformed egg payload",e);}
    }
}
