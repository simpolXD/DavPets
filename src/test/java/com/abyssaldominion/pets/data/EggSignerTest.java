package com.abyssaldominion.pets.data;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EggSignerTest {
    @Test void authenticPayloadSurvivesRoundTripButTamperingAndOtherServerKeysFail() {
        byte[] key=new byte[32];Arrays.fill(key,(byte)7);
        var signer=new EggSigner(key);
        var egg=new EggPayload(UUID.randomUUID(),"azrath",40,123.25,UUID.randomUUID(),999999L,Map.of("azrath/last_covenant",999999L),Set.of("tier:40"));
        byte[] bytes=egg.encode();String signature=signer.sign(bytes);
        assertTrue(signer.verify(bytes,signature));assertEquals(egg,EggPayload.decode(bytes));
        bytes[bytes.length-1]^=1;assertFalse(signer.verify(bytes,signature));
        assertFalse(new EggSigner(new byte[32]).verify(egg.encode(),signature));
        assertFalse(signer.verify(egg.encode(),"not base64"));
    }
    @Test void malformedAndNonfinitePayloadsAreNeverNormalizedIntoValidEggs() {
        assertThrows(IllegalArgumentException.class,()->new EggPayload(UUID.randomUUID(),"../azrath",1,0,UUID.randomUUID(),0,Map.of(),Set.of()));
        assertThrows(IllegalArgumentException.class,()->new EggPayload(UUID.randomUUID(),"azrath",1,Double.NaN,UUID.randomUUID(),0,Map.of(),Set.of()));
        assertThrows(IllegalArgumentException.class,()->EggPayload.decode(new byte[100001]));
        assertThrows(IllegalArgumentException.class,()->EggPayload.decode(new byte[]{0,0,0,2}));
    }
}
