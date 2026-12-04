package com.abyssaldominion.pets.pet;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.data.*;
import com.abyssaldominion.pets.util.Items;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.bukkit.*;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;

/** Signed serials + authoritative one-use ledger + durable withdrawal/redemption escrow. */
public final class PetEggService {
    private final AbyssalPetsPlugin plugin;
    private final NamespacedKey idKey,tierKey,legacyTierKey,xpKey,payloadKey,signatureKey,schemaKey;
    private final EggSigner signer;
    private final Set<UUID> delivering=new HashSet<>();
    public PetEggService(AbyssalPetsPlugin plugin){
        this.plugin=plugin;
        idKey=AbyssalPetsPlugin.compatibilityKey("pet_id");tierKey=AbyssalPetsPlugin.compatibilityKey("pet_tier");legacyTierKey=AbyssalPetsPlugin.compatibilityKey("pet_level");xpKey=AbyssalPetsPlugin.compatibilityKey("pet_xp");
        payloadKey=AbyssalPetsPlugin.compatibilityKey("egg_payload");signatureKey=AbyssalPetsPlugin.compatibilityKey("egg_signature");schemaKey=AbyssalPetsPlugin.compatibilityKey("egg_schema");
        try{boolean hasEggs=plugin.store().submit(db->db.eggCount()>0).join();signer=EggSigner.loadOrCreate(plugin.getDataFolder().toPath().resolve("egg-signing.key"),hasEggs);}
        catch(Exception e){throw new IllegalStateException("Cannot initialize egg signing. Restore matching key/ledger backup.",e);}
    }
    private PetService service(){return plugin.service();}
    public boolean isCandidate(ItemStack item){return item!=null&&!item.getType().isAir()&&item.hasItemMeta()&&(item.getItemMeta().getPersistentDataContainer().has(idKey)||item.getItemMeta().getPersistentDataContainer().has(payloadKey));}
    public boolean isEgg(ItemStack item){try{inspect(item);return true;}catch(IllegalArgumentException e){return false;}}
    public EggPayload inspect(ItemStack item){
        if(item==null||item.getAmount()!=1||!item.hasItemMeta())throw new IllegalArgumentException("Use one unstacked, server-issued egg");
        var pdc=item.getItemMeta().getPersistentDataContainer();
        if(!Objects.equals(pdc.get(schemaKey,PersistentDataType.INTEGER),2))throw new IllegalArgumentException("Unverifiable legacy egg: keep it and request audited administrator conversion");
        byte[] bytes=pdc.get(payloadKey,PersistentDataType.BYTE_ARRAY);String signature=pdc.get(signatureKey,PersistentDataType.STRING);
        if(!signer.verify(bytes,signature))throw new IllegalArgumentException("Egg authenticity check failed; item retained");
        var p=EggPayload.decode(bytes);
        if(!Objects.equals(p.petId(),pdc.get(idKey,PersistentDataType.STRING))||!Objects.equals(p.tier(),pdc.get(tierKey,PersistentDataType.INTEGER))||!Objects.equals(p.tier(),pdc.get(legacyTierKey,PersistentDataType.INTEGER))||!Objects.equals(p.xp(),pdc.get(xpKey,PersistentDataType.DOUBLE)))throw new IllegalArgumentException("Egg state does not match its signed data");
        var pet=plugin.petManager().pet(p.petId());
        if(pet==null||!pet.id().equals(p.petId())||p.tier()>pet.maxTier()||!PetService.validXp(pet,p.tier(),p.xp()))throw new IllegalArgumentException("Egg species/Tier/XP is not valid in the current definitions");
        return p;
    }
    public String petId(ItemStack item){return inspect(item).petId();}
    public int tier(ItemStack item){return inspect(item).tier();}
    @Deprecated public int level(ItemStack item){return tier(item);}
    public double xp(ItemStack item){return inspect(item).xp();}
    public String displayName(Pet pet){return pet.name();}
    private ItemStack item(Pet pet,EggPayload payload){
        ItemStack item=Items.parse(pet.spawnEgg().itemSpec(),null);item.setAmount(1);var meta=item.getItemMeta();
        if(meta==null)throw new IllegalArgumentException("Egg material has no item metadata");
        meta.displayName(Component.empty().decoration(TextDecoration.ITALIC,false).append(pet.nameComponent()).append(Component.text(" Pet Egg")));
        meta.lore(List.of(Component.text("Tier "+payload.tier()+" / "+pet.maxTier()).decoration(TextDecoration.ITALIC,false),Component.text("XP: "+payload.xp()).decoration(TextDecoration.ITALIC,false),Component.text("Right-click to adopt; one-time server serial.").decoration(TextDecoration.ITALIC,false)));
        var c=meta.getPersistentDataContainer();c.set(schemaKey,PersistentDataType.INTEGER,2);c.set(idKey,PersistentDataType.STRING,payload.petId());c.set(tierKey,PersistentDataType.INTEGER,payload.tier());c.set(legacyTierKey,PersistentDataType.INTEGER,payload.tier());c.set(xpKey,PersistentDataType.DOUBLE,payload.xp());c.set(payloadKey,PersistentDataType.BYTE_ARRAY,payload.encode());c.set(signatureKey,PersistentDataType.STRING,signer.sign(payload.encode()));item.setItemMeta(meta);return item;
    }
    private EggPayload payload(Pet pet,PetData data,PlayerProfile owner){
        var cds=new LinkedHashMap<>(data.cooldowns());
        owner.cooldowns().forEach((k,v)->{if(k.startsWith(pet.id()+"/"))cds.merge(k,v,Math::max);});
        return new EggPayload(UUID.randomUUID(),pet.id(),data.tier(),data.xp(),data.instanceId(),Math.max(data.rescueCooldownExpiry(),owner.azrathRescueExpiry()),cds,data.claims());
    }
    public void issue(Player player,Pet pet,int tier,double xp){
        var s=service();var p=s.profile(player);
        if(p==null||pet==null||!pet.spawnEgg().enabled()||tier<1||tier>pet.maxTier()||!PetService.validXp(pet,tier,xp)){tell(player,"Cannot issue egg: profile, species, Tier or XP is invalid.");return;}
        if(player.getInventory().firstEmpty()<0){tell(player,"Inventory full; no egg issued.");return;}
        var data=new PetData(tier,xp);for(int n=1;n<=tier;n++)data.claims().add("tier:"+n);
        var egg=payload(pet,data,p);if(!s.beginTransaction(player))return;final UUID token=s.transactionToken(player);
        plugin.store().submit(db->{db.issue(egg.serial(),egg.encoded(),player.getUniqueId());return null;}).whenComplete((v,e)->s.runMain(()->{
            s.endTransaction(player,token,null);if(e!=null){failure(player,"egg issuance",e);return;}
            plugin.getLogger().info("Issued pet egg "+egg.serial()+" species="+pet.id()+" recipient="+player.getUniqueId());deliverPending(player);
        }));
    }
    public boolean withdraw(Player player,Pet pet){
        var s=service();var original=s.profile(player);
        if(original==null||pet==null||!player.hasPermission("abyssalpets.use")||!s.eligible(player,pet)||!pet.spawnEgg().enabled()||!pet.spawnEgg().withdrawable())return false;
        if(player.getInventory().firstEmpty()<0){tell(player,"Inventory full; pet and Tier fee unchanged.");return false;}
        var old=original.pet(pet.id());int cost=pet.spawnEgg().withdrawCostTiers();
        if(cost<0||old.tier()<=cost){tell(player,"Not enough pet Tiers for withdrawal.");return false;}
        var transfer=old.copy();double fraction=old.progress(pet.levelCurve());transfer.setTier(old.tier()-cost);
        if(cost>0)transfer.setXp(transfer.tier()>=pet.maxTier()?0:Math.min(Math.nextDown((double)pet.levelCurve().requiredXp(transfer.tier())),fraction*pet.levelCurve().requiredXp(transfer.tier())));
        var egg=payload(pet,transfer,original);long expected=original.revision();var candidate=original.copy();candidate.removePet(pet.id());candidate.markDirty();
        // Item parsing must succeed before committing any ownership or fee mutation.
        item(pet,egg);final var candidateRow=ProfileCodec.snapshot(candidate);if(!s.beginTransaction(player))return false;final UUID token=s.transactionToken(player);
        s.skills().clear(player);
        plugin.store().submit(db->{db.withdraw(candidateRow,expected,egg.serial(),egg.encoded());return null;}).whenComplete((v,e)->s.runMain(()->{
            s.endTransaction(player,token,e==null?candidate:null);if(e!=null){failure(player,"withdrawal",e);return;}
            plugin.getLogger().info("Withdrew instance="+old.instanceId()+" serial="+egg.serial()+" owner="+player.getUniqueId()+" TierFee="+cost);
            tell(player,"Pet withdrawn. The same serial remains in your delivery inbox until delivered.");deliverPending(player);
        }));return true;
    }
    public void redeem(Player player,EquipmentSlot hand){
        var s=service();if(!s.baseEligible(player)||hand!=EquipmentSlot.HAND&&hand!=EquipmentSlot.OFF_HAND)return;
        ItemStack held=player.getInventory().getItem(hand);final EggPayload egg;
        try{egg=inspect(held);}catch(IllegalArgumentException e){tell(player,e.getMessage());return;}
        var original=s.profile(player);var pet=plugin.petManager().pet(egg.petId());var existing=original.pet(pet.id());
        if(existing!=null&&(plugin.settings().eggConflict().equals("reject")||existing.tier()>egg.tier()||existing.tier()==egg.tier()&&existing.xp()>=egg.xp())){tell(player,"You already own an equal or higher Tier pet. Egg retained.");return;}
        ItemStack exact=held.clone();long expected=original.revision();var candidate=original.copy();
        var adopted=new PetData(egg.tier(),egg.xp(),egg.instanceId(),Math.max(egg.rescueUntil(),original.azrathRescueExpiry()));
        adopted.cooldowns().putAll(egg.cooldowns());adopted.claims().addAll(egg.claims());
        if(existing!=null){adopted.claims().addAll(existing.claims());existing.cooldowns().forEach((k,v)->adopted.cooldowns().merge(k,v,Math::max));adopted.rescueCooldownExpiry(Math.max(adopted.rescueCooldownExpiry(),existing.rescueCooldownExpiry()));}
        candidate.pets().put(pet.id(),adopted);candidate.azrathRescueExpiry(Math.max(candidate.azrathRescueExpiry(),adopted.rescueCooldownExpiry()));candidate.markDirty();candidate.markDirty();
        final var candidateRow=ProfileCodec.snapshot(candidate);if(!s.beginTransaction(player))return;final UUID token=s.transactionToken(player);
        plugin.store().submit(db->db.prepareRedeem(egg.serial(),egg.encoded(),player.getUniqueId())).whenComplete((reserved,error)->s.runMain(()->{
            if(error!=null||!Boolean.TRUE.equals(reserved)){s.endTransaction(player,token,null);if(error!=null)failure(player,"redemption reservation",error);else tell(player,"Egg serial is spent, pending delivery, unknown, or already reserved. Item retained.");return;}
            if(!player.isOnline()||player.isDead()||!exact.equals(player.getInventory().getItem(hand))||player.getGameMode()==GameMode.CREATIVE||player.getGameMode()==GameMode.SPECTATOR||!player.hasPermission("abyssalpets.use")||plugin.settings().isDisabledWorld(player.getWorld().getName())){
                plugin.store().submit(db->{db.abortRedeem(egg.serial(),player.getUniqueId());return null;}).whenComplete((v,e)->s.runMain(()->s.endTransaction(player,token,null)));return;
            }
            player.getInventory().setItem(hand,null);player.saveData();
            plugin.store().submit(db->{db.finishRedeem(egg.serial(),player.getUniqueId(),candidateRow,expected);return null;}).whenComplete((v,e)->s.runMain(()->{
                s.endTransaction(player,token,e==null?candidate:null);
                if(e!=null){
                    // Reservation remains durable; recover this same serial, never invent another.
                    plugin.store().submit(db->{db.returnToInbox(egg.serial(),player.getUniqueId());return null;}).whenComplete((a,b)->s.runMain(()->{failure(player,"redemption commit",e);deliverPending(player);}));return;
                }
                if(player.isOnline()){player.saveData();player.sendMessage(Component.text("Unlocked ").append(pet.nameComponent()).append(Component.text(" at Tier "+egg.tier()+".")));if(plugin.settings().autoActivateOnUnlock())s.activate(player,pet,true);}
                plugin.getLogger().info("Redeemed pet egg "+egg.serial()+" owner="+player.getUniqueId()+" instance="+egg.instanceId());
            }));
        }));
    }
    public void deliverPending(Player player){
        if(!player.isOnline()||service().transactionBusy(player)||!delivering.add(player.getUniqueId()))return;
        plugin.store().submit(db->db.pending(player.getUniqueId())).whenComplete((rows,error)->service().runMain(()->{
            if(error!=null){delivering.remove(player.getUniqueId());failure(player,"inbox lookup",error);return;}
            if(!player.isOnline()){delivering.remove(player.getUniqueId());return;}
            var acknowledgements=new ArrayList<CompletableFuture<?>>();
            try{
                for(var row:rows){
                    EggPayload egg=EggPayload.decode(Base64.getDecoder().decode(row.payload()));var pet=plugin.petManager().pet(egg.petId());if(pet==null){tell(player,"A delivery species is unavailable; its egg remains in the inbox.");continue;}
                    boolean present=false;for(var item:player.getInventory().getContents()){try{if(item!=null&&inspect(item).serial().equals(egg.serial())){present=true;break;}}catch(IllegalArgumentException ignored){}}
                    if(!present){int slot=player.getInventory().firstEmpty();if(slot<0){tell(player,"Egg delivery paused: free an inventory slot, then use /pets claim.");break;}player.getInventory().setItem(slot,item(pet,egg));}
                    // Bukkit's native inventory persistence must precede ledger acknowledgement.
                    // A crash before acknowledgement can re-deliver only this SAME one-use serial.
                    player.saveData();
                    acknowledgements.add(plugin.store().submit(db->{db.delivered(egg.serial(),player.getUniqueId());return null;}));
                }
            }catch(Exception e){failure(player,"egg delivery",e);}
            CompletableFuture.allOf(acknowledgements.toArray(CompletableFuture[]::new)).whenComplete((v,e)->service().runMain(()->{delivering.remove(player.getUniqueId());if(e!=null)failure(player,"delivery acknowledgement",e);}));
        }));
    }
    /** Explicit administrator approval only; unsigned clones cannot be distinguished. */
    public void convertLegacy(Player player,CommandSender actor){
        if(!actor.hasPermission("abyssalpets.admin.legacy-eggs")){tell(actor,"Explicit abyssalpets.admin.legacy-eggs permission is required.");return;}
        ItemStack held=player.getInventory().getItemInMainHand();
        if(!isCandidate(held)||isEgg(held)||held.getAmount()!=1||player.getGameMode()==GameMode.CREATIVE||player.getGameMode()==GameMode.SPECTATOR){tell(actor,"Hold one unsigned legacy egg in the player's main hand in survival/adventure.");return;}
        try{
            var pdc=held.getItemMeta().getPersistentDataContainer();String oldId=pdc.get(idKey,PersistentDataType.STRING);PlayerProfile.requireId(oldId);
            if(pdc.has(schemaKey)||pdc.has(payloadKey)||pdc.has(signatureKey))throw new IllegalArgumentException("Malformed signed eggs are not eligible for legacy conversion");
            Integer tier=pdc.get(legacyTierKey,PersistentDataType.INTEGER);Double xp=pdc.get(xpKey,PersistentDataType.DOUBLE);
            if(tier==null||xp==null||tier<1||tier>1000||!Double.isFinite(xp)||xp<0)throw new IllegalArgumentException("Legacy Tier/XP malformed");
            var pet=plugin.petManager().pet(oldId);if(pet==null||tier>pet.maxTier())throw new IllegalArgumentException("Legacy species/Tier not mapped");
            Path definition=plugin.getDataFolder().toPath().resolve("legacy-definitions").resolve(oldId+".yml");
            if(!Files.isRegularFile(definition))throw new IllegalArgumentException("Matching legacy-definitions/"+oldId+".yml is required from offline migration");
            var y=new YamlConfiguration();y.load(definition.toFile());var curve=LevelCurve.parse(y,plugin.getLogger(),oldId);long oldReq=curve.requiredXp(tier);
            if(oldReq>0&&xp>=oldReq||oldReq==0&&xp!=0)throw new IllegalArgumentException("Legacy XP outside its recorded curve");
            double fraction=oldReq==0?0:xp/oldReq;long newReq=pet.levelCurve().requiredXp(tier);
            var data=new PetData(tier,newReq==0?0:Math.min(Math.nextDown((double)newReq),fraction*newReq));for(int n=1;n<=tier;n++)data.claims().add("tier:"+n);
            var profile=service().profile(player);if(profile==null)return;data.rescueCooldownExpiry(Math.max(profile.azrathRescueExpiry(),service().now()+300_000L));var egg=payload(pet,data,profile);var exact=held.clone();
            if(!service().beginTransaction(player))return;final UUID token=service().transactionToken(player);
            plugin.store().submit(db->{db.issue(egg.serial(),egg.encoded(),player.getUniqueId());return null;}).whenComplete((v,e)->service().runMain(()->{
                if(e!=null){service().endTransaction(player,token,null);failure(player,"legacy conversion",e);return;}
                if(player.isOnline()&&exact.equals(player.getInventory().getItemInMainHand())){player.getInventory().setItemInMainHand(item(pet,egg));player.saveData();plugin.store().submit(db->{db.delivered(egg.serial(),player.getUniqueId());return null;});}
                service().endTransaction(player,token,null);plugin.getLogger().warning("AUDIT legacy egg converted by "+actor.getName()+" recipient="+player.getUniqueId()+" old="+oldId+" canonical="+pet.id()+" serial="+egg.serial()+". Unsigned clone provenance cannot be verified.");tell(actor,"Legacy conversion recorded; old unsigned clones cannot be distinguished. No automatic legacy acceptance is enabled.");
            }));
        }catch(Exception e){tell(actor,"Legacy conversion refused: "+e.getMessage());}
    }
    private void tell(CommandSender p,String text){if(!(p instanceof Player player)||player.isOnline())p.sendMessage(Component.text(text));}
    private void failure(Player player,String phase,Throwable error){plugin.getLogger().log(java.util.logging.Level.SEVERE,"Pet "+phase+" failed for "+player.getUniqueId()+". Recoverable state retained.",error);tell(player,"Pet transaction could not finish. No new serial will be generated; contact an administrator with the server log.");}
}
