package com.abyssaldominion.pets.data;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class EggSigner {
    private final byte[] key;
    private static final byte[] DOMAIN="AbyssalDominionPets:egg:2\0".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    public EggSigner(byte[] key){if(key==null||key.length!=32)throw new IllegalArgumentException("Signing key must be 32 bytes");this.key=key.clone();}
    public static EggSigner loadOrCreate(Path file,boolean hasEggs) throws IOException {
        if(Files.isSymbolicLink(file))throw new IOException("Signing key must not be a symlink");
        if(!Files.exists(file)) {
            if(hasEggs)throw new IOException("Egg signing key missing while ledger contains eggs: restore matching backup, never regenerate");
            byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);
            Files.createDirectories(file.toAbsolutePath().getParent());
            try{Files.createFile(file,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));}catch(UnsupportedOperationException e){Files.createFile(file);}
            try(var c=FileChannel.open(file,StandardOpenOption.WRITE)){c.write(ByteBuffer.wrap(bytes));c.force(true);}
        }
        byte[] bytes=Files.readAllBytes(file);if(bytes.length!=32)throw new IOException("Invalid signing key; restore matching backup");
        return new EggSigner(bytes);
    }
    public String sign(byte[] payload) {
        if(payload==null||payload.length>100_000)throw new IllegalArgumentException("Invalid signing payload");
        try {var mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(key,"HmacSHA256"));mac.update(DOMAIN);return Base64.getEncoder().encodeToString(mac.doFinal(payload));}
        catch(GeneralSecurityException e){throw new IllegalStateException("HMAC-SHA256 unavailable",e);}
    }
    public boolean verify(byte[] payload,String signature) {
        if(signature==null||signature.length()>64)return false;
        try{return MessageDigest.isEqual(Base64.getDecoder().decode(sign(payload)),Base64.getDecoder().decode(signature));}
        catch(IllegalArgumentException e){return false;}
    }
}
