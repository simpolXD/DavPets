package com.abyssaldominion.pets.gui;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.*;
import com.abyssaldominion.pets.effect.EffectType;
import com.abyssaldominion.pets.pet.*;
import com.abyssaldominion.pets.text.Text;
import com.abyssaldominion.pets.util.Items;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;

/** All inventory traffic is cancelled; only exact server-owned, current-session actions execute. */
public final class GuiManager implements Listener {
    private final AbyssalPetsPlugin plugin;private final PetService service;private final PetManager pets;private final Settings settings;private final Messages messages;
    private final Map<UUID,UUID> sessions=new HashMap<>();
    public GuiManager(AbyssalPetsPlugin plugin,PetService service,PetManager pets,Settings settings,Messages messages){this.plugin=plugin;this.service=service;this.pets=pets;this.settings=settings;this.messages=messages;}
    public PetService service(){return service;}
    private boolean allowed(Player viewer,Player owner){return viewer.hasPermission("abyssalpets.use")&&(viewer.getUniqueId().equals(owner.getUniqueId())||viewer.hasPermission("abyssalpets.viewothers"));}
    private Inventory create(MenuHolder holder,int rows,String title,Map<String,String> vars){var inventory=Bukkit.createInventory(holder,rows*9,Text.color(title,vars));holder.inventory(inventory);return inventory;}
    private void show(Player viewer,MenuHolder holder){sessions.put(viewer.getUniqueId(),holder.session());viewer.openInventory(holder.getInventory());}
    private Component body(String text){return Component.text(text,NamedTextColor.GRAY).decoration(TextDecoration.ITALIC,false).decoration(TextDecoration.BOLD,false);}
    private ItemStack item(Material material,Component name,List<Component> lore){var item=new ItemStack(material);var meta=item.getItemMeta();meta.displayName(name.decoration(TextDecoration.ITALIC,false));meta.lore(lore);item.setItemMeta(meta);return item;}
    private void button(MenuHolder h,int slot,Material material,String name,MenuHolder.Action action,String pet){h.getInventory().setItem(slot,item(material,body(name),List.of()));h.action(slot,action,pet);}
    public void openPets(Player viewer,Player owner,int page){
        if(!allowed(viewer,owner)){messages.send(viewer,"no-permission");return;}var profile=service.profile(owner);if(profile==null){messages.send(viewer,"loading");return;}
        int rows=Math.clamp(settings.integer("gui.rows",6),3,6),capacity=(rows-1)*9;var list=new ArrayList<>(pets.all());int pages=Math.max(1,(list.size()+capacity-1)/capacity);int current=Math.clamp(page,1,pages);
        var holder=new MenuHolder(MenuHolder.Type.PETS,viewer.getUniqueId(),owner.getUniqueId(),current,null);
        var inventory=create(holder,rows,settings.string("gui.title","Pets")+" (%page%/%max_page%)",Map.of("page",Integer.toString(current),"max_page",Integer.toString(pages),"player",owner.getName()));
        for(int i=0;i<capacity&&(current-1)*capacity+i<list.size();i++){
            Pet pet=list.get((current-1)*capacity+i);PetData data=profile.pet(pet.id());var lore=new ArrayList<Component>();
            for(String line:pet.lore())lore.add(body(line));
            if(data==null)lore.add(body("Not owned — unlock using a server-issued pet egg."));
            else{
                lore.add(body(data.tier()>=pet.maxTier()?"Max Tier":"XP: "+EffectType.formatNumber(data.xp())+" / "+pet.levelCurve().requiredXp(data.tier())));
                for(String line:pet.effectsDescriptionFor(data.tier()))lore.add(body(line));
                lore.add(body(profile.isActive(pet.id())?"Active · left-click to deactivate":"Inactive · left-click to activate"));
                lore.add(body("Right-click: Tier Progression / skill controls"));lore.add(body("Shift-click: confirm withdrawal"));
            }
            if(!holder.editable())lore.add(body("Read-only view"));
            var icon=Items.parse(pet.iconSpec(),plugin.getLogger());var meta=icon.getItemMeta();
            meta.displayName(Text.template(settings.string("gui.pet-icon.name","%pet% · Tier %tier%"),Map.of("pet",pet.nameComponent(),"tier",Component.text(data==null?"—":Integer.toString(data.tier())))));
            meta.lore(lore);meta.setEnchantmentGlintOverride(data!=null&&profile.isActive(pet.id()));icon.setItemMeta(meta);inventory.setItem(i,icon);holder.action(i,MenuHolder.Action.PET,pet.id());
        }
        button(holder,capacity,Material.ARROW,"Previous",MenuHolder.Action.PREVIOUS,null);button(holder,capacity+1,Material.ARROW,"Next",MenuHolder.Action.NEXT,null);
        button(holder,capacity+2,Material.ENDER_EYE,profile.hidden()?"Show displays":"Hide displays",MenuHolder.Action.HIDE,null);
        button(holder,capacity+3,Material.BARRIER,"Deactivate all",MenuHolder.Action.DEACTIVATE,null);
        button(holder,capacity+4,Material.EXPERIENCE_BOTTLE,"Tier progression: "+service.progressionReason(owner),MenuHolder.Action.TIERING,null);
        button(holder,capacity+8,Material.OAK_DOOR,"Close",MenuHolder.Action.CLOSE,null);show(viewer,holder);
    }
    public void openTiers(Player viewer,Player owner,String id,int page){
        if(!allowed(viewer,owner)){messages.send(viewer,"no-permission");return;}var pet=pets.pet(id);var profile=service.profile(owner);
        if(pet==null||profile==null||!profile.hasPet(pet.id())){messages.send(viewer,"loading");return;}var data=profile.pet(pet.id());
        int rows=Math.clamp(settings.integer("tier-gui.rows",6),3,6),capacity=(rows-1)*9,pages=(pet.maxTier()+capacity-1)/capacity,current=Math.clamp(page,1,pages);
        var h=new MenuHolder(MenuHolder.Type.TIERS,viewer.getUniqueId(),owner.getUniqueId(),current,pet.id());
        create(h,rows,settings.string("tier-gui.title","Tier Progression")+" (%page%/%max_page%)",Map.of("page",Integer.toString(current),"max_page",Integer.toString(pages)));
        for(int i=0;i<capacity;i++){
            int tier=(current-1)*capacity+i+1;if(tier>pet.maxTier())break;var lore=new ArrayList<Component>();for(String line:pet.effectsDescriptionFor(tier))lore.add(body(line));
            lore.add(body(tier==pet.maxTier()?"Max Tier":"XP to next Tier: "+pet.levelCurve().requiredXp(tier)));
            h.getInventory().setItem(i,item(tier<=data.tier()?Material.LIME_STAINED_GLASS_PANE:Material.GRAY_STAINED_GLASS_PANE,Text.template("%pet% · Tier %tier%",Map.of("pet",pet.nameComponent(),"tier",Component.text(tier))),lore));
        }
        button(h,capacity,Material.ARROW,"Previous",MenuHolder.Action.PREVIOUS,null);button(h,capacity+1,Material.ARROW,"Next",MenuHolder.Action.NEXT,null);
        button(h,capacity+2,Material.OAK_DOOR,"Back to pets",MenuHolder.Action.BACK,null);
        var cooldowns=new ArrayList<Component>();for(var skill:pet.skills())cooldowns.add(body(skill.name()+": "+EffectType.formatNumber(Math.ceil(service.remainingCooldown(owner,pet,skill)/1000d))+"s"));
        var manual=item(Material.BLAZE_POWDER,body("Use manual skill (if available)"),cooldowns);h.getInventory().setItem(capacity+4,manual);h.action(capacity+4,MenuHolder.Action.MANUAL,pet.id());
        button(h,capacity+6,Material.TURTLE_EGG,"Confirm withdrawal",MenuHolder.Action.WITHDRAW,pet.id());button(h,capacity+8,Material.BARRIER,"Close",MenuHolder.Action.CLOSE,null);show(viewer,h);
    }
    @Deprecated public void openLevels(Player v,Player t,String id,int page){openTiers(v,t,id,page);}
    public void openConfirm(Player viewer,Player owner,String id){
        if(!allowed(viewer,owner)||!viewer.getUniqueId().equals(owner.getUniqueId())){messages.send(viewer,"read-only");return;}
        var pet=pets.pet(id);if(pet==null||service.petData(owner,pet)==null)return;
        var h=new MenuHolder(MenuHolder.Type.CONFIRM,viewer.getUniqueId(),owner.getUniqueId(),1,pet.id());create(h,3,"Confirm Pet Withdrawal",Map.of());
        h.getInventory().setItem(13,item(Material.TURTLE_EGG,pet.nameComponent(),List.of(body("Fee: "+pet.spawnEgg().withdrawCostTiers()+" pet Tiers"),body("Ownership transfers into one signed egg."))));
        button(h,11,Material.LIME_STAINED_GLASS_PANE,"Confirm",MenuHolder.Action.CONFIRM,pet.id());button(h,15,Material.RED_STAINED_GLASS_PANE,"Cancel",MenuHolder.Action.CANCEL,null);show(viewer,h);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void click(InventoryClickEvent event){
        if(!(event.getView().getTopInventory().getHolder() instanceof MenuHolder holder))return;event.setCancelled(true);
        if(!(event.getWhoClicked() instanceof Player viewer)||!Set.of(ClickType.LEFT,ClickType.RIGHT,ClickType.SHIFT_LEFT,ClickType.SHIFT_RIGHT).contains(event.getClick()))return;
        boolean top=event.getClickedInventory()==holder.getInventory()&&event.getView().getTopInventory()==holder.getInventory();
        if(!MenuSessionPolicy.valid(viewer.getUniqueId(),holder.viewer(),holder.session(),sessions.get(viewer.getUniqueId()),top,event.getRawSlot(),holder.getInventory().getSize()))return;
        var action=holder.action(event.getRawSlot());if(action==null)return;ClickType click=event.getClick();
        plugin.getServer().getScheduler().runTask(plugin,()->{
            if(!holder.session().equals(sessions.get(viewer.getUniqueId()))||viewer.getOpenInventory().getTopInventory()!=holder.getInventory())return;
            Player owner=plugin.getServer().getPlayer(holder.target());if(owner==null||!allowed(viewer,owner))return;
            dispatch(viewer,owner,holder,action,click);
        });
    }
    private void dispatch(Player viewer,Player owner,MenuHolder h,MenuHolder.Entry e,ClickType click){
        switch(e.action()){
            case CLOSE->{viewer.closeInventory();return;}
            case BACK,CANCEL->{openPets(viewer,owner,1);return;}
            case PREVIOUS,NEXT->{int page=h.page()+(e.action()==MenuHolder.Action.NEXT?1:-1);if(h.type()==MenuHolder.Type.TIERS)openTiers(viewer,owner,h.petId(),page);else openPets(viewer,owner,page);return;}
            case PET->{if(click==ClickType.RIGHT){openTiers(viewer,owner,e.pet(),1);return;}}
            default->{}
        }
        if(!h.editable()||!viewer.getUniqueId().equals(owner.getUniqueId())){messages.send(viewer,"read-only");return;}
        if(service.profile(owner)==null){messages.send(viewer,"loading");return;}
        var pet=pets.pet(e.pet());
        switch(e.action()){
            case PET->{if(pet==null)return;if(click.isShiftClick()){openConfirm(viewer,owner,pet.id());return;}service.toggle(owner,pet);openPets(viewer,owner,h.page());}
            case HIDE->{var p=service.profile(owner);p.hidden(!p.hidden());service.persist(owner);service.refresh(owner);openPets(viewer,owner,h.page());}
            case DEACTIVATE->{service.deactivateAll(owner,false);openPets(viewer,owner,h.page());}
            case TIERING->{var p=service.profile(owner);if(!service.setTiering(owner,!p.tieringPreference()))messages.send(viewer,"no-permission");openPets(viewer,owner,h.page());}
            case MANUAL->{if(!service.manualSkill(owner,e.pet()))messages.send(viewer,"skill-unavailable");openTiers(viewer,owner,e.pet(),h.page());}
            case WITHDRAW->openConfirm(viewer,owner,e.pet());
            case CONFIRM->{viewer.closeInventory();if(pet!=null)service.withdraw(owner,pet);}
            default->{}
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void drag(InventoryDragEvent e){if(e.getView().getTopInventory().getHolder() instanceof MenuHolder)e.setCancelled(true);}
    @EventHandler public void close(InventoryCloseEvent e){if(e.getInventory().getHolder() instanceof MenuHolder h)sessions.remove(e.getPlayer().getUniqueId(),h.session());}
    public void closeAll(){for(Player p:plugin.getServer().getOnlinePlayers())if(p.getOpenInventory().getTopInventory().getHolder() instanceof MenuHolder)p.closeInventory();sessions.clear();}
}
